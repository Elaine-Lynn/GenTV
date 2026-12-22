import contextlib
import hashlib
import io
import os
from pathlib import Path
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


if __name__ == '__main__':
    unittest.main()
