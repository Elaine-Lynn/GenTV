"""Fast live probes. Full integrity checks run on restored copies in backup.py."""
from contextlib import closing
import json
import os
from pathlib import Path
import sqlite3
import tempfile
import time
import urllib.request

from backup import REQUIRED, SNAPSHOT


def check(state, backups):
    now = time.time()
    snapshots = sorted(p for p in backups.iterdir() if SNAPSHOT.fullmatch(p.name)
                       and p.is_dir() and not p.is_symlink())
    if not snapshots:
        raise RuntimeError('No verified backup')
    latest = snapshots[-1]
    manifest = json.loads((latest / 'verified.json').read_text())
    if manifest['version'] != 1 or not 0 <= now - manifest['verifiedAt'] < 48 * 3600:
        raise RuntimeError('Verified backup is stale')
    live = {p.name: p for p in state.glob('*.sqlite3')}
    if os.environ.get('GENTV_REQUIRE_ALL_DB') == '1' and not REQUIRED.keys() <= live.keys():
        raise RuntimeError('Missing live database')
    for name, source in live.items():
        item = manifest['databases'][name]
        target = latest / item['file']
        if target.parent != latest or not target.is_file() or target.is_symlink() or target.stat().st_size != item['size']:
            raise RuntimeError('Missing or truncated snapshot for ' + name)
        with closing(sqlite3.connect(source.as_uri() + '?mode=ro', uri=True, timeout=5)) as db:
            db.execute('PRAGMA query_only=ON')
            for table in REQUIRED.get(name, ()):
                if table not in item['rows']:
                    raise RuntimeError('Unverified table ' + table)
                db.execute('SELECT 1 FROM ' + table + ' LIMIT 1').fetchone()
    if any((state / 'analytics-spool').glob('*.rejected')):
        raise RuntimeError('Analytics queue needs review')
    # Rotated files keep their original mtime. A stuck writer retains its oldest file.
    for p in (state / 'analytics-spool').glob('*.jsonl'):
        try:
            stat = p.stat()
        except FileNotFoundError:
            continue
        if stat.st_size and now - stat.st_mtime > 300:
            raise RuntimeError('Unflushed analytics queue')
    return manifest['verifiedAt']


def main():
    state = Path(os.environ.get('GENTV_STATE_DIR', '/var/lib/gentv-tv')).resolve()
    backups = Path(os.environ.get('GENTV_BACKUP_DIR', '/var/backups/gentv-tv'))
    status = dict(ok=False, checkedAt=int(time.time()))
    try:
        with urllib.request.urlopen('http://127.0.0.1:18765/tv/wallpaper', timeout=10) as response:
            if not json.load(response)['wallpapers']:
                raise RuntimeError('Empty wallpaper feed')
        status['backupVerifiedAt'] = check(state, backups)
        status['ok'] = True
    finally:
        with tempfile.NamedTemporaryFile(mode='w', dir=state, delete=False) as f:
            json.dump(status, f)
        os.replace(f.name, state / 'health.json')


if __name__ == '__main__':
    main()
