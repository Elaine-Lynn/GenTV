import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import shlex
import tempfile
import unittest
from unittest import mock
import zipfile

import publish_tv_release as release
from tv_update_backup import CERT

KEY = b'0123456789abcdef01234567'
BADGING = "package: name='com.gentv.tv' versionCode='59' versionName='3.7.37' platform\nsdkVersion:'17'\n"
MANIFEST = '''        E: meta-data (line=1)
          A: android:name(0x01010003)="UMENG_CHANNEL" (Raw: "UMENG_CHANNEL")
          A: android:value(0x01010024)="homepage" (Raw: "homepage")
'''


class PublishTvReleaseTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.apk = release._built_apk(self.root)
        self.bundle = self.root / release.LICENSE_BUNDLE
        for file, data in ((self.apk, b'tested apk'), (self.bundle, b'tested bundle')):
            file.parent.mkdir(parents=True)
            file.write_bytes(data)
        self.stage = self.root / 'work/tv-release-channels/3.7.37-abc'
        self.built = []

    def build(self, root, channel, api_base):
        self.built.append(channel)
        self.apk.write_bytes(channel.encode())
        self.bundle.write_bytes(b'bundle of ' + channel.encode())
        return self.apk

    def channels(self, reuse=True, build=None):
        with mock.patch.object(release, '_build_channel_apk', build or self.build):
            return release._channel_apks(self.root, self.stage, '3.7.37', 'https://primary.example/tv/', reuse)

    def test_channel_builds_leave_the_tested_release_in_place(self):
        apks = self.channels()
        self.assertEqual(self.built, ['homepage', 'EmotnStore'])
        self.assertEqual(apks['homepage'].read_bytes(), b'homepage')
        self.assertEqual(apks['emotnstore'].read_bytes(), b'EmotnStore')
        self.assertEqual(self.apk.read_bytes(), b'tested apk')
        self.assertEqual(self.bundle.read_bytes(), b'tested bundle')

    def test_retry_uses_the_same_bytes_and_a_dirty_tree_builds_again(self):
        self.channels()
        self.channels()
        self.assertEqual(len(self.built), 2)
        self.channels(reuse=False)
        self.assertEqual(len(self.built), 4)

    def test_failed_channel_build_restores_the_tested_release(self):
        def fail(root, channel, api_base):
            self.build(root, channel, api_base)
            if channel == 'EmotnStore':
                raise RuntimeError('build failed')
            return self.apk
        with self.assertRaises(RuntimeError):
            self.channels(build=fail)
        self.assertEqual(self.apk.read_bytes(), b'tested apk')
        self.assertEqual(self.bundle.read_bytes(), b'tested bundle')
        self.channels()
        self.assertEqual(self.built, ['homepage', 'EmotnStore', 'EmotnStore'])

    def verify(self, dex, channel='homepage'):
        with zipfile.ZipFile(self.apk, 'w') as z:
            z.writestr('classes.dex', dex)
        outputs = [f'Signer #1 certificate SHA-256 digest: {CERT}\n', BADGING, MANIFEST]
        with mock.patch.object(release, '_find_build_tool', return_value=Path('tool')), \
                mock.patch.object(release.subprocess, 'check_output', side_effect=outputs), \
                contextlib.redirect_stdout(io.StringIO()):
            return release._verify_apk(self.apk, self.root, CERT, hashlib.sha256(KEY).hexdigest(), channel)

    def test_verification_refuses_firmware_guava_missing_key_and_wrong_channel(self):
        info = self.verify(b'"' + KEY + b'"')
        self.assertEqual((info['versionCode'], info['versionName'], info['minSdk']), (59, '3.7.37', 17))
        for dex, channel, reason in ((b'"' + KEY + b'" Lcom/google/common/base/Joiner;', 'homepage', 'com.google.common'),
                                     (b'none', 'homepage', 'AppKey'),
                                     (b'"' + KEY + b'"', 'EmotnStore', 'mismatch')):
            with self.assertRaisesRegex(AssertionError, reason):
                self.verify(dex, channel)

    def test_channel_downloads_need_a_configured_api_address(self):
        error = io.StringIO()
        with mock.patch.dict(os.environ, {'GENTV_API_BASE_URL': ''}), \
                mock.patch('sys.argv', ['publish_tv_release.py', '--prepare-only']), \
                contextlib.redirect_stderr(error), self.assertRaises(SystemExit):
            release.main()
        self.assertIn('--api-base-url', error.getvalue())
        self.assertNotIn('api.gentv', Path(release.__file__).read_text(encoding='utf-8'))

    def test_release_notes_file_normalizes_bilingual_and_single_language_text(self):
        path = self.root / 'notes.json'
        for raw, expected in (
            ({'zh': '　更新\r\n一\r二 ', 'en': '\tFirst\u2028Second\n'},
             {'zh': '更新\n一\n二', 'en': 'First\nSecond'}),
            ({'zh': '  ', 'en': 'Fixed'}, {'en': 'Fixed'}),
            ({'zh': '修复'}, {'zh': '修复'}),
        ):
            with self.subTest(raw=raw):
                path.write_text(json.dumps(raw, ensure_ascii=False), encoding='utf-8')
                self.assertEqual(release.load_release_notes(path), expected)
        self.assertIsNone(release.load_release_notes(None))

    def test_release_notes_file_rejects_invalid_json_keys_types_and_blank_text(self):
        path = self.root / 'notes.json'
        for invalid in ('{', 'null', '[]', '{"fr":"Corrigé"}', '{"en":false}', '{"zh":null}',
                        '{"en":["Fixed"]}', '{}', '{"zh":"　", "en":" \\n "}'):
            with self.subTest(invalid=invalid):
                path.write_text(invalid, encoding='utf-8')
                with self.assertRaises(ValueError):
                    release.load_release_notes(path)

    def test_release_notes_file_rejects_duplicate_keys_and_unpaired_surrogates(self):
        path = self.root / 'notes.json'
        for raw, error in ((r'{"zh":42,"zh":"修复"}', 'Duplicate JSON key'),
                           (r'{"en":"\ud800"}', 'unpaired surrogates'),
                           (r'{"en":"\udc00"}', 'unpaired surrogates')):
            with self.subTest(raw=raw):
                path.write_text(raw, encoding='utf-8')
                with self.assertRaisesRegex(ValueError, error):
                    release.load_release_notes(path)
        path.write_text(r'{"zh":"修复 🔧","en":"Fixed \ud83d\udcfa"}', encoding='utf-8')
        self.assertEqual(release.load_release_notes(path), {'zh': '修复 🔧', 'en': 'Fixed 📺'})

    def test_cli_copies_notes_into_prepared_config_and_rejects_oversize_primary(self):
        path = self.root / 'notes.json'
        path.write_text('{"zh":"更新", "en":"Fixed\\r\\nDetails"}', encoding='utf-8')
        argv = ['publish_tv_release.py', '--prepare-only', '--skip-channel-builds',
                '--api-base-url', 'https://primary.example/tv/']
        info = dict(versionName='3.7.37', versionCode=59, minSdk=17, signingCertificateSha256=CERT,
                    sha256=hashlib.sha256(self.apk.read_bytes()).hexdigest(), sizeBytes=self.apk.stat().st_size)
        config = self.root / 'work' / 'tv-release-github' / '3.7.37' / 'config.json'
        error = io.StringIO()
        with mock.patch.object(release, '__file__', str(self.root / 'tools' / 'publish_tv_release.py')), \
                mock.patch.dict(os.environ, {'ANDROID_HOME': str(self.root)}), \
                mock.patch.object(release.subprocess, 'check_output', return_value=f'GENTV_RELEASE_CERT={CERT}\nGENTV_UMENG_KEY_SHA256={CERT}'), \
                mock.patch.object(release, '_verify_apk', return_value=info), \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(error):
            with mock.patch('sys.argv', argv), self.assertRaises(SystemExit) as done:
                release.main()
            self.assertEqual(done.exception.code, 0)
            self.assertNotIn('releaseNotes', json.loads(config.read_bytes()))

            with mock.patch('sys.argv', [*argv, '--release-notes-file', str(path)]):
                with self.assertRaises(SystemExit) as done:
                    release.main()
                self.assertEqual(done.exception.code, 0)
                published = config.read_bytes()
                self.assertEqual(json.loads(published)['releaseNotes'], {'zh': '更新', 'en': 'Fixed\nDetails'})
                # Unicode escaping in the server response takes six bytes per character here.
                path.write_text(json.dumps({'zh': '汉' * 11000}, ensure_ascii=False), encoding='utf-8')
                with self.assertRaises(SystemExit) as failed:
                    release.main()
                self.assertEqual(failed.exception.code, 2)
                self.assertIn('Primary update.json', error.getvalue())
                self.assertIn('65536-byte limit', error.getvalue())
                self.assertEqual(config.read_bytes(), published)

    def test_server_only_preserves_matching_notes_in_primary_and_staged_backup(self):
        argv = ['publish_tv_release.py', '--server-only', '--skip-channel-builds',
                '--host', 'example.test', '--api-base-url', 'https://primary.example/tv/']
        info = dict(versionName='3.7.37', versionCode=59, minSdk=17, signingCertificateSha256=CERT,
                    sha256=hashlib.sha256(self.apk.read_bytes()).hexdigest(), sizeBytes=self.apk.stat().st_size)
        matching = {'versionCode': info['versionCode'], 'sha256': info['sha256']}
        archive = self.root / 'docs' / 'releases' / 'v3.7.37'
        archive.mkdir(parents=True)
        backup = self.root / 'work' / 'tv-release-github' / '3.7.37' / 'config.json'
        live_notes = {'zh': '原主站\n内容', 'en': 'Live notes 📺'}
        archived_notes = {'zh': '发布记录', 'en': 'Archived notes'}
        explicit = self.root / 'explicit.json'
        explicit.write_text('{"en":"Explicit notes"}', encoding='utf-8')

        for live, archived, extra, expected in (
            (dict(matching, releaseNotes=live_notes), matching, [], live_notes),
            (dict(matching, versionCode=58, releaseNotes=live_notes), matching, [], archived_notes),
            (dict(matching, sha256='0' * 64, releaseNotes=live_notes), dict(matching, versionCode=58), [], None),
            (dict(matching, releaseNotes=live_notes), matching, ['--release-notes-file', str(explicit)], {'en': 'Explicit notes'}),
        ):
            with self.subTest(live=live, archived=archived, extra=extra):
                (archive / 'github-config.json').write_text(json.dumps(dict(archived, releaseNotes=archived_notes)), encoding='utf-8')

                def output(command, **kwargs):
                    if command[0] == 'git':
                        return ''
                    if command[0] == 'ssh':
                        self.assertFalse(extra, 'explicit notes should skip reading the live manifest')
                        self.assertIn('/var/lib/gentv-tv/update.json', command[-1])
                        return json.dumps(live)
                    return f'GENTV_RELEASE_CERT={CERT}\nGENTV_UMENG_KEY_SHA256={CERT}'

                with mock.patch.object(release, '__file__', str(self.root / 'tools' / 'publish_tv_release.py')), \
                        mock.patch.dict(os.environ, {'ANDROID_HOME': str(self.root)}), \
                        mock.patch('sys.argv', [*argv, *extra]), mock.patch.object(release, '_verify_apk', return_value=info), \
                        mock.patch.object(release.subprocess, 'check_output', side_effect=output), \
                        mock.patch.object(release.subprocess, 'run') as run, \
                        mock.patch.object(release, 'publish') as publish, contextlib.redirect_stdout(io.StringIO()):
                    release.main()
                publish.assert_not_called()
                self.assertEqual(run.call_args.args[0][-2:], ['example.test', 'sh -s'])
                script = run.call_args.kwargs['input']
                write = next(line for line in script.splitlines() if 'tee /var/lib/gentv-tv/update.json.next' in line)
                primary = json.loads(shlex.split(write)[2])
                self.assertEqual(primary.get('releaseNotes'), expected)
                self.assertEqual(json.loads(backup.read_bytes()).get('releaseNotes'), expected)


if __name__ == '__main__':
    unittest.main()
