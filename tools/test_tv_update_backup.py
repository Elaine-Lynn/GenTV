import hashlib
from pathlib import Path
import tempfile
import json
import unittest
from unittest import mock
import tv_update_backup
from tv_update_backup import backup_manifest, prepare, release_by_tag, release_policy, CERT


class TvUpdateBackupTest(unittest.TestCase):
    def metadata(self, data=b'apk'):
        return dict(versionCode=40, versionName='3.7.18', packageName='com.gentv.tv',
                    sha256=hashlib.sha256(data).hexdigest(), sizeBytes=len(data), minSdk=17,
                    signingCertificateSha256=CERT, forceUpdate=False, minSupportedVersionCode=0)

    def test_backup_has_independent_download_and_same_identity(self):
        source = self.metadata()
        source['url'] = 'https://primary.example/tv/releases/gentv-tv-3.7.18.apk'
        result = backup_manifest(source)
        self.assertEqual(result['url'], 'https://github.com/Elaine-Lynn/GenTV/releases/download/v3.7.18/gentv-tv-v3.7.18-code40.apk')
        for key in ('versionCode', 'sha256', 'signingCertificateSha256', 'sizeBytes'):
            self.assertEqual(result[key], source[key])
        self.assertNotEqual(result['url'], source['url'])

    def test_backup_is_offered_to_android_7_and_later_only(self):
        # One static file reaches every TV build: older builds cannot update below Android 7.0.
        self.assertEqual(backup_manifest(self.metadata())['minSdk'], 24)
        self.assertEqual(backup_manifest(dict(self.metadata(), minSdk=26))['minSdk'], 26)
        source = self.metadata()
        backup_manifest(source)
        self.assertEqual(source['minSdk'], 17)   # the primary manifest keeps the APK's own minimum
        for invalid in (None, '17', 0):
            with self.assertRaises(ValueError): backup_manifest(dict(self.metadata(), minSdk=invalid))

    def test_prepare_refuses_mismatched_bytes_and_different_versioned_file(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            apk = root / 'app.apk'
            apk.write_bytes(b'apk')
            result, files = prepare(apk, self.metadata(), root / 'out')
            self.assertTrue(files[1].is_file())
            self.assertIn('config.json', files[2].read_text())
            files[0].write_bytes(b'changed')
            with self.assertRaises(ValueError): prepare(apk, self.metadata(), root / 'out')
            with self.assertRaises(ValueError): prepare(apk, self.metadata(b'other'), root / 'elsewhere')

    def test_rejects_nonofficial_identity(self):
        for key, value in [('packageName', 'other.app'), ('signingCertificateSha256', '0' * 64),
                           ('versionName', '../other'), ('versionCode', 0), ('sizeBytes', 0)]:
            metadata = self.metadata()
            metadata[key] = value
            with self.assertRaises(ValueError): backup_manifest(metadata)

    def test_prompt_levels_default_to_standard_and_force_stays_readable_by_old_tvs(self):
        self.assertEqual(release_policy(), dict(updatePrompt='standard', forceUpdate=False, minSupportedVersionCode=0))
        for level in ('badge', 'standard', 'persistent'):
            self.assertFalse(release_policy(level)['forceUpdate'])
            self.assertEqual(backup_manifest({**self.metadata(), **release_policy(level)})['updatePrompt'], level)
        self.assertTrue(release_policy('force')['forceUpdate'])
        backup_manifest({**self.metadata(), **release_policy('force')})
        with self.assertRaises(ValueError): release_policy('loud')

    def test_rejects_inconsistent_prompt_policy(self):
        for policy in (dict(updatePrompt='force', forceUpdate=False), dict(updatePrompt='badge', forceUpdate=True),
                       dict(updatePrompt='loud', forceUpdate=False)):
            with self.assertRaises(ValueError): backup_manifest({**self.metadata(), **policy})

    def test_finds_a_draft_release_that_the_tag_endpoint_cannot(self):
        listing = [{'tag_name': 'v3.7.20', 'draft': True, 'assets': []},
                   {'tag_name': 'v3.7.19', 'draft': False, 'assets': []}]
        with mock.patch.object(tv_update_backup, 'gh', return_value=json.dumps(listing)) as gh:
            self.assertTrue(release_by_tag('v3.7.20')['draft'])
            self.assertFalse(release_by_tag('v3.7.19')['draft'])
            self.assertIsNone(release_by_tag('v3.7.21'))
        for call in gh.call_args_list:
            self.assertNotIn('releases/tags/', ' '.join(call.args))
