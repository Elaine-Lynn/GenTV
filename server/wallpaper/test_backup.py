import os,sqlite3,subprocess,sys,tempfile,unittest
from pathlib import Path
class BackupTest(unittest.TestCase):
    def test_only_configured_number_of_snapshots_remain(self):
        with tempfile.TemporaryDirectory() as folder:
            state=Path(folder)/'state';state.mkdir();backup=Path(folder)/'backup'
            for day in range(1,8):(backup/f'202601{day:02}T000000000000Z').mkdir(parents=True)
            (backup/'private-note').write_text('kept')
            subprocess.run([sys.executable,str(Path(__file__).with_name('backup.py'))],env=dict(os.environ,GENTV_STATE_DIR=str(state),GENTV_BACKUP_DIR=str(backup),GENTV_KEEP_SNAPSHOTS="5"),check=True,capture_output=True)
            names=sorted(p.name for p in backup.iterdir() if p.is_dir())
            self.assertEqual(len(names),5);self.assertEqual(names[:4],[f'202601{day:02}T000000000000Z' for day in range(4,8)])
            self.assertTrue((backup/'private-note').exists())
    def test_live_database_snapshot_and_restore(self):
        with tempfile.TemporaryDirectory() as folder:
            state=Path(folder)/'state';state.mkdir();backup=Path(folder)/'backup'
            with sqlite3.connect(state/'stats.sqlite3') as db:
                db.execute('PRAGMA journal_mode=WAL');db.execute('CREATE TABLE test(value TEXT)');db.execute("INSERT INTO test VALUES('preserved')");db.commit()
                subprocess.run([sys.executable,str(Path(__file__).with_name('backup.py'))],env=dict(os.environ,GENTV_STATE_DIR=str(state),GENTV_BACKUP_DIR=str(backup),GENTV_KEEP_SNAPSHOTS="5"),check=True,capture_output=True)
            snapshot=next(backup.glob('*/*.sqlite3'))
            with sqlite3.connect(snapshot) as restored:self.assertEqual(restored.execute('SELECT value FROM test').fetchone()[0],'preserved')
            self.assertEqual(snapshot.stat().st_mode & 0o077,0)
            self.assertEqual(list(snapshot.parent.glob('.restore-*')),[])

    def test_restore_full_history_and_health(self):
        import analytics, backup, gzip, health, json, time
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as folder:
            state=Path(folder)/'state';state.mkdir();root=Path(folder)/'backup'
            with sqlite3.connect(state/'analytics.sqlite3') as db:
                db.executescript(analytics.SCHEMA)
                db.execute("INSERT INTO installs VALUES('a','test','x','2026-01-01','2026-01-01')")
                db.execute("INSERT INTO activity VALUES('2026-01-01','a','test','x','v',42,1,1,26)")
                db.execute("INSERT INTO sessions VALUES(1,'a','test','x','s',1,1,'v')")
                db.execute("INSERT INTO events VALUES(1,1,randomblob(16),1,2,3,'v','app_open','',0)")
            with patch.dict(os.environ,GENTV_STATE_DIR=str(state),GENTV_BACKUP_DIR=str(root)):
                old=os.umask(0o077)
                try: backup.main()
                finally: os.umask(old)
            latest=next(root.iterdir())
            archive=latest/'analytics.sqlite3.gz'
            restored=Path(folder)/'restored'
            restored.write_bytes(gzip.decompress(archive.read_bytes()))
            with sqlite3.connect(restored) as db:
                self.assertEqual(db.execute('SELECT seconds FROM activity').fetchall(),[(42,)])
                self.assertEqual(db.execute('SELECT name FROM event_details').fetchall(),[('app_open',)])
            self.assertGreater(health.check(state,root),time.time()-60)
            marker=latest/'verified.json'
            manifest=json.loads(marker.read_text())
            marker.write_text(json.dumps(dict(manifest,verifiedAt=0)))
            with self.assertRaises(RuntimeError):health.check(state,root)
            marker.write_text(json.dumps(manifest))
            archive.write_bytes(b'short')
            with self.assertRaises(RuntimeError):health.check(state,root)

    def test_default_retention_and_failed_copy_avoid_pruning(self):
        import backup
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as folder:
            state=Path(folder)/'state';state.mkdir();root=Path(folder)/'backups'
            for day in range(1,15):
                (root/f'202601{day:02}T000000000000Z').mkdir(parents=True)
            (root/'other-service').mkdir()
            with patch.dict(os.environ,GENTV_STATE_DIR=str(state),GENTV_BACKUP_DIR=str(root)):
                old=os.umask(0o077)
                try:
                    (state/'analytics.sqlite3').write_bytes(b'broken')
                    with self.assertRaises(sqlite3.DatabaseError):
                        backup.main()
                    self.assertEqual(len(list(root.iterdir())),15)
                    self.assertTrue((root/'20260101T000000000000Z').exists())
                    (state/'analytics.sqlite3').unlink()
                    backup.main()
                finally: os.umask(old)
            self.assertEqual(len(list(root.iterdir())),15)
            self.assertFalse((root/'20260101T000000000000Z').exists())
            self.assertTrue((root/'other-service').is_dir())
