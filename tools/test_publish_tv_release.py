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
from tv_update_backup import CERT, MAX_MANIFEST_BYTES, backup_manifest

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

    def test_markdown_extracts_the_v3737_release_body(self):
        groups = (
            ('首页与 Gen 扩展', (
                'Gen 扩展改为每行六个应用、向下翻页，并露出下一行的一部分。上方预览区位置固定，始终显示当前选中的应用。',
                '扩展应用可以自己定义首页布局，旧扩展不受影响。半透明图片后面会直接显示壁纸。',
                '其他应用在后台更新时，正在显示的扩展内容不再消失，焦点也不会跳走。',
                '从首页移除的应用，可以在「GenTV 设置 › 更多应用」里加回来。「替换为其他应用」现在可以选择任意应用。',
            )),
            ('设备兼容', (
                '当贝盒子 B3、哈趣 K3 Ultra Max 可以打开电视系统设置。',
                '修复 Android 4.2–4.4 无法连接服务器的问题，在线壁纸、在线图标和更新检查恢复可用。Android 4.2 的时钟不再把小时显示成“HH”。',
                'Android 5.0 以下的小米电视增加信号源菜单。',
                '改善 Android 12 及以上系统从 U 盘选择壁纸的功能。',
            )),
            ('稳定性', ('修复在首页按主页键时可能出现的崩溃，并减少打开应用时的等待。',)),
        )
        english = (
            'Gen Extensions is now a six-column grid that pages downwards, with a fixed preview of the focused app. '
            'Extensions can define their own Home layout, and translucent pictures show the wallpaper behind them. '
            'Extension content stays on screen while unrelated apps update. Apps removed from Home can be added back '
            'from GenTV settings › More apps, and any app can replace a Home tile.\n\n'
            'TV settings opens on Dangbei B3 and Haqu K3 Ultra Max. Online wallpapers, icons and update checks work on '
            'Android 4.2–4.4, and the Android 4.2 clock shows the hour. Xiaomi TVs below Android 5.0 get an input menu, '
            'and choosing wallpapers from USB storage works better on Android 12 and later. This release also fixes '
            'a possible crash when pressing Home on the home screen.'
        )
        path = self.root / 'release.md'
        sections = ['## ' + title + '\n\n' + '\n'.join('- ' + item for item in items) for title, items in groups]
        path.write_text('\n\n'.join([
            '# GenTV TV v3.7.37 更新日志', '电视版 `com.gentv.tv` · 3.7.37 / code59 · 标准可选更新。',
            *sections, '## English summary', english,
        ]) + '\n', encoding='utf-8')
        expected_chinese = '\n\n'.join('\n'.join([title, *('• ' + item for item in items)]) for title, items in groups)
        self.assertEqual(release.load_markdown_release_notes(path), {'zh': expected_chinese, 'en': english})

    def test_markdown_extracts_v3736_top_level_list_and_subsection(self):
        path = Path(__file__).resolve().parents[1] / 'docs/release-notes-v3.7.36.md'
        notes = release.load_markdown_release_notes(path)
        self.assertTrue(notes['zh'].startswith('• 改善部分乐视／MStar、康佳、TCL、海尔、小米与酷开设备'))
        self.assertIn('\n\nGen 天气 1.0.3\n• 快速切换城市时', notes['zh'])
        self.assertEqual(sum(line.startswith('• ') for line in notes['zh'].splitlines()), 5)
        self.assertNotIn('code58', notes['zh'])
        self.assertNotIn('English summary', notes['zh'])
        self.assertTrue(notes['en'].startswith('GenTV improves input, settings, network and backlight controls'))
        self.assertIn('\n\nGen Weather 1.0.3 fixes stale forecasts', notes['en'])

    def test_markdown_cleans_inline_formatting_and_omits_empty_languages(self):
        path = self.root / 'release.md'
        cases = (
            ('# 新版\r\n\r\n`com.gentv.tv` / code59\r\n\r\n### 修复 ###\r\n\r\n'
             '* **调整** `__title__` 与 [__首页__](https://example.test/home_(tv))\r\n\r\n \r\n完成',
             {'zh': '修复\n• 调整 __title__ 与 首页\n\n完成'}),
            ('# Release\n\n## eNgLiSh\tSuMmArY  \n\n- **Fixed** [focus](https://example.test/focus)'
             '\u2028\u2028\u2028Second paragraph.', {'en': '• Fixed focus\n\nSecond paragraph.'}),
            ('# Release\n\n- **Improved** `Home`', {'en': '• Improved Home'}),
            ('# 更新\n\n电视版 3.7.37\n\n只保留正文\n\n## English summary\n', {'zh': '只保留正文'}),
        )
        for source, expected in cases:
            with self.subTest(source=source):
                path.write_text(source, encoding='utf-8-sig')
                self.assertEqual(release.load_markdown_release_notes(path), expected)

    def test_markdown_rejects_metadata_only_and_invalid_utf8(self):
        path = self.root / 'release.md'
        path.write_text('# 更新日志\n\n电视版 `com.gentv.tv` · 3.7.37 / code59\n\n## English summary\n', encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'nonblank text'):
            release.load_markdown_release_notes(path)
        path.write_bytes(b'# Release\n\n- invalid \xff')
        with self.assertRaises(UnicodeDecodeError):
            release.load_markdown_release_notes(path)

    def test_cli_rejects_combined_json_and_markdown_options(self):
        error = io.StringIO()
        argv = ['publish_tv_release.py', '--release-notes-file', 'notes.json', '--release-notes-md', 'notes.md']
        with mock.patch('sys.argv', argv), contextlib.redirect_stderr(error), self.assertRaises(SystemExit) as failed:
            release.main()
        self.assertEqual(failed.exception.code, 2)
        self.assertIn('--release-notes-md: not allowed with argument --release-notes-file', error.getvalue())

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

    def test_cli_enforces_each_markdown_manifest_size_limit(self):
        path = self.root / 'notes.md'
        argv = ['publish_tv_release.py', '--prepare-only', '--skip-channel-builds',
                '--api-base-url', 'https://primary.example/tv/', '--release-notes-md', str(path)]
        info = dict(versionName='3.7.37', versionCode=59, minSdk=17, signingCertificateSha256=CERT,
                    sha256=hashlib.sha256(self.apk.read_bytes()).hexdigest(), sizeBytes=self.apk.stat().st_size)
        config = self.root / 'work' / 'tv-release-github' / '3.7.37' / 'config.json'
        metadata = dict(**info, packageName='com.gentv.tv', url='https://primary.example/tv/releases/gentv-tv-3.7.37.apk',
                        **release.release_policy(release.DEFAULT_UPDATE_PROMPT), releaseNotes={'en': 'x'})
        base_size = len(release.serialize_manifest(backup_manifest(metadata), backup=True).encode('utf-8'))
        exact_backup_limit = 'x' * (MAX_MANIFEST_BYTES - base_size + 1)
        error = io.StringIO()
        with mock.patch.object(release, '__file__', str(self.root / 'tools' / 'publish_tv_release.py')), \
                mock.patch.dict(os.environ, {'ANDROID_HOME': str(self.root)}), mock.patch('sys.argv', argv), \
                mock.patch.object(release.subprocess, 'check_output', return_value=f'GENTV_RELEASE_CERT={CERT}\nGENTV_UMENG_KEY_SHA256={CERT}'), \
                mock.patch.object(release, '_verify_apk', return_value=info), \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(error):
            path.write_text('## English summary\n' + exact_backup_limit, encoding='utf-8')
            with self.assertRaises(SystemExit) as done:
                release.main()
            self.assertEqual(done.exception.code, 0)
            prepared = config.read_bytes()
            self.assertEqual(len(prepared), MAX_MANIFEST_BYTES)
            self.assertEqual(json.loads(prepared)['releaseNotes'], {'en': exact_backup_limit})

            for source, manifest in (('## English summary\n' + exact_backup_limit + 'x', 'Backup config.json'),
                                     ('汉' * 11000, 'Primary update.json')):
                with self.subTest(manifest=manifest):
                    error.truncate(0)
                    error.seek(0)
                    path.write_text(source, encoding='utf-8')
                    with self.assertRaises(SystemExit) as failed:
                        release.main()
                    self.assertEqual(failed.exception.code, 2)
                    self.assertIn(manifest, error.getvalue())
                    self.assertIn('65536-byte limit', error.getvalue())
                    self.assertEqual(config.read_bytes(), prepared)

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
        markdown = self.root / 'release.md'
        markdown.write_text('## 更新\n\n- 恢复焦点\n\n## English summary\n\n**Fixed** focus.', encoding='utf-8')

        for live, archived, extra, expected in (
            (dict(matching, releaseNotes=live_notes), matching, [], live_notes),
            (dict(matching, versionCode=58, releaseNotes=live_notes), matching, [], archived_notes),
            (dict(matching, sha256='0' * 64, releaseNotes=live_notes), dict(matching, versionCode=58), [], None),
            (dict(matching, releaseNotes=live_notes), matching, ['--release-notes-file', str(explicit)], {'en': 'Explicit notes'}),
            (dict(matching, releaseNotes=live_notes), matching, ['--release-notes-md', str(markdown)],
             {'zh': '更新\n• 恢复焦点', 'en': 'Fixed focus.'}),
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
