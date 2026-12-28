import concurrent.futures
import io
import json
from pathlib import Path
import sqlite3
import tempfile
import time
import unittest
import uuid
from unittest.mock import patch

import analytics


class SpoolTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.state = Path(folder.name)
        self.spool = self.state / 'analytics-spool'
        self.db = self.state / 'analytics.sqlite3'
        self.install = str(uuid.uuid4())
        self.session = str(uuid.uuid4())
        flusher = patch.object(analytics, '_ensure_flusher')
        self.start = flusher.start()
        self.addCleanup(flusher.stop)

    def send(self, first=0, n=1):
        rows = [dict(event_id=str(uuid.uuid4()), sequence=i, occurred_at=int(time.time()*1000),
                     name='app_open', value='', foreground_seconds=0) for i in range(first, first+n)]
        body = json.dumps(dict(schema_version=3, android_sdk=30, app='gentv_tv', traffic='test',
                               install_id=self.install, session_id=self.session, app_version='3.7.3',
                               mac_address='00:1a:2b:3c:4d:5e', events=rows)).encode()
        status, _ = analytics.ingest({'CONTENT_LENGTH': str(len(body)), 'wsgi.input': io.BytesIO(body)}, self.state)
        self.assertEqual(status, '204 No Content')

    def test_durable_private_queue_then_replay_beyond_sixty(self):
        self.send(0, 50)
        self.send(50, 50)
        pending = self.spool / 'pending.jsonl'
        data = pending.read_bytes()
        self.assertNotIn(self.install.encode(), data)
        self.assertNotIn(b'00:1a:2b:3c:4d:5e', data)
        self.assertEqual(pending.stat().st_mode & 0o077, 0)
        with sqlite3.connect(self.db) as db:
            self.assertEqual(db.execute('SELECT count(*) FROM events').fetchone()[0], 0)
        with patch.object(analytics, '_flush_records_to_db', side_effect=sqlite3.OperationalError):
            with self.assertRaises(sqlite3.OperationalError):
                analytics.flush_spool(self.state)
        with patch.object(analytics, 'MAX_SPOOL_BYTES', len(data)):
            with self.assertRaises(OSError):
                self.send(100)
        with patch.object(analytics, '_flusher_event') as event:
            analytics.recover_spool(self.state)
            event.set.assert_called_once()
        self.assertEqual(analytics.flush_spool(self.state), 100)
        pending.write_bytes(data)
        self.assertEqual(analytics.flush_spool(self.state), 0)
        with sqlite3.connect(self.db) as db:
            self.assertEqual(db.execute('SELECT sum(events),sum(sessions) FROM activity').fetchone(), (100,1))

    def test_torn_record_preserves_other_batches(self):
        self.send()
        with (self.spool / 'pending.jsonl').open('ab') as f:
            f.write(b'{"a":')
        self.send(1)
        self.assertEqual(analytics.flush_spool(self.state), 2)
        self.assertEqual(len(list(self.spool.glob('*.rejected'))), 1)
        self.send(2)
        self.assertEqual(analytics.flush_spool(self.state), 1)

    def test_concurrent_writers_and_rotation(self):
        with concurrent.futures.ThreadPoolExecutor(max_workers=5) as pool:
            jobs = []
            for i in range(40):
                jobs.append(pool.submit(self.send, i))
                if i % 8 == 0:
                    jobs.append(pool.submit(analytics.flush_spool, self.state))
            for job in jobs:
                job.result()
        analytics.flush_spool(self.state)
        with sqlite3.connect(self.db) as db:
            self.assertEqual(db.execute('SELECT count(*) FROM events').fetchone()[0], 40)
        self.assertFalse(list(self.spool.glob('*.jsonl')))

    def test_fsync_failure_is_retryable(self):
        with patch.object(analytics.os, 'fsync', side_effect=OSError):
            with self.assertRaises(OSError):
                self.send()
        self.assertEqual(analytics.flush_spool(self.state), 0)
