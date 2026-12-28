"""Read-only schema 2 report queries. All filters are bound SQL parameters."""
from contextlib import closing
import sqlite3
from analytics import event_days, has_verified_traffic, needs_compaction
from datetime import date, timedelta, datetime, timezone


def collect(state,start,end,app='gentv_tv',traffic='production', *, details=True):
    path=state/'analytics.sqlite3'
    if not path.exists():return None
    with closing(sqlite3.connect(path.as_uri()+'?mode=ro',uri=True,timeout=5)) as db, db:
        if details:
            db.execute('PRAGMA cache_size=-24576')
        db.execute('PRAGMA query_only=ON')
        db.execute('BEGIN')
        # Resolve identities at read time: later MAC observations also deduplicate
        # retained history for that installation, without rewriting raw events.
        has_aliases=bool(db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='device_aliases'").fetchone())
        raw_events='main.events' if needs_compaction(db) else 'main.event_details'
        # For broad TV path queries prefer a sequential walk over the stream-keyed
        # table. The default session index order leads to hundreds of thousands
        # of random probes. Narrow agent/mobile requests still use the view.
        if details and app == 'gentv_tv' and raw_events == 'main.event_details':
            raw_events = '''(SELECT s.app,e.id,s.traffic,s.install,s.session,e.occurred,
                e.received,e.sequence,e.version,e.name,e.value,e.seconds
                FROM main.events e CROSS JOIN main.sessions s ON s.id=e.stream)'''
        identity_cte="""installs AS (
          SELECT i.app,i.traffic,coalesce(d.device,i.install) AS install,
                 min(i.first_day) AS first_day,max(i.last_day) AS last_day
          FROM main.installs i LEFT JOIN main.device_aliases d
          ON d.app=i.app AND d.traffic=i.traffic AND d.install=i.install
          GROUP BY i.app,i.traffic,coalesce(d.device,i.install)),
        activity AS (
          SELECT a.day,a.app,a.traffic,coalesce(d.device,a.install) AS install,
                 a.version,a.seconds,a.sessions,a.events
          FROM main.activity a LEFT JOIN main.device_aliases d
          ON d.app=a.app AND d.traffic=a.traffic AND d.install=a.install),
        events AS (
          SELECT e.app,e.id,e.traffic,coalesce(d.device,e.install) AS install,
                 e.session,e.occurred,e.received,e.sequence,e.version,e.name,e.value,e.seconds
          FROM """+raw_events+""" e LEFT JOIN main.device_aliases d
          ON d.app=e.app AND d.traffic=e.traffic AND d.install=e.install)"""
        def execute(sql, parameters=()):
            sql = sql.lstrip()
            cte=identity_cte if has_aliases else 'events AS (SELECT * FROM '+raw_events+')'
            if has_aliases or ' events ' in sql:
                sql='WITH '+cte+(', '+sql[5:] if sql.startswith('WITH ') else ' '+sql)
            return db.execute(sql,parameters)

        if not has_verified_traffic(db):
            traffic={'production':'__no_verified_data__','unverified':'production'}.get(traffic,traffic)
        args=(app,traffic);lo=start.isoformat();hi=end.isoformat()
        by_day = execute("""
            SELECT day,count(DISTINCT install),sum(seconds),sum(sessions)
            FROM activity WHERE app=? AND traffic=? AND day BETWEEN ? AND ? GROUP BY day
        """, args+(lo,hi))
        active, seconds, sessions = {}, {}, {}
        for day, count, duration, session_count in by_day:
            active[day], seconds[day], sessions[day] = count, duration, session_count
        new=dict(execute('SELECT first_day,count(*) FROM installs WHERE app=? AND traffic=? AND first_day BETWEEN ? AND ? GROUP BY first_day',args+(lo,hi)))
        daily=[]
        for i in range((end-start).days+1):
            day=(start+timedelta(days=i)).isoformat();dau=active.get(day,0);sec=seconds.get(day,0)
            daily.append(dict(day=day,new=new.get(day,0),active=dau,seconds=sec,sessions=sessions.get(day,0),average=sec/dau if dau else 0))
        def distinct(a,b):
            return execute('SELECT count(DISTINCT install) FROM activity WHERE app=? AND traffic=? AND day BETWEEN ? AND ?',args+(a,b)).fetchone()[0]
        total=dict(new=sum(r['new'] for r in daily),active=distinct(lo,hi),seconds=sum(r['seconds'] for r in daily),
                   dau=active.get(hi,0),wau=distinct((end-timedelta(days=6)).isoformat(),hi),mau=distinct((end-timedelta(days=29)).isoformat(),hi),sessions=sum(r['sessions'] for r in daily))
        total['average']=total['seconds']/max(1,sum(r['active'] for r in daily))
        total['mac_active']=db.execute(
            'SELECT count(DISTINCT d.device) FROM main.activity a JOIN main.device_aliases d ON d.app=a.app AND d.traffic=a.traffic AND d.install=a.install WHERE a.app=? AND a.traffic=? AND a.day BETWEEN ? AND ?',
            args+(lo,hi)).fetchone()[0] if has_aliases else 0
        total['fallback_active']=total['active']-total['mac_active']

        versions=execute('SELECT version,count(DISTINCT install),sum(seconds) FROM activity WHERE app=? AND traffic=? AND day BETWEEN ? AND ? GROUP BY version ORDER BY count(DISTINCT install) DESC',args+(lo,hi)).fetchall()
        today=datetime.now(timezone.utc).date();cohorts=[]
        # Resolve aliases before grouping. Count a retained device once across versions.
        # The requested interval limits new cohorts; their observation days may be later.
        by_day = execute("""
            WITH combined AS (
                SELECT first_day,install,NULL AS day FROM installs
                WHERE app=? AND traffic=? AND first_day BETWEEN ? AND ?
                UNION ALL
                SELECT NULL,install,day FROM activity
                WHERE app=? AND traffic=? AND day>? AND day<=?
            ), by_install AS (
                SELECT install,day,MAX(first_day) OVER(PARTITION BY install) AS cohort FROM combined
            ), flags AS (
                SELECT cohort,install,
                    MAX(CASE WHEN day=date(cohort,'+1 day') THEN 1 ELSE 0 END) d1,
                    MAX(CASE WHEN day=date(cohort,'+7 days') THEN 1 ELSE 0 END) d7,
                    MAX(CASE WHEN day=date(cohort,'+30 days') THEN 1 ELSE 0 END) d30
                FROM by_install WHERE cohort IS NOT NULL GROUP BY cohort,install
            )
            SELECT cohort,count(*),sum(d1),sum(d7),sum(d30)
            FROM flags GROUP BY cohort ORDER BY cohort DESC
        """, args+(lo,hi)+args+(lo,min(today,end+timedelta(days=30)).isoformat()))
        for cohort,size,*counts in by_day:
            result=[cohort,size]
            for offset,count in zip((1,7,30),counts):
                target=date.fromisoformat(cohort)+timedelta(days=offset)
                result.append(None if target>=today else (count,size))
            cohorts.append(result)
        # Bounded rolling raw-event window. Sequence preserves order across upload batches.
        cutoff=max(lo,(today-timedelta(days=event_days(app,'screen_view')-1)).isoformat())
        window=args+(int(datetime.fromisoformat(cutoff).replace(tzinfo=timezone.utc).timestamp()*1000),int(datetime.combine(end+timedelta(days=1),datetime.min.time(),tzinfo=timezone.utc).timestamp()*1000))
        paths=execute('''WITH ordered AS (
          SELECT name||':'||value AS node,
            lag(name||':'||value) OVER(PARTITION BY app,traffic,install,session ORDER BY sequence,occurred,id) AS previous
          FROM events WHERE app=? AND traffic=? AND occurred>=? AND occurred<? AND name IN ('screen_view','action','connection_result','tidy_complete','file_send_result','update_check','feedback_submit','question'))
          SELECT previous,node,count(*) FROM ordered WHERE previous IS NOT NULL AND previous!=node
          GROUP BY previous,node ORDER BY count(*) DESC,previous,node LIMIT 30''',window).fetchall() if details and cutoff<=hi else []
        observed=bool(db.execute('SELECT 1 FROM main.installs WHERE app=? AND traffic=? LIMIT 1',args).fetchone())
        features=execute("SELECT name,value,count(*) FROM events WHERE app=? AND traffic=? AND occurred>=? AND occurred<? AND name NOT IN ('heartbeat','session_duration') GROUP BY name,value ORDER BY count(*) DESC LIMIT 50",window).fetchall() if details and cutoff<=hi else []
        questions=[]
        question_totals=[]
        if app=='gentv_agent' and cutoff<=hi:
            questions=execute("SELECT occurred,value,version FROM events WHERE app=? AND traffic=? AND occurred>=? AND occurred<? AND name='question' ORDER BY occurred DESC,sequence DESC LIMIT 200",window).fetchall()
            question_totals=execute("SELECT value,count(*) FROM events WHERE app=? AND traffic=? AND occurred>=? AND occurred<? AND name='question' GROUP BY value ORDER BY count(*) DESC,value",window).fetchall()
        return dict(questions=questions,question_totals=question_totals,observed=observed,features=features,daily=daily,totals=total,versions=versions,cohorts=cohorts,paths=paths,path_start=cutoff)
