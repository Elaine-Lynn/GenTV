"""Usage analytics with server-verified production provenance."""
import atexit
from collections import defaultdict
from contextlib import closing, contextmanager
import hashlib
import hmac
import secrets
import json
import os
import re
import sqlite3
import stat
import sys
import threading
import time
import uuid
from datetime import datetime, timezone, timedelta
from pathlib import Path

SPOOL_DIR_NAME = 'analytics-spool'
FLUSH_INTERVAL_SEC = float(os.environ.get('GENTV_ANALYTICS_FLUSH_INTERVAL', '15'))
FLUSH_MAX_BYTES = int(os.environ.get('GENTV_ANALYTICS_FLUSH_BYTES', str(256 * 1024)))
MAX_SPOOL_BYTES = int(os.environ.get('GENTV_ANALYTICS_MAX_SPOOL_BYTES', str(16 * 1024 * 1024)))
MAX_EVENTS_PER_DEVICE_FLUSH = int(os.environ.get('GENTV_ANALYTICS_MAX_EVENTS_PER_DEVICE', '60'))

_spool_lock = threading.Lock()
_schema_lock = threading.Lock()
_schema_ready = {}
_device_secret_cache = {}
_flusher_lock = threading.Lock()
_flusher_states = set()
_flusher_event = threading.Event()
_flusher_started = False
_flush_seq = 0

SCREENS = set('welcome unsupported get_ready connect hub review tidying home_screen done remote send_files check rescue space ads apps settings desktop home inputs launcher_settings quick_settings update app_library screensaver privacy other'.split())
ACTIONS = set('launch_app open_inputs switch_input open_network open_settings reorder open_module edit_dock remote_key download_update install_update'.split())
RESULTS = {
    'app_open': {''}, 'heartbeat': {''}, 'session_duration': {''}, 'screen_view': SCREENS, 'action': ACTIONS,
    'tidy_complete': {''}, 'connection_result': {'connected','denied','unreachable','failed'},
    'file_send_result': {'sent','failed','no_space','cancelled'},
    'update_check': {'current','available','failed','unconfigured'},
    'feedback_submit': {'success','failed','unconfigured'},
}
APPS = {'gentv_tv': 'GenTV Launcher', 'gentv_mobile': 'GenTV 手机伴侣', 'gentv_agent': 'GenTV Agent'}
# Lowest Android API level each app can run on (launcher/ and phone/ minSdk).
MIN_SDK = {'gentv_tv': 17, 'gentv_mobile': 26}
TRAFFIC_LABELS = {'production':'已验证正式流量', 'test':'测试 / 模拟器', 'unverified':'未验证来源 / 历史流量'}
AGENT_SCREENS = {'chat','devices','restore','settings'}
AGENT_ACTIONS = {'new_chat','connect_device','execute_plan','disconnect_device'} | {
    'feature_'+name for name in 'health install launcher desktop restore ads caches performance network picture resources'.split()
}
QUESTION_TOPICS = {
    'network':'网络', 'performance':'卡顿', 'picture':'画质', 'audio':'声音', 'resources':'影视资源',
    'launcher':'桌面', 'install':'安装应用', 'ads':'广告', 'caches':'缓存清理', 'privacy':'隐私权限',
    'restore':'恢复', 'health':'体检诊断', 'remote':'遥控与投屏', 'screenshot':'截图分析', 'other':'其他',
}
QUESTION_RESULTS = {
    'answered':'已回复', 'clarify':'待补充', 'needs_connection':'待连接', 'unsupported':'不支持',
    'awaiting_action':'待确认或补充附件', 'partial':'部分结果', 'failed':'失败', 'cancelled':'取消',
}
AGENT_RESULTS = {
    **{name:RESULTS[name] for name in ('app_open','heartbeat','session_duration','connection_result')},
    'screen_view':AGENT_SCREENS, 'action':AGENT_ACTIONS,
    'question':{topic+':'+outcome for topic in QUESTION_TOPICS for outcome in QUESTION_RESULTS},
}
DAY_MS = 86400000
EVENT_DAYS = 30
# Durations are added to the daily totals on arrival, and Umeng has the TV app's screens and actions in
# more detail, so these raw rows mostly serve retries. Events older than 48 hours are refused, which
# makes three days enough to recognise every resend.
SHORT_DAYS = 3
SHORT_APPS = ('gentv_tv',)
SHORT_EVENTS = ('heartbeat','session_duration')
# A request converts an older database up to this size itself; larger ones need `analytics.py compact`.
INLINE_COMPACT_BYTES = 32 * 1024 * 1024
# An event points at its session by number instead of repeating the app, installation and session
# text in the row and in every index. The `event_details` view has the readable columns for reports.
# The production backup checks this exact set of tables, so adding or renaming one needs its policy updated.
SCHEMA = '''
CREATE TABLE IF NOT EXISTS device_secret(id INTEGER PRIMARY KEY CHECK(id=1), value BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS device_aliases(app TEXT,traffic TEXT,install TEXT,device TEXT,
 PRIMARY KEY(app,traffic,install));
CREATE TABLE IF NOT EXISTS installs(app TEXT, traffic TEXT, install TEXT, first_day TEXT, last_day TEXT,
 PRIMARY KEY(app,traffic,install));
CREATE TABLE IF NOT EXISTS activity(day TEXT,app TEXT,traffic TEXT,install TEXT,version TEXT,seconds INTEGER DEFAULT 0,
 sessions INTEGER DEFAULT 0,events INTEGER DEFAULT 0,android_sdk INTEGER, PRIMARY KEY(day,app,traffic,install,version));
CREATE TABLE IF NOT EXISTS sessions(id INTEGER PRIMARY KEY,app TEXT,traffic TEXT,install TEXT,session TEXT,
 started INTEGER,last_seen INTEGER,version TEXT, UNIQUE(app,traffic,install,session));
CREATE TABLE IF NOT EXISTS events(stream INTEGER NOT NULL,sequence INTEGER NOT NULL,id BLOB NOT NULL,occurred INTEGER,
 received INTEGER,expires INTEGER NOT NULL,version TEXT,name TEXT,value TEXT,seconds INTEGER,
 PRIMARY KEY(stream,sequence)) WITHOUT ROWID;
CREATE UNIQUE INDEX IF NOT EXISTS events_id ON events(stream,id);
CREATE INDEX IF NOT EXISTS events_expires ON events(expires);
CREATE INDEX IF NOT EXISTS sessions_expiry ON sessions(last_seen);
CREATE INDEX IF NOT EXISTS activity_expiry ON activity(day);
CREATE INDEX IF NOT EXISTS installs_expiry ON installs(last_day);
CREATE INDEX IF NOT EXISTS activity_range ON activity(app,traffic,day);
CREATE INDEX IF NOT EXISTS installs_cohort ON installs(app,traffic,first_day);
CREATE VIEW IF NOT EXISTS event_details AS SELECT s.app AS app,
 CASE typeof(e.id) WHEN 'blob' THEN lower(substr(hex(e.id),1,8)||'-'||substr(hex(e.id),9,4)||'-'||substr(hex(e.id),13,4)
  ||'-'||substr(hex(e.id),17,4)||'-'||substr(hex(e.id),21)) ELSE e.id END AS id,
 s.traffic AS traffic,s.install AS install,s.session AS session,e.occurred AS occurred,e.received AS received,
 e.sequence AS sequence,e.version AS version,e.name AS name,e.value AS value,e.seconds AS seconds
 FROM events e JOIN sessions s ON s.id=e.stream;
'''


def needs_compaction(db):
    """Earlier releases repeated the app, installation and session in every `events` row."""
    return any(name=='app' for _,name,*_ in db.execute('PRAGMA table_info(events)'))


def has_verified_traffic(db):
    if not needs_compaction(db):
        return True
    return any(name=='traffic' and key_position for _,name,_,_,_,key_position in db.execute('PRAGMA table_info(events)'))


def event_days(app, name):
    return SHORT_DAYS if app in SHORT_APPS or name in SHORT_EVENTS else EVENT_DAYS


def expiry(app, name, received):
    return received+event_days(app,name)*DAY_MS


def pack_id(value):
    try:
        return uuid.UUID(value).bytes
    except ValueError:
        return value


def previous_copy(path):
    """Where compact() leaves the database it replaced; not *.sqlite3, so backups skip it."""
    return path.with_name(path.name+'.before-compact')


def compact(path):
    """Rewrite a database from an earlier release into the current layout; False if already current.

    The result is a separate file that replaces the original only after its totals match. The original
    stays next to it for a rollback until retention.py removes it.
    """
    before=path.stat().st_ino
    target=path.with_name(path.name+'.compacting')
    now=int(time.time()*1000)
    with closing(sqlite3.connect(path,timeout=20,isolation_level=None)) as lock:
        # Holds off writers until the new file is in place. Reports can keep reading.
        lock.execute('BEGIN IMMEDIATE')
        if path.stat().st_ino!=before or not needs_compaction(lock):
            return False
        verified=has_verified_traffic(lock)
        for leftover in (target,target.with_name(target.name+'-journal')):
            leftover.unlink(missing_ok=True)
        os.close(os.open(target,os.O_RDWR|os.O_CREAT|os.O_EXCL,0o600))
        try:
            with closing(sqlite3.connect(target,uri=True,isolation_level=None)) as db:
                db.create_function('pack_id',1,pack_id,deterministic=True)
                db.create_function('expiry',3,expiry,deterministic=True)
                db.execute('PRAGMA cache_size=-65536')
                db.executescript(SCHEMA)
                db.execute('ATTACH ? AS old',(path.absolute().as_uri()+'?mode=ro',))
                db.execute('BEGIN')
                # Production used to be declared by the client. Retain all of that data as unverified.
                traffic='traffic' if verified else "CASE traffic WHEN 'production' THEN 'unverified' ELSE traffic END"
                for table in ('device_secret','device_aliases','installs','activity','sessions'):
                    columns=[name for _,name,*_ in db.execute(f'PRAGMA old.table_info({table})')]
                    if columns:
                        values=','.join(traffic if name=='traffic' else name for name in columns)
                        db.execute(f"INSERT INTO main.{table}({','.join(columns)}) SELECT {values} FROM old.{table}")
                kept=f'expiry(app,name,received)>={now}'
                source=f'(SELECT *,{traffic} AS source FROM old.events WHERE {kept})'
                match='s.app=e.app AND s.traffic=e.source AND s.install=e.install AND s.session=e.session'
                # Sessions used to expire up to two days before the last of their events.
                db.execute(f'''INSERT INTO main.sessions(app,traffic,install,session,started,last_seen,version)
                  SELECT e.app,e.source,e.install,e.session,min(e.occurred),max(e.occurred),max(e.version) FROM {source} e
                  WHERE NOT EXISTS(SELECT 1 FROM main.sessions s WHERE {match}) GROUP BY 1,2,3,4''')
                db.execute(f'''INSERT INTO main.events(stream,sequence,id,occurred,received,expires,version,name,value,seconds)
                  SELECT s.id,e.sequence,pack_id(e.id),e.occurred,e.received,expiry(e.app,e.name,e.received),e.version,e.name,e.value,e.seconds
                  FROM {source} e JOIN main.sessions s ON {match}''')
                for new,old in (('events',f'events WHERE {kept}'),('installs','installs'),('activity','activity')):
                    if db.execute(f'SELECT count(*) FROM main.{new}').fetchone()!=db.execute(f'SELECT count(*) FROM old.{old}').fetchone():
                        raise sqlite3.IntegrityError('compacted '+new+' does not match')
                totals='SELECT total(seconds),total(sessions),total(events) FROM {}.activity'
                # Seconds are fractions, so their sum may round differently.
                if any(abs(a-b)>=1 for a,b in zip(*(db.execute(totals.format(name)).fetchone() for name in ('main','old')))):
                    raise sqlite3.IntegrityError('compacted totals do not match')
                db.execute('COMMIT')
            previous_copy(path).unlink(missing_ok=True)
            os.link(path,previous_copy(path))
            os.replace(target,path)
        except BaseException:
            target.unlink(missing_ok=True)
            raise
    return True


class SignatureRejected(Exception):
    """The analytics source could not be authenticated."""


def resolve_traffic(app, claimed, raw, signature):
    if signature:
        if claimed!='production' or not re.fullmatch(r'[a-f0-9]{64}', signature):
            raise SignatureRejected('untrusted analytics source')
        filename = os.environ.get('GENTV_ANALYTICS_' + app.upper() + '_KEY_FILE')
        key = None
        if filename:
            try:
                with os.fdopen(os.open(filename, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK), 'rb') as file:
                    info = os.fstat(file.fileno())
                    if stat.S_ISREG(info.st_mode) and info.st_uid==os.geteuid() and not info.st_mode & 0o077:
                        key = file.read(1024).strip()
            except PermissionError:
                raise
            except OSError:
                pass
        if not key or len(key)<32:
            raise SignatureRejected('untrusted analytics source')
        expected=hmac.new(key, raw, hashlib.sha256).hexdigest()
        if not hmac.compare_digest(expected, signature):
            raise SignatureRejected('untrusted analytics source')
        return 'production'
    return 'test' if claimed=='test' else 'unverified'


def ident(value):
    if not isinstance(value,str) or str(uuid.UUID(value)) != value:
        raise ValueError('canonical UUID required')
    return value

def normalize_mac(value):
    """Ignore unavailable, placeholder, multicast and locally administered MACs."""
    if not isinstance(value, str):
        raise ValueError('mac type')
    compact=value.strip().replace(':','').replace('-','').lower()
    if not re.fullmatch(r'[0-9a-f]{12}',compact):
        return ''
    octets=bytes.fromhex(compact)
    if not any(octets) or octets[0] & 3:
        return ''
    return ':'.join(f'{b:02x}' for b in octets)


def day(ms):
    return datetime.fromtimestamp(ms/1000,timezone.utc).date().isoformat()

def _ensure_db_ready(path):
    key = str(path)
    if path.exists() and _schema_ready.get(key) == path.stat().st_ino:
        return
    with _schema_lock:
        if path.exists() and _schema_ready.get(key) == path.stat().st_ino:
            return
        path.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(path, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            os.fchmod(fd, 0o600)
        finally:
            os.close(fd)
        with closing(sqlite3.connect(path, timeout=15)) as db:
            outdated = needs_compaction(db)
        if outdated:
            if path.stat().st_size > INLINE_COMPACT_BYTES:
                # Too slow for a request. Apps keep their queue and resend after this 503.
                raise sqlite3.OperationalError('run analytics.py compact first')
            compact(path)
        with closing(sqlite3.connect(path, timeout=15)) as db, db:
            db.executescript(SCHEMA)
        _schema_ready[key] = path.stat().st_ino
        _device_secret_cache.pop(key, None)


def _get_device_secret(state):
    path = state / 'analytics.sqlite3'
    key = str(path)
    secret = _device_secret_cache.get(key)
    if secret is not None:
        return secret
    _ensure_db_ready(path)
    with _schema_lock:
        secret = _device_secret_cache.get(key)
        if secret is not None:
            return secret
        with closing(sqlite3.connect(path, timeout=15)) as db, db:
            db.execute('BEGIN IMMEDIATE')
            db.execute('INSERT OR IGNORE INTO device_secret VALUES(1,?)', (secrets.token_bytes(32),))
            secret = db.execute('SELECT value FROM device_secret WHERE id=1').fetchone()[0]
        _device_secret_cache[key] = secret
        return secret


def _spool_dir(state):
    d = state / SPOOL_DIR_NAME
    d.mkdir(parents=True, exist_ok=True)
    if d.stat().st_mode & 0o077:
        d.chmod(0o700)
    return d


@contextmanager
def _file_lock(path):
    # The Linux service can have overlapping workers during a graceful reload.
    import fcntl
    with open(path, 'a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        yield


def _sync_dir(directory):
    fd = os.open(directory, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def _append_spool(state, record):
    directory = _spool_dir(state)
    pending = directory / 'pending.jsonl'
    line = (json.dumps(record, separators=(',', ':')) + '\n').encode()
    with _spool_lock, _file_lock(directory / '.append.lock'):
        # Count rotated files too: SQLite may be unavailable for several cycles.
        used = sum(p.stat().st_size for p in directory.iterdir() if p.suffix in ('.jsonl', '.rejected'))
        if used + len(line) > MAX_SPOOL_BYTES:
            raise OSError('analytics spool full')
        fd = os.open(pending, os.O_RDWR | os.O_CREAT | os.O_APPEND, 0o600)
        try:
            size = os.fstat(fd).st_size
            if size and os.pread(fd, 1, size - 1) != b'\n':
                # Isolate a torn final record from the next acknowledged request.
                line = b'\n' + line
            try:
                if os.write(fd, line) != len(line):
                    raise OSError('short spool write')
                os.fsync(fd)
                if not size:
                    _sync_dir(directory)
            except OSError:
                os.ftruncate(fd, size)
                raise
        finally:
            os.close(fd)
    if size + len(line) >= FLUSH_MAX_BYTES:
        _flusher_event.set()


def _rotate_pending(state):
    global _flush_seq
    d = _spool_dir(state)
    pending = d / 'pending.jsonl'
    with _spool_lock, _file_lock(d / '.append.lock'):
        try:
            if pending.stat().st_size == 0:
                return None
        except FileNotFoundError:
            return None
        _flush_seq += 1
        rotated = d / f'flush-{int(time.time()*1000):013d}-{os.getpid()}-{_flush_seq:06d}.jsonl'
        os.replace(pending, rotated)
        _sync_dir(d)
        return rotated


def _flush_records_to_db(path, records):
    if not records:
        return 0
    _ensure_db_ready(path)

    # Group all buffered batches by single device (app, traffic, install) so each
    # device's alias, install dates, sessions, and daily activity are aggregated
    # in memory and written once per flush transaction.
    by_device = {}
    for rec in records:
        dev_key = (rec['a'], rec['t'], rec['i'])
        bucket = by_device.get(dev_key)
        if bucket is None:
            bucket = {'alias': '', 'events': []}
            by_device[dev_key] = bucket
        if rec.get('d') and not bucket['alias']:
            bucket['alias'] = rec['d']
        ver = rec['v']
        sdk = rec['k']
        sess = rec['s']
        recv = rec['n']
        for ev in rec['e']:
            # ev = [eid, at, seq, name, value, seconds]
            bucket['events'].append((sess, ver, sdk, recv, ev[0], ev[1], ev[2], ev[3], ev[4], ev[5]))

    inserted_total = 0
    with closing(sqlite3.connect(path, timeout=15, isolation_level=None)) as db:
        db.execute('PRAGMA temp_store=MEMORY')
        db.execute('PRAGMA cache_size=-8192')
        db.execute('BEGIN IMMEDIATE')
        try:
            for (app, traffic, install), bucket in by_device.items():
                alias = bucket['alias']
                if alias:
                    # Keep the first valid binding if network interfaces later change.
                    db.execute('INSERT OR IGNORE INTO device_aliases VALUES(?,?,?,?)', (app, traffic, install, alias))

                dev_events = bucket['events']
                # Group by session for minimal session table round-trips.
                by_sess = defaultdict(list)
                for item in dev_events:
                    by_sess[item[0]].append(item)

                install_min_day = None
                install_max_day = None
                # (day, version) -> [delta_seconds, delta_sessions, delta_events, sdk_override, sdk_fallback]
                act_deltas = {}
                act_session_dec = defaultdict(int)

                for sess, sitems in by_sess.items():
                    old = db.execute(
                        'SELECT started,version,id,last_seen FROM sessions WHERE app=? AND traffic=? AND install=? AND session=?',
                        (app, traffic, install, sess),
                    ).fetchone()
                    if old:
                        sess_started, sess_ver, stream, sess_last = old
                        sess_existed = True
                    else:
                        sess_existed = False
                        sess_started = None
                        sess_ver = None
                        sess_last = None
                        stream = None
                    sess_dirty = False

                    for _, ver, sdk, recv, eid, at, seq, name, value, seconds in sitems:
                        if stream is None:
                            stream = db.execute(
                                'INSERT INTO sessions(app,traffic,install,session,started,last_seen,version) VALUES(?,?,?,?,?,?,?)',
                                (app, traffic, install, sess, at, at, ver),
                            ).lastrowid
                            sess_started = at
                            sess_last = at
                            sess_ver = ver
                            fresh = 1
                        else:
                            fresh = 0

                        cur = db.execute(
                            'INSERT OR IGNORE INTO events(stream,sequence,id,occurred,received,expires,version,name,value,seconds) VALUES(?,?,?,?,?,?,?,?,?,?)',
                            (stream, seq, pack_id(eid), at, recv, expiry(app, name, recv), ver, name, value, seconds),
                        )
                        if not cur.rowcount:
                            continue
                        inserted_total += 1

                        d = day(at)
                        if install_min_day is None or d < install_min_day:
                            install_min_day = d
                        if install_max_day is None or d > install_max_day:
                            install_max_day = d

                        if sess_existed and at < sess_started and (day(sess_started) != d or sess_ver != ver):
                            act_session_dec[(day(sess_started), sess_ver)] += 1
                            fresh = 1

                        if at < sess_started:
                            sess_started = at
                            sess_ver = ver
                            sess_dirty = True
                        if at > sess_last:
                            sess_last = at
                            sess_dirty = True
                        sess_existed = True

                        ak = (d, ver)
                        entry = act_deltas.get(ak)
                        if entry is None:
                            act_deltas[ak] = [0.0, fresh, 1, sdk, sdk]
                        else:
                            entry[1] += fresh
                            entry[2] += 1
                            entry[3] = sdk

                        # Split foreground intervals at UTC midnight. Delta events are <=120 s.
                        cursor = at - seconds * 1000
                        while cursor < at:
                            next_midnight = int((datetime.fromtimestamp(cursor / 1000, timezone.utc).replace(hour=0, minute=0, second=0, microsecond=0) + timedelta(days=1)).timestamp() * 1000)
                            stop = min(at, next_midnight)
                            amount = (stop - cursor) / 1000.0
                            cd = day(cursor)
                            if install_min_day is None or cd < install_min_day:
                                install_min_day = cd
                            ck = (cd, ver)
                            centry = act_deltas.get(ck)
                            if centry is None:
                                act_deltas[ck] = [amount, 0, 0, None, sdk]
                            else:
                                centry[0] += amount
                                if centry[4] is None:
                                    centry[4] = sdk
                            cursor = stop

                    if stream is not None and sess_dirty:
                        db.execute(
                            'UPDATE sessions SET version=?,started=?,last_seen=? WHERE id=?',
                            (sess_ver, sess_started, sess_last, stream),
                        )

                if install_min_day is not None:
                    db.execute(
                        'INSERT INTO installs VALUES(?,?,?,?,?) ON CONFLICT(app,traffic,install) DO UPDATE SET first_day=MIN(first_day,excluded.first_day),last_day=MAX(last_day,excluded.last_day)',
                        (app, traffic, install, install_min_day, install_max_day),
                    )
                for (ad, av), (dsec, dsess, devts, sdk_ovr, sdk_fb) in act_deltas.items():
                    if devts > 0:
                        db.execute(
                            'INSERT INTO activity(day,app,traffic,install,version,seconds,sessions,events,android_sdk) VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(day,app,traffic,install,version) DO UPDATE SET seconds=seconds+excluded.seconds,sessions=sessions+excluded.sessions,events=events+excluded.events,android_sdk=excluded.android_sdk',
                            (ad, app, traffic, install, av, dsec, dsess, devts, sdk_ovr),
                        )
                    else:
                        db.execute(
                            'INSERT INTO activity(day,app,traffic,install,version,seconds,sessions,events,android_sdk) VALUES(?,?,?,?,?,?,0,0,?) ON CONFLICT(day,app,traffic,install,version) DO UPDATE SET seconds=seconds+excluded.seconds,android_sdk=COALESCE(activity.android_sdk,excluded.android_sdk)',
                            (ad, app, traffic, install, av, dsec, sdk_fb),
                        )
                for (old_d, old_v), dec in act_session_dec.items():
                    db.execute(
                        'UPDATE activity SET sessions=MAX(0,sessions-?) WHERE day=? AND app=? AND traffic=? AND install=? AND version=?',
                        (dec, old_d, app, traffic, install, old_v),
                    )
            db.execute('COMMIT')
        except BaseException:
            db.execute('ROLLBACK')
            raise
    return inserted_total


def _drain_file(path, source):
    # A replay after a crash uses the same session, event IDs and sequence numbers.
    # Bound memory and per-device work per transaction, never truncate an acknowledged batch.
    records = []
    counts = defaultdict(int)
    inserted = total = malformed = 0
    with source.open('rb') as stream:
        for line in stream:
            try:
                rec = json.loads(line)
                key = (rec['a'], rec['t'], rec['i'])
                n = len(rec['e'])
                if not all(k in rec for k in ('v', 'k', 's', 'n')) or not all(len(e) == 6 for e in rec['e']):
                    raise ValueError('invalid queue record')
            except (ValueError, KeyError, TypeError):
                # Don't let a torn append block subsequent, acknowledged records.
                malformed += 1
                continue
            if records and (total + n > 5000 or
                            (MAX_EVENTS_PER_DEVICE_FLUSH > 0 and counts[key] + n > MAX_EVENTS_PER_DEVICE_FLUSH)):
                inserted += _flush_records_to_db(path, records)
                records.clear()
                counts.clear()
                total = 0
            records.append(rec)
            total += n
            counts[key] += n
    return inserted + _flush_records_to_db(path, records), malformed


def flush_spool(state):
    state = Path(state)
    d = _spool_dir(state)
    inserted = 0
    with _file_lock(d / '.flush.lock'):
        _rotate_pending(state)
        for source in sorted(d.glob('flush-*.jsonl')):
            count, malformed = _drain_file(state / 'analytics.sqlite3', source)
            inserted += count
            with _spool_lock, _file_lock(d / '.append.lock'):
                if malformed:
                    source.rename(source.with_suffix('.rejected'))
                    print(f'analytics spool: {malformed} unreadable records quarantined', file=sys.stderr)
                else:
                    source.unlink()
                _sync_dir(d)
    return inserted


def _flusher_loop():
    while True:
        _flusher_event.wait(timeout=FLUSH_INTERVAL_SEC)
        _flusher_event.clear()
        with _flusher_lock:
            states = list(_flusher_states)
        for st in states:
            try:
                flush_spool(st)
            except Exception as exc:
                print(f'analytics flush error: {type(exc).__name__}', file=sys.stderr, flush=True)


def _shutdown_flush():
    with _flusher_lock:
        states = list(_flusher_states)
    for st in states:
        try:
            flush_spool(st)
        except Exception as exc:
            print(f'analytics shutdown flush failed: {type(exc).__name__}', file=sys.stderr)


def _ensure_flusher(state):
    global _flusher_started
    with _flusher_lock:
        _flusher_states.add(str(state))
        if not _flusher_started:
            _flusher_started = True
            t = threading.Thread(target=_flusher_loop, name='gentv-analytics-flusher', daemon=True)
            t.start()
            atexit.register(_shutdown_flush)


def recover_spool(state):
    directory = state / SPOOL_DIR_NAME
    if directory.is_dir() and any(directory.glob('*.jsonl')):
        _ensure_flusher(state)
        _flusher_event.set()


def ingest(environ, state):
    length=int(environ.get('CONTENT_LENGTH','0'))
    if not 0 < length <= 65536:raise ValueError('body size')
    raw=environ['wsgi.input'].read(length)
    batch=json.loads(raw)
    if not isinstance(batch,dict):raise ValueError('schema')
    fields={'schema_version','app','app_version','install_id','session_id','traffic','events'}
    schema=batch.get('schema_version')
    app=batch.get('app');traffic=batch.get('traffic');version=batch.get('app_version')
    if app not in APPS or traffic not in ('production','test'):raise ValueError('app/traffic')
    traffic=resolve_traffic(app,traffic,raw,environ.get('HTTP_X_GENTV_ANALYTICS_SIGNATURE',''))
    if app=='gentv_agent':
        if type(schema) is not int or schema!=4 or set(batch)!=fields:raise ValueError('schema')
        vocabulary=AGENT_RESULTS;sdk=None
    else:
        fields.add('android_sdk')
        if type(schema) is not int or schema not in (2,3) or set(batch)!=(fields if schema==2 else fields|{'mac_address'}):raise ValueError('schema')
        sdk=batch['android_sdk']
        if type(sdk) is not int or not MIN_SDK[app]<=sdk<=100:raise ValueError('sdk')
        vocabulary=RESULTS
    mac=normalize_mac(batch['mac_address']) if schema==3 else ''
    if not isinstance(version,str) or not re.fullmatch(r'[0-9]+(?:\.[0-9]+){0,2}(?:-[a-zA-Z0-9.]+)?',version) or len(version)>40:raise ValueError('version')
    install=hashlib.sha256((app+':'+ident(batch['install_id'])).encode()).hexdigest()
    session=ident(batch['session_id']);rows=batch['events'];now=int(time.time()*1000)
    if not isinstance(rows,list) or not 1<=len(rows)<=50:raise ValueError('batch')
    validated=[]
    for r in rows:
        if not isinstance(r,dict) or set(r)!={'event_id','occurred_at','sequence','name','value','foreground_seconds'}:raise ValueError('event fields')
        eid=ident(r['event_id']);at=r['occurred_at'];seq=r['sequence'];name=r['name'];value=r['value'];seconds=r['foreground_seconds']
        if type(at) is not int or not now-2*86400000<=at<=now+300000:raise ValueError('timestamp')
        if type(seq) is not int or not 0<=seq<=2**31-1:raise ValueError('sequence')
        if not isinstance(name,str) or not isinstance(value,str) or name not in vocabulary or value not in vocabulary[name]:raise ValueError('vocabulary')
        if type(seconds) is not int or not 0<=seconds<=120 or (seconds and name not in ('heartbeat','session_duration')):raise ValueError('duration')
        validated.append((eid,at,seq,name,value,seconds))
    _ensure_db_ready(state / 'analytics.sqlite3')
    # Hash MAC before touching disk so raw MACs never enter spool files or SQLite.
    device = ''
    if mac:
        secret = _get_device_secret(state)
        device = hmac.new(secret, (app + ':' + mac).encode(), hashlib.sha256).hexdigest()
    _append_spool(state, {
        'a': app, 't': traffic, 'v': version, 'k': sdk,
        'i': install, 's': session, 'd': device, 'n': now, 'e': validated,
    })
    _ensure_flusher(state)
    return '204 No Content',b''

def prune(db, now):
    if needs_compaction(db):
        return
    db.execute('DELETE FROM events WHERE expires < ?',(now,))
    # A late upload can outlive its session's last_seen; events need their session row.
    db.execute('DELETE FROM sessions WHERE last_seen < ? AND NOT EXISTS (SELECT 1 FROM events e WHERE e.stream=sessions.id)',(now-EVENT_DAYS*DAY_MS,))
    cutoff=day(now-400*DAY_MS)
    db.execute('DELETE FROM activity WHERE day < ?',(cutoff,))
    # Retain cohort metadata only while there is retained activity for that installation.
    deleted=db.execute('DELETE FROM installs WHERE last_day < ?',(cutoff,)).rowcount
    if deleted>0 and db.execute("SELECT 1 FROM sqlite_master WHERE name='device_aliases' AND type='table'").fetchone():db.execute('DELETE FROM device_aliases WHERE NOT EXISTS (SELECT 1 FROM installs i WHERE i.app=device_aliases.app AND i.traffic=device_aliases.traffic AND i.install=device_aliases.install)')


if __name__=='__main__':
    if len(sys.argv)==3 and sys.argv[1]=='flush':
        count=flush_spool(Path(sys.argv[2]))
        print(f'Flushed {count} analytics events')
        sys.exit(0)
    if len(sys.argv)!=3 or sys.argv[1]!='compact':
        sys.exit('usage: analytics.py compact /path/to/analytics.sqlite3 | analytics.py flush /path/to/state_dir')
    database=Path(sys.argv[2])
    if not database.exists():
        print('No analytics database yet')
    else:
        size=database.stat().st_size
        if compact(database):print(f'Compacted analytics: {size} -> {database.stat().st_size} bytes')
        else:print('Analytics database already compact')
