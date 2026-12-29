"""Private, complete SQLite snapshots. Publish only after restoring and verifying each database."""
from contextlib import closing
from datetime import datetime, timezone
import gzip
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sqlite3
import tempfile
import time

SNAPSHOT = re.compile(r'\d{8}T\d{12}Z')
REQUIRED = {
    'analytics.sqlite3': {'activity', 'device_aliases', 'device_secret', 'events', 'installs', 'sessions'},
    'feedback.sqlite3': {'feedback'}, 'mobile.sqlite3': {'events', 'totals'},
    'share_codes.sqlite3': {'codes'}, 'stats.sqlite3': {'daily'},
}


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def snapshot(source, stage):
    raw = stage / source.name
    with closing(sqlite3.connect(source.as_uri() + '?mode=ro', uri=True, timeout=30)) as src, \
            closing(sqlite3.connect(raw)) as dest:
        src.backup(dest)
    target = raw
    restored = stage / ('.restore-' + source.name)
    if source.name == 'analytics.sqlite3':
        target = raw.with_suffix('.sqlite3.gz')
        with raw.open('rb') as inp, gzip.open(target, 'wb', compresslevel=1) as out:
            shutil.copyfileobj(inp, out, 1024 * 1024)
        with gzip.open(target, 'rb') as inp, restored.open('wb') as out:
            shutil.copyfileobj(inp, out, 1024 * 1024)
        if digest(raw) != digest(restored):
            raise RuntimeError('Analytics restore mismatch')
        raw.unlink()
    else:
        shutil.copyfile(raw, restored)
    with closing(sqlite3.connect(restored.as_uri() + '?mode=ro&immutable=1', uri=True)) as check:
        # Only the isolated, immutable restore is mapped. The OS can reclaim pages
        # during the random index lookups on small production machines.
        check.execute('PRAGMA mmap_size=1073741824')
        if check.execute('PRAGMA integrity_check').fetchall() != [('ok',)]:
            raise RuntimeError('Integrity check failed for ' + source.name)
        if check.execute('PRAGMA foreign_key_check').fetchone():
            raise RuntimeError('Foreign key error in ' + source.name)
        tables = {r[0] for r in check.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        required = REQUIRED.get(source.name, set())
        if (source.name == 'analytics.sqlite3' or os.environ.get('GENTV_REQUIRE_ALL_DB') == '1') and not required <= tables:
            raise RuntimeError('Missing tables in ' + source.name)
        rows = {name: check.execute('SELECT count(*) FROM ' + name).fetchone()[0]
                for name in sorted(tables & required)}
    restored.unlink()
    return dict(file=target.name, size=target.stat().st_size, sha256=digest(target), rows=rows)


def main():
    os.umask(0o077)
    state = Path(os.environ.get('GENTV_STATE_DIR', '/var/lib/gentv-tv')).resolve()
    root = Path(os.environ.get('GENTV_BACKUP_DIR', '/var/backups/gentv-tv')).resolve()
    keep = int(os.environ.get('GENTV_KEEP_SNAPSHOTS', '14'))
    if keep < 1:
        raise ValueError('Need at least one snapshot')
    sources = sorted(state.glob('*.sqlite3'))
    if os.environ.get('GENTV_REQUIRE_ALL_DB') == '1' and not REQUIRED.keys() <= {p.name for p in sources}:
        raise RuntimeError('Missing GenTV database')
    root.mkdir(parents=True, exist_ok=True, mode=0o700)
    size = sum(p.stat().st_size for p in sources)
    if shutil.disk_usage(root).free < size * 3 + 512 * 1024**2:
        raise RuntimeError('Insufficient free space for safe snapshot and restore')
    stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
    stage = Path(tempfile.mkdtemp(prefix='.' + stamp, dir=root))
    try:
        databases = {p.name: snapshot(p, stage) for p in sources}
        for p in state.glob('update*.json'):
            shutil.copyfile(p, stage / p.name)
            json.loads((stage / p.name).read_bytes())
        manifest = dict(version=1, verifiedAt=int(time.time()), databases=databases)
        (stage / 'verified.json').write_text(json.dumps(manifest, sort_keys=True))
        stage.rename(root / stamp)
    except BaseException:
        shutil.rmtree(stage, ignore_errors=True)
        raise
    snapshots = sorted(p for p in root.iterdir() if SNAPSHOT.fullmatch(p.name)
                       and not p.is_symlink() and p.is_dir())
    for old in snapshots[:-keep]:
        shutil.rmtree(old)
    print(f'Verified {len(databases)} complete databases in {stamp}')


if __name__ == '__main__':
    main()
