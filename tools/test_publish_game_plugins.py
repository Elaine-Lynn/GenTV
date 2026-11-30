import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import publish_game_plugins as publish


class PublishGamePluginsTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.folder = Path(self.temporary.name)
        self.apk = self.folder / 'game_kart.apk'
        self.apk.write_bytes(b'signed-test-payload')
        self.tag = 'game-kart-v1.0.0'
        self.manifest = {
            'signingCertificateSha256': publish.CERTIFICATE,
            'plugin': {
                'name': self.apk.name,
                'url': f'https://github.com/{publish.REPO}/releases/download/{self.tag}/{self.apk.name}',
                'sizeBytes': self.apk.stat().st_size,
                'sha256': hashlib.sha256(self.apk.read_bytes()).hexdigest(),
            },
        }

    def test_rejects_incorrect_signature_digest_size_and_url(self):
        publish.check_asset(self.manifest, self.apk, self.tag)
        for field, value in [('sha256', '0' * 64), ('sizeBytes', 1),
                             ('url', 'https://example.com/game_kart.apk')]:
            with self.subTest(field=field):
                changed = json.loads(json.dumps(self.manifest))
                changed['plugin'][field] = value
                with self.assertRaises(ValueError):
                    publish.check_asset(changed, self.apk, self.tag)
        self.manifest['signingCertificateSha256'] = '0' * 64
        with self.assertRaises(ValueError):
            publish.check_asset(self.manifest, self.apk, self.tag)

    def test_public_release_is_never_modified(self):
        folder = self.folder / self.tag
        folder.mkdir()
        (folder / self.apk.name).write_bytes(self.apk.read_bytes())
        with patch.object(publish, 'run', side_effect=[
                json.dumps([[{'tag_name': self.tag, 'draft': False}]]), '{"assets": []}']) as run:
            with self.assertRaisesRegex(ValueError, 'Refusing to modify public release'):
                publish.publish_release(folder, 'a' * 40)
            self.assertFalse(any('upload' in call.args or 'edit' in call.args for call in run.call_args_list))

    def test_different_existing_asset_is_not_overwritten(self):
        folder = self.folder / self.tag
        folder.mkdir()
        (folder / self.apk.name).write_bytes(self.apk.read_bytes())

        def fake_run(*args):
            if args[1] == 'api':
                return json.dumps([[{'tag_name': self.tag, 'draft': True}]])
            if args[2] == 'view':
                return json.dumps({'assets': [{'name': self.apk.name}]})
            if args[2] == 'download':
                destination = Path(args[args.index('--dir') + 1])
                (destination / self.apk.name).write_bytes(b'different-existing-asset')
                return ''
            self.fail(f'Unexpected mutation: {args[:3]}')

        with patch.object(publish, 'run', side_effect=fake_run):
            with self.assertRaisesRegex(ValueError, 'Immutable release differs'):
                publish.publish_release(folder, 'a' * 40)

    def test_unchanged_backup_skips_commit_and_push(self):
        with patch.object(publish, 'run') as run, patch.object(publish.shutil, 'copytree'), \
                patch.object(publish.shutil, 'copyfile'):
            run.return_value = ''
            publish.update_backup(self.folder)
            self.assertFalse(any('push' in call.args or 'commit' in call.args for call in run.call_args_list))


if __name__ == '__main__':
    unittest.main()
