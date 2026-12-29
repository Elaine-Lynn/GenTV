import hashlib,hmac,io,json,os,sqlite3,tempfile,time,unittest,uuid
from pathlib import Path
from unittest.mock import patch
from datetime import date,datetime,timezone
import analytics,analytics_report,mobile,rate_limit

# The layout deployed up to December 2026.
WIDE_SCHEMA='''
CREATE TABLE device_secret(id INTEGER PRIMARY KEY CHECK(id=1), value BLOB NOT NULL);
CREATE TABLE device_aliases(app TEXT,traffic TEXT,install TEXT,device TEXT,PRIMARY KEY(app,traffic,install));
CREATE TABLE installs(app TEXT, traffic TEXT, install TEXT, first_day TEXT, last_day TEXT,PRIMARY KEY(app,traffic,install));
CREATE TABLE activity(day TEXT,app TEXT,traffic TEXT,install TEXT,version TEXT,seconds INTEGER DEFAULT 0,
 sessions INTEGER DEFAULT 0,events INTEGER DEFAULT 0, PRIMARY KEY(day,app,traffic,install,version));
CREATE TABLE sessions(app TEXT,traffic TEXT,install TEXT,session TEXT,started INTEGER,last_seen INTEGER,version TEXT,
 PRIMARY KEY(app,traffic,install,session));
CREATE TABLE events(app TEXT,id TEXT,traffic TEXT,install TEXT,session TEXT,occurred INTEGER,received INTEGER,
 sequence INTEGER,version TEXT,name TEXT,value TEXT,seconds INTEGER, PRIMARY KEY(app,traffic,id));
CREATE UNIQUE INDEX event_sequence ON events(app,traffic,install,session,sequence);
CREATE INDEX events_received ON events(received);
CREATE INDEX events_path ON events(app,traffic,install,session,occurred,sequence);
'''

class AnalyticsTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.state=Path(self.tmp.name);self.now=int(datetime(2026,11,3,12,tzinfo=timezone.utc).timestamp()*1000)
        self.clock=patch.object(analytics.time,'time',return_value=self.now/1000);self.clock.start();rate_limit._WINDOWS.clear()
        self.install=str(uuid.uuid4());self.session=str(uuid.uuid4())
        self.keys={app:('fixture-key-for-'+app).encode()*2 for app in analytics.APPS}
        env={}
        for app,key in self.keys.items():
            path=self.state/app
            path.write_bytes(key)
            path.chmod(0o600)
            env['GENTV_ANALYTICS_'+app.upper()+'_KEY_FILE']=str(path)
        self.env=patch.dict(os.environ,env)
        self.env.start()
        self.addCleanup(self.env.stop)
    def tearDown(self):self.clock.stop();self.tmp.cleanup()
    def event(self,seq=0,name='app_open',value='',seconds=0,at=None):return dict(event_id=str(uuid.uuid4()),occurred_at=at or self.now,sequence=seq,name=name,value=value,foreground_seconds=seconds)
    def batch(self,rows=None,traffic='production'):
        return dict(schema_version=2,app='gentv_tv',app_version='3.7.3',android_sdk=34,install_id=self.install,session_id=self.session,traffic=traffic,events=rows or [self.event()])
    def post(self,batch,source='matching'):
        raw=json.dumps(batch).encode();result={}
        headers={'REQUEST_METHOD':'POST','CONTENT_LENGTH':str(len(raw)),'wsgi.input':io.BytesIO(raw)}
        if source and batch['traffic']=='production':
            key=self.keys[batch['app'] if source=='matching' else source]
            headers['HTTP_X_GENTV_ANALYTICS_SIGNATURE']=hmac.new(key,raw,hashlib.sha256).hexdigest()
        with patch.object(analytics,'_ensure_flusher'):
            mobile.handle_analytics(headers,lambda s,h:result.update(status=s),self.state)
        if result['status'].startswith('204'):
            analytics.flush_spool(self.state)
        return result['status']
    def data(self,traffic='production'):
        return analytics_report.collect(self.state,date(2026,11,1),date(2026,11,3),traffic=traffic)
    def test_retries_deduplicate_and_same_install_is_one_active(self):
        b=self.batch([self.event(),self.event(1,'heartbeat',seconds=60)])
        self.assertEqual(self.post(b),'204 No Content');self.assertEqual(self.post(b),'204 No Content')
        self.session=str(uuid.uuid4());self.assertEqual(self.post(self.batch()),'204 No Content')
        d=self.data();self.assertEqual(d['totals']['active'],1);self.assertEqual(d['totals']['new'],1)
        self.assertEqual(d['totals']['seconds'],60);self.assertEqual(d['totals']['sessions'],2)
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:self.assertNotIn(self.install,str(db.execute('SELECT * FROM installs').fetchall()))
    def test_test_traffic_separate_and_two_apps_not_combined(self):
        self.post(self.batch(traffic='test'));self.assertEqual(self.data()['totals']['active'],0);self.assertEqual(self.data('test')['totals']['active'],1)
        b=self.batch();b['app']='gentv_mobile';self.post(b);self.assertEqual(self.data()['totals']['active'],0)
    def test_invalid_batch_atomic_and_durations_bounded(self):
        for mutation in [dict(name='private'),dict(value='192.168.1.1'),dict(foreground_seconds=121),dict(sequence=-1),dict(occurred_at=0)]:
            e=self.event();e.update(mutation);self.assertEqual(self.post(self.batch([self.event(),e])),'400 Bad Request')
        self.assertFalse((self.state/'analytics.sqlite3').exists())
        b=self.batch();b['device_id']='secret';self.assertEqual(self.post(b),'400 Bad Request')
    def test_midnight_duration_split_and_cohort_not_reset_by_upgrade(self):
        at=int(datetime(2026,11,2,0,0,30,tzinfo=timezone.utc).timestamp()*1000)
        self.post(self.batch([self.event(name='heartbeat',seconds=60,at=at)]))
        b=self.batch([self.event(1)]);b['app_version']='3.7.4';self.post(b)
        d=self.data();self.assertEqual(d['daily'][0]['seconds'],30);self.assertEqual(d['daily'][1]['seconds'],30)
        self.assertEqual(d['totals']['new'],1)
    def test_paths_across_batches_and_retention(self):
        yesterday=self.now-86400000
        self.post(self.batch([self.event(0,'screen_view','home',at=yesterday)]))
        self.post(self.batch([self.event(1,'screen_view','inputs',at=yesterday+1000)]))
        self.session=str(uuid.uuid4());self.post(self.batch([self.event()]))
        # Mock the report clock: paths cover only the last 30 days, and the D1 target must be a completed day.
        with patch.object(analytics_report,'datetime') as clock:
            clock.now.return_value=datetime(2026,11,4,tzinfo=timezone.utc)
            clock.fromisoformat=datetime.fromisoformat;clock.combine=datetime.combine;clock.min=datetime.min
            self.assertEqual(self.data()['paths'][0],('screen_view:home','screen_view:inputs',1))
            cohort=next(c for c in self.data()['cohorts'] if c[0]=='2026-11-02')
            self.assertEqual(cohort[2],(1,1));self.assertIsNone(cohort[3])
    def test_retention_prunes_raw_paths_but_keeps_daily_counts(self):
        self.post(self.batch())
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            analytics.prune(db,self.now+31*86400000)
            self.assertEqual(db.execute('SELECT count(*) FROM events').fetchone()[0],0)
            self.assertEqual(db.execute('SELECT sum(events) FROM activity').fetchone()[0],1)

    def test_out_of_order_session_start_moves_daily_session_count(self):
        yesterday=self.now-86400000
        self.post(self.batch([self.event(1,at=self.now)]))
        self.post(self.batch([self.event(0,at=yesterday)]))
        data=self.data()
        self.assertEqual(data['daily'][1]['sessions'],1)
        self.assertEqual(data['daily'][2]['sessions'],0)
        self.assertEqual(data['totals']['sessions'],1)

    def test_fifty_events_only_lookup_session_once_per_transaction(self):
        statements=[]
        connect=sqlite3.connect

        def traced_connect(*args,**kwargs):
            db=connect(*args,**kwargs)
            db.set_trace_callback(statements.append)
            return db

        batch=self.batch([self.event(i,at=self.now+i) for i in range(50)])
        for _ in range(2):
            statements.clear()
            with patch.object(analytics.sqlite3,'connect',side_effect=traced_connect):
                self.assertEqual(self.post(batch),'204 No Content')
            session_reads=[sql for sql in statements if sql.startswith('SELECT ') and ' FROM sessions WHERE ' in sql]
            self.assertEqual(len(session_reads),1)
        with connect(self.state/'analytics.sqlite3') as db:
            self.assertEqual(db.execute('SELECT COUNT(*) FROM events').fetchone(),(50,))

    def test_descending_days_and_version_transfer_in_same_batch_skip_duplicate_rows(self):
        self.assertEqual(self.post(self.batch()),'204 No Content')
        yesterday=self.now-analytics.DAY_MS
        oldest=self.now-2*analytics.DAY_MS+3_600_000
        batch=self.batch([
            self.event(1,at=self.now-1000),self.event(2,at=yesterday),
            self.event(2,at=oldest-1000),self.event(3,at=oldest),self.event(4,at=self.now+5000),
        ])
        batch['app_version']='3.7.4'
        self.assertEqual(self.post(batch),'204 No Content')
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            self.assertEqual(db.execute('SELECT started,version,last_seen FROM sessions').fetchall(),[
                (oldest,'3.7.4',self.now+5000),
            ])
            self.assertEqual(db.execute('SELECT day,version,sessions,events FROM activity ORDER BY day,version').fetchall(),[
                ('2026-11-01','3.7.4',1,1),('2026-11-02','3.7.4',0,1),
                ('2026-11-03','3.7.3',0,1),('2026-11-03','3.7.4',0,2),
            ])

    def test_prune_only_scans_aliases_when_an_install_expires(self):
        self.assertEqual(self.post(self.mac_batch('00:1a:2b:3c:4d:5e')),'204 No Content')
        statements=[]
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            db.set_trace_callback(statements.append)
            analytics.prune(db,self.now)
            self.assertFalse(any('DELETE FROM device_aliases' in sql for sql in statements))

            analytics.prune(db,self.now+401*analytics.DAY_MS)
            self.assertTrue(any('DELETE FROM device_aliases' in sql for sql in statements))
            self.assertEqual(db.execute('SELECT COUNT(*) FROM device_aliases').fetchone(),(0,))

    def test_signature_rejection_stays_unauthorized_and_key_read_permission_is_retryable(self):
        self.assertEqual(self.post(self.batch(),source='gentv_mobile'),'401 Unauthorized')
        with patch.object(analytics.os,'open',side_effect=PermissionError('unreadable credential file')):
            self.assertEqual(self.post(self.batch()),'503 Service Unavailable')

    def test_storage_permission_and_sqlite_readonly_errors_are_retryable(self):
        with patch.object(Path,'mkdir',side_effect=PermissionError('unwritable state directory')):
            self.assertEqual(self.post(self.batch(),source=None),'503 Service Unavailable')
        with patch.object(analytics.sqlite3,'connect',side_effect=sqlite3.OperationalError('readonly database')):
            self.assertEqual(self.post(self.batch()),'503 Service Unavailable')

    def test_one_install_across_versions_and_new_session_on_another_day(self):
        self.post(self.batch())
        b=self.batch([self.event(1)]);b['app_version']='3.7.4';self.post(b)
        self.assertEqual(self.data()['totals']['active'],1)
        self.assertEqual(len(self.data()['versions']),2)

    def test_mature_d1_d7_d30_cohorts_use_exact_day_and_correct_denominator(self):
        start=int(datetime(2026,10,1,12,tzinfo=timezone.utc).timestamp()*1000)
        installs=[str(uuid.uuid4()) for _ in range(3)]
        visits=[(0,i) for i in range(3)]+[(1,0),(1,1),(7,0),(30,0)]
        for offset,index in visits:
            self.now=start+offset*86400000
            analytics.time.time.return_value=self.now/1000
            self.install=installs[index];self.session=str(uuid.uuid4())
            self.assertEqual(self.post(self.batch()),'204 No Content')
        result=analytics_report.collect(self.state,date(2026,10,1),date(2026,11,3))
        self.assertEqual(result['cohorts'][0],['2026-10-01',3,(2,3),(1,3),(1,3)])
        self.assertEqual(result['totals']['active'],3)
        self.assertEqual(result['totals']['wau'],1)
        self.assertEqual(result['totals']['mau'],1)

    def mac_batch(self, mac, traffic='production', app='gentv_tv'):
        b=self.batch(traffic=traffic)
        b.update(schema_version=3,mac_address=mac,app=app)
        return b

    def test_mac_reinstalls_merge_but_preserve_events_sessions_and_duration(self):
        for mac in ('00:1A:2B:3C:4D:5E','00-1a-2b-3c-4d-5e'):
            self.install=str(uuid.uuid4());self.session=str(uuid.uuid4())
            b=self.mac_batch(mac)
            b['events']=[self.event(),self.event(1,'heartbeat',seconds=60)]
            self.assertEqual(self.post(b),'204 No Content')
            self.assertEqual(self.post(b),'204 No Content')
        totals=self.data()['totals']
        self.assertEqual(totals['new'],1);self.assertEqual(totals['active'],1)
        self.assertEqual(totals['sessions'],2);self.assertEqual(totals['seconds'],120)
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            dump=' '.join(db.iterdump()).lower()
            self.assertNotIn('00:1a:2b:3c:4d:5e',dump)
            self.assertNotIn('001a2b3c4d5e',dump)
            self.assertNotIn(self.install,dump)

    def test_unavailable_or_random_macs_fall_back_to_installation(self):
        for mac in ('','02:00:00:00:00:00','00:00:00:00:00:00','ff:ff:ff:ff:ff:ff','DA:11:22:33:44:55','invalid'):
            self.install=str(uuid.uuid4());self.session=str(uuid.uuid4())
            b=self.mac_batch(mac)
            self.assertEqual(self.post(b),'204 No Content')
            self.assertEqual(self.post(b),'204 No Content')
        self.assertEqual(self.data()['totals']['active'],6)
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            self.assertEqual(db.execute('SELECT count(*) FROM device_aliases').fetchone()[0],0)

    def test_later_mac_resolves_old_history_and_empty_mac_retains_identity(self):
        self.post(self.batch([self.event(at=self.now-86400000)]))
        self.session=str(uuid.uuid4());self.post(self.mac_batch('00:1a:2b:3c:4d:5e'))
        self.install=str(uuid.uuid4());self.session=str(uuid.uuid4())
        self.post(self.mac_batch('00:1a:2b:3c:4d:5e'))
        self.session=str(uuid.uuid4());self.post(self.mac_batch(''))
        d=self.data()
        self.assertEqual(d['totals']['new'],1);self.assertEqual(d['totals']['active'],1)
        self.assertEqual(d['cohorts'][0][0],'2026-11-02')
        self.assertEqual(d['totals']['sessions'],4)

    def test_mac_does_not_merge_apps_traffic_or_different_addresses(self):
        for app,traffic,mac in [('gentv_tv','production','00:1a:2b:3c:4d:5e'),
                                 ('gentv_tv','test','00:1a:2b:3c:4d:5e'),
                                 ('gentv_mobile','production','00:1a:2b:3c:4d:5e'),
                                 ('gentv_tv','production','00:1a:2b:3c:4d:60')]:
            self.install=str(uuid.uuid4());self.session=str(uuid.uuid4())
            self.assertEqual(self.post(self.mac_batch(mac,traffic,app)),'204 No Content')
        self.assertEqual(self.data()['totals']['active'],2)
        self.assertEqual(self.data('test')['totals']['active'],1)

    def test_invalid_schema3_is_atomic_and_old_database_remains_readable(self):
        b=self.mac_batch(None)
        self.assertEqual(self.post(b),'400 Bad Request')
        self.assertFalse((self.state/'analytics.sqlite3').exists())
        self.post(self.batch())
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            db.execute('DROP TABLE device_aliases');db.execute('DROP TABLE device_secret')
        self.assertEqual(self.data()['totals']['active'],1)
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            analytics.prune(db,self.now)

    def test_desktop_uses_separate_app_and_fixed_anonymous_question_records(self):
        batch=self.batch([self.event(),self.event(1,'screen_view','chat'),self.event(2,'question','network:answered')],traffic='test')
        batch.update(app='gentv_agent',schema_version=4,app_version='0.1.0')
        del batch['android_sdk']
        self.assertEqual(self.post(batch),'204 No Content')
        self.assertEqual(self.post(batch),'204 No Content')
        bad=dict(batch,events=[self.event(3,'question','raw user text')])
        self.assertEqual(self.post(bad),'400 Bad Request')
        self.assertEqual(self.post(self.batch([self.event(4,'question','network:answered')])),'400 Bad Request')
        args=(self.state,date(2026,11,1),date(2026,11,3))
        with patch.object(analytics_report,'datetime',wraps=datetime) as clock:
            clock.now.return_value=datetime(2026,11,3,12,tzinfo=timezone.utc)
            result=analytics_report.collect(*args,app='gentv_agent',traffic='test')
        self.assertEqual(result['totals']['new'],1)
        self.assertEqual(result['totals']['active'],1)
        self.assertIn(('screen_view:chat','question:network:answered',1),result['paths'])
        self.assertEqual(result['questions'],[(self.now,'network:answered','0.1.0')])
        self.assertFalse(analytics_report.collect(*args,app='gentv_tv',traffic='test')['observed'])
        self.assertFalse(analytics_report.collect(*args,app='gentv_agent',traffic='production')['observed'])

    def test_provenance_and_dedup_are_independent_for_each_app_and_traffic(self):
        launcher=self.batch()
        event=launcher['events'][0]
        agent=dict(launcher,app='gentv_agent',schema_version=4)
        del agent['android_sdk']
        self.assertEqual(self.post(agent,source=None),'204 No Content')
        self.assertEqual(self.post(agent,source='gentv_tv'),'401 Unauthorized')
        self.assertEqual(self.post(dict(agent,traffic='test')),'204 No Content')
        self.assertEqual(self.post(agent),'204 No Content')
        self.assertEqual(self.post(agent),'204 No Content')
        self.assertEqual(self.post(launcher),'204 No Content')
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            rows=db.execute('SELECT app,traffic,id FROM event_details ORDER BY app,traffic').fetchall()
            self.assertEqual(rows,[('gentv_agent',traffic,event['event_id']) for traffic in ('production','test','unverified')]+[('gentv_tv','production',event['event_id'])])

    def test_migrates_legacy_production_and_preserves_test_and_new_verified_rows(self):
        path=self.state/'analytics.sqlite3'
        with sqlite3.connect(path) as db:
            db.executescript(WIDE_SCHEMA.replace('PRIMARY KEY(app,traffic,id)','PRIMARY KEY(app,id)'))
            install='old-install'
            for index,traffic in enumerate(('production','test')):
                db.execute('INSERT INTO installs VALUES(?,?,?,?,?)',('gentv_tv',traffic,install,'2026-11-03','2026-11-03'))
                db.execute('INSERT INTO activity VALUES(?,?,?,?,?,?,?,?)',('2026-11-03','gentv_tv',traffic,install,'3.7.3',10,1,1))
                db.execute('INSERT INTO events VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',('gentv_tv',str(index),traffic,install,'old-session',self.now,self.now,0,'3.7.3','app_open','',0))
        self.assertEqual(self.data('production')['totals']['active'],0)
        self.assertEqual(self.data('unverified')['totals']['active'],1)
        self.assertEqual(self.post(self.batch()),'204 No Content')
        for traffic in ('production','test','unverified'):
            self.assertEqual(self.data(traffic)['totals']['active'],1)
        with sqlite3.connect(path) as db:
            self.assertTrue(analytics.has_verified_traffic(db))
            self.assertEqual(db.execute('SELECT traffic FROM event_details WHERE id=?',('0',)).fetchone(),('unverified',))
            self.assertEqual(db.execute("SELECT android_sdk FROM activity WHERE traffic='unverified'").fetchone(),(None,))
            self.assertEqual(db.execute("SELECT android_sdk FROM activity WHERE traffic='production'").fetchone(),(34,))

    def sdk_rows(self):
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            return db.execute('SELECT day,app,version,android_sdk FROM activity ORDER BY day,app').fetchall()

    def test_tv_android_4_2_batch_is_stored_with_its_sdk(self):
        b=self.batch();b['android_sdk']=16
        self.assertEqual(self.post(b),'400 Bad Request')
        self.assertFalse((self.state/'analytics.sqlite3').exists())
        b=self.batch();b.update(schema_version=3,mac_address='',android_sdk=17)
        self.assertEqual(self.post(b),'204 No Content')
        self.assertEqual(self.data()['totals']['active'],1)
        self.assertEqual(self.sdk_rows(),[('2026-11-03','gentv_tv','3.7.3',17)])

    def test_mobile_sdk_floor_stays_at_android_8(self):
        for sdk,status in ((17,'400 Bad Request'),(25,'400 Bad Request'),(26,'204 No Content')):
            b=self.batch();b.update(app='gentv_mobile',android_sdk=sdk)
            self.assertEqual(self.post(b),status)
        self.assertEqual(self.sdk_rows(),[('2026-11-03','gentv_mobile','3.7.3',26)])

    def test_sdk_follows_system_upgrade_and_midnight_split(self):
        at=int(datetime(2026,11,2,0,0,30,tzinfo=timezone.utc).timestamp()*1000)
        b=self.batch([self.event(name='heartbeat',seconds=60,at=at)]);b['android_sdk']=19
        self.post(b)
        self.assertEqual(self.sdk_rows(),[('2026-11-01','gentv_tv','3.7.3',19),('2026-11-02','gentv_tv','3.7.3',19)])
        b=self.batch([self.event(1,at=at+1000)]);b['android_sdk']=22
        self.post(b)
        self.assertEqual(self.sdk_rows()[1],('2026-11-02','gentv_tv','3.7.3',22))
        agent=self.batch([self.event(2)],traffic='test');agent.update(app='gentv_agent',schema_version=4,app_version='0.1.0')
        del agent['android_sdk']
        self.assertEqual(self.post(agent),'204 No Content')
        self.assertIn(('2026-11-03','gentv_agent','0.1.0',None),self.sdk_rows())

    def widen(self):
        """Turn the current database back into the one an earlier release would have left."""
        path=self.state/'analytics.sqlite3';old=self.state/'wide'
        with sqlite3.connect(old) as db:
            db.executescript(WIDE_SCHEMA);db.execute('ATTACH ? AS new',(str(path),))
            for table in ('device_secret','device_aliases','installs','activity','sessions','events'):
                columns=','.join(row[1] for row in db.execute(f'PRAGMA main.table_info({table})'))
                db.execute(f'INSERT INTO main.{table}({columns}) SELECT {columns} FROM new.{"event_details" if table=="events" else table}')
        os.replace(old,path)
        return path

    def report(self):
        with patch.object(analytics_report,'datetime',wraps=datetime) as clock:
            clock.now.return_value=datetime(2026,11,3,12,tzinfo=timezone.utc)
            return self.data()

    def test_compaction_keeps_reports_identity_and_retry_deduplication(self):
        first=self.mac_batch('00:1a:2b:3c:4d:5e')
        first['events']=[self.event(),self.event(1,'screen_view','home'),self.event(2,'heartbeat',seconds=60),self.event(3,'screen_view','inputs')]
        self.post(first)
        self.install=str(uuid.uuid4());self.session=str(uuid.uuid4());self.post(self.batch(traffic='test'))
        before=self.report();path=self.widen()
        self.assertEqual(self.report(),before)
        self.assertTrue(analytics.compact(path));self.assertFalse(analytics.compact(path))
        self.assertEqual(self.report(),before)
        self.assertEqual(path.stat().st_mode & 0o077,0)
        self.assertEqual(self.post(first),'204 No Content')
        self.assertEqual(self.report(),before)
        with sqlite3.connect(path) as db:
            self.assertEqual(db.execute('SELECT id FROM event_details WHERE sequence=2').fetchone(),(first['events'][2]['event_id'],))
        self.assertEqual(sorted(p.name for p in self.state.glob('analytics.sqlite3*')),['analytics.sqlite3','analytics.sqlite3.before-compact'])

    def test_compaction_skips_old_durations_and_restores_missing_sessions(self):
        batch=self.batch([self.event(),self.event(1,'heartbeat',seconds=60)]);batch['app']='gentv_mobile'
        self.post(batch);path=self.widen()
        with sqlite3.connect(path) as db:
            db.execute('UPDATE events SET received=received-?',(4*86400000,));db.execute('DELETE FROM sessions')
        self.assertTrue(analytics.compact(path))
        with sqlite3.connect(path) as db:
            self.assertEqual(db.execute('SELECT name,session FROM event_details').fetchall(),[('app_open',self.session)])
            self.assertEqual(db.execute('SELECT seconds,events FROM activity').fetchall(),[(60,2)])

    def test_failed_compaction_leaves_the_database_untouched(self):
        self.post(self.batch());path=self.widen();before=path.read_bytes()
        with patch.object(analytics,'pack_id',side_effect=RuntimeError):
            with self.assertRaises(sqlite3.Error):analytics.compact(path)
        self.assertEqual(path.read_bytes(),before)
        self.assertEqual([p.name for p in self.state.glob('analytics.sqlite3*')],['analytics.sqlite3'])

    def test_upload_converts_small_databases_and_defers_large_ones(self):
        self.post(self.batch());path=self.widen()
        self.session=str(uuid.uuid4());batch=self.batch()
        with patch.object(analytics,'INLINE_COMPACT_BYTES',0):
            self.assertEqual(self.post(batch),'503 Service Unavailable')
            with sqlite3.connect(path) as db:
                analytics.prune(db,self.now);self.assertTrue(analytics.needs_compaction(db))
        self.assertEqual(self.post(batch),'204 No Content')
        self.assertEqual(self.data()['totals']['sessions'],2)

    def test_tv_events_expire_after_three_days_without_changing_totals(self):
        batch=self.batch([self.event(),self.event(1,'screen_view','home'),self.event(2,'session_duration',seconds=45)])
        self.post(batch)
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            analytics.prune(db,self.now+3*86400000)
            self.assertEqual(db.execute('SELECT count(*) FROM events').fetchone(),(3,))
            analytics.prune(db,self.now+3*86400000+1)
            self.assertEqual(db.execute('SELECT count(*) FROM events').fetchone(),(0,))
            self.assertIn('events_expires',str(db.execute('EXPLAIN QUERY PLAN DELETE FROM events WHERE expires < ?',(0,)).fetchall()))
        # Their IDs are gone by now, so a resend has to be refused by age instead.
        analytics.time.time.return_value=self.now/1000+3*86400+1
        self.assertEqual(self.post(batch),'400 Bad Request')
        totals=self.data()['totals']
        self.assertEqual((totals['active'],totals['sessions'],totals['seconds']),(1,1,45))

    def test_phone_paths_stay_thirty_days_but_raw_durations_three(self):
        batch=self.batch([self.event(),self.event(1,'screen_view','connect'),self.event(2,'heartbeat',seconds=60)])
        batch['app']='gentv_mobile';self.post(batch)
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            analytics.prune(db,self.now+3*86400000+1)
            self.assertEqual(db.execute('SELECT name FROM events ORDER BY sequence').fetchall(),[('app_open',),('screen_view',)])
            analytics.prune(db,self.now+30*86400000+1)
            self.assertEqual(db.execute('SELECT count(*) FROM events').fetchone(),(0,))

    def test_report_window_matches_what_each_app_keeps(self):
        self.post(self.batch([self.event()]))
        with patch.object(analytics_report,'datetime',wraps=datetime) as clock:
            clock.now.return_value=datetime(2026,11,3,12,tzinfo=timezone.utc)
            window=lambda app:analytics_report.collect(self.state,date(2026,9,1),date(2026,11,3),app)
            self.assertEqual(window('gentv_tv')['path_start'],'2026-11-01')
            self.assertEqual(window('gentv_mobile')['path_start'],'2026-10-05')

    def test_sessions_stay_until_their_late_events_expire(self):
        batch=self.batch([self.event(at=self.now-2*86400000)]);batch['app']='gentv_mobile';self.post(batch)
        with sqlite3.connect(self.state/'analytics.sqlite3') as db:
            analytics.prune(db,self.now+29*86400000)
            self.assertEqual(db.execute('SELECT count(*) FROM events').fetchone(),(1,))
            analytics.prune(db,self.now+31*86400000)
            self.assertEqual(db.execute('SELECT count(*) FROM sessions').fetchone(),(0,))

    def test_tables_match_the_production_backup_policy(self):
        # The server's backup refuses a database whose tables it does not know.
        self.post(self.batch());path=self.state/'analytics.sqlite3'
        tables=lambda:{name for name, in sqlite3.connect(path).execute("SELECT name FROM sqlite_master WHERE type='table'")}
        expected={'activity','device_aliases','device_secret','events','installs','sessions'}
        self.assertEqual(tables(),expected)
        analytics.compact(self.widen());self.assertEqual(tables(),expected)

    def test_report_reads_paths_without_device_aliases(self):
        self.post(self.batch([self.event(0,'screen_view','home'),self.event(1,'screen_view','inputs')]))
        before=self.report();self.assertEqual(before['paths'],[('screen_view:home','screen_view:inputs',1)])
        for path in (self.state/'analytics.sqlite3',self.widen()):
            with sqlite3.connect(path) as db:db.execute('DROP TABLE device_aliases')
            self.assertEqual(self.report(),before)
            with sqlite3.connect(path) as db:db.execute('CREATE TABLE device_aliases(app TEXT,traffic TEXT,install TEXT,device TEXT,PRIMARY KEY(app,traffic,install))')
