import unittest
from unittest.mock import patch

from package_game_runtime import validate_host_permissions


class GameRuntimePermissionsTest(unittest.TestCase):
    def manifest(self, audio=True):
        names = ['INTERNET', 'ACCESS_NETWORK_STATE']
        if audio:
            names += ['WAKE_LOCK', 'MODIFY_AUDIO_SETTINGS']
        return '\n'.join("uses-permission: name='android.permission." + name + "'" for name in names)

    @patch('package_game_runtime.run')
    def test_runtime_permissions_must_belong_to_installed_host(self, run):
        run.return_value = self.manifest()
        validate_host_permissions('aapt', 'host.apk')
        run.assert_called_once_with('aapt', 'dump', 'permissions', 'host.apk')

    @patch('package_game_runtime.run')
    def test_rejects_launcher_that_only_supports_page_loading(self, run):
        run.return_value = self.manifest(audio=False)
        with self.assertRaisesRegex(ValueError, 'MODIFY_AUDIO_SETTINGS.*WAKE_LOCK'):
            validate_host_permissions('aapt', 'host.apk')

    @patch('package_game_runtime.run')
    def test_permission_in_metadata_is_not_a_requested_permission(self, run):
        run.return_value = self.manifest(audio=False) + (
            "\npermission: android.permission.WAKE_LOCK\n"
            "metadata: name='android.permission.MODIFY_AUDIO_SETTINGS'")
        with self.assertRaises(ValueError):
            validate_host_permissions('aapt', 'host.apk')


if __name__ == '__main__':
    unittest.main()
