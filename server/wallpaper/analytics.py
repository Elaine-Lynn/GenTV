"""Usage analytics with server-verified production provenance."""
from contextlib import closing
import hashlib
import hmac
import secrets
import json
import os
import re
import sqlite3
import stat
import sys
import time
import uuid
from datetime import datetime, timezone, timedelta
from pathlib import Path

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
    state.mkdir(parents=True,exist_ok=True)
    path=state/'analytics.sqlite3'
    fd=os.open(path,os.O_RDWR|os.O_CREAT,0o600)
    try:os.fchmod(fd,0o600)
    finally:os.close(fd)
    with closing(sqlite3.connect(path,timeout=5)) as db:
        outdated=needs_compaction(db)
    if outdated:
        if path.stat().st_size>INLINE_COMPACT_BYTES:
            # Too slow for a request. Apps keep their queue and resend after this 503.
            raise sqlite3.OperationalError('run analytics.py compact first')
        compact(path)
    with closing(sqlite3.connect(path,timeout=5)) as db, db:
        db.executescript(SCHEMA)
        db.execute('BEGIN IMMEDIATE')
        # The random server secret is persisted once; ingestion and alias updates
        # share a transaction. Raw MACs and installation UUIDs never enter SQLite.
        if mac:
            db.execute('INSERT OR IGNORE INTO device_secret VALUES(1,?)',(secrets.token_bytes(32),))
            secret=db.execute('SELECT value FROM device_secret WHERE id=1').fetchone()[0]
            device=hmac.new(secret,(app+':'+mac).encode(),hashlib.sha256).hexdigest()
            # Keep the first valid binding if network interfaces later change.
            db.execute('INSERT OR IGNORE INTO device_aliases VALUES(?,?,?,?)',(app,traffic,install,device))
        # One envelope identifies one session. Track accepted events' changes before updating its row once.
        recorded=db.execute('SELECT id,started,version,last_seen FROM sessions WHERE app=? AND traffic=? AND install=? AND session=?',(app,traffic,install,session)).fetchone()
        new_session=recorded is None
        if new_session:
            started=validated[0][1]
            start_version=version
            last_seen=started
            stream=db.execute('INSERT INTO sessions(app,traffic,install,session,started,last_seen,version) VALUES(?,?,?,?,?,?,?)',(app,traffic,install,session,started,last_seen,start_version)).lastrowid
        else:
            stream,started,start_version,last_seen=recorded
        initial_state=started,start_version,last_seen
        for eid,at,seq,name,value,seconds in validated:
            fresh=new_session
            new_session=False
            if not db.execute('INSERT OR IGNORE INTO events(stream,sequence,id,occurred,received,expires,version,name,value,seconds) VALUES(?,?,?,?,?,?,?,?,?,?)',(stream,seq,pack_id(eid),at,now,expiry(app,name,now),version,name,value,seconds)).rowcount:continue
            d=day(at)
            db.execute('INSERT INTO installs VALUES(?,?,?,?,?) ON CONFLICT(app,traffic,install) DO UPDATE SET first_day=MIN(first_day,excluded.first_day),last_day=MAX(last_day,excluded.last_day)',(app,traffic,install,d,d))
            if at<started:
                start_day=day(started)
                if start_day!=d or start_version!=version:
                    db.execute('UPDATE activity SET sessions=MAX(0,sessions-1) WHERE day=? AND app=? AND traffic=? AND install=? AND version=?',(start_day,app,traffic,install,start_version))
                    fresh=True
                started,start_version=at,version
            if last_seen is not None and at>last_seen:
                last_seen=at
            db.execute('INSERT INTO activity(day,app,traffic,install,version,seconds,sessions,events,android_sdk) VALUES(?,?,?,?,?,0,?,1,?) ON CONFLICT(day,app,traffic,install,version) DO UPDATE SET sessions=sessions+excluded.sessions,events=events+1,android_sdk=excluded.android_sdk',(d,app,traffic,install,version,1 if fresh else 0,sdk))
            # Split foreground intervals at UTC midnight. Delta events are <=120 s.
            cursor=at-seconds*1000
            while cursor<at:
                next_midnight=int((datetime.fromtimestamp(cursor/1000,timezone.utc).replace(hour=0,minute=0,second=0,microsecond=0)+timedelta(days=1)).timestamp()*1000)
                stop=min(at,next_midnight);amount=(stop-cursor)/1000
                db.execute('INSERT INTO activity(day,app,traffic,install,version,seconds,sessions,events,android_sdk) VALUES(?,?,?,?,?,?,0,0,?) ON CONFLICT(day,app,traffic,install,version) DO UPDATE SET seconds=seconds+excluded.seconds,android_sdk=COALESCE(activity.android_sdk,excluded.android_sdk)',(day(cursor),app,traffic,install,version,amount,sdk))
                # First observed duration may start on the prior day.
                db.execute('UPDATE installs SET first_day=MIN(first_day,?) WHERE app=? AND traffic=? AND install=?',(day(cursor),app,traffic,install))
                cursor=stop
        if (started,start_version,last_seen)!=initial_state:
            db.execute('UPDATE sessions SET started=?,version=?,last_seen=? WHERE id=?',(started,start_version,last_seen,stream))
        # Phone paths remain available for 30 days, TV events and raw durations for 3, daily identities for 400.
        prune(db,now)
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
    if len(sys.argv)!=3 or sys.argv[1]!='compact':
        sys.exit('usage: analytics.py compact /path/to/analytics.sqlite3')
    database=Path(sys.argv[2])
    if not database.exists():
        print('No analytics database yet')
    else:
        size=database.stat().st_size
        if compact(database):print(f'Compacted analytics: {size} -> {database.stat().st_size} bytes')
        else:print('Analytics database already compact')
