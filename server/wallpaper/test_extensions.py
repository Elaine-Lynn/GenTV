import io
import json
import os
import shutil
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest.mock import patch

import app
import extensions

SHIPPED = Path(__file__).parent / 'extensions'


def entry(**changes):
    value = {'id': 'demo', 'package': 'com.example.demo', 'source': 'community',
             'name': '示例', 'nameEn': 'Demo', 'summary': '一句话', 'description': '介绍',
             'author': '作者', 'tags': ['免费'], 'tagsEn': ['Free'],
             'screenshots': [{'file': 'demo.jpg', 'caption': '桌面'}]}
    value.update(changes)
    return value


def call(path, method='GET'):
    status = []
    body = b''.join(app.app({'PATH_INFO': path, 'REQUEST_METHOD': method, 'wsgi.input': io.BytesIO()},
                            lambda s, h: status.append((s, dict(h)))))
    return status[0][0], status[0][1], body


class ExtensionsTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        (self.root / 'demo.jpg').write_bytes(b'\xff\xd8demo')
        cache = patch.object(extensions, 'GITHUB_CACHE', self.root / 'github.json')
        cache.start()
        self.addCleanup(cache.stop)
        memory = patch.dict(extensions._github_cache, clear=True)
        memory.start()
        self.addCleanup(memory.stop)

    def write(self, *entries):
        (self.root / 'catalog.json').write_text(json.dumps({'extensions': list(entries)}), encoding='utf-8')

    def test_shipped_catalog_lists_only_the_released_extensions(self):
        result = extensions.manifest('https://api.gentv.app/tv', SHIPPED, self.root, lambda repository: None)['extensions']
        self.assertEqual([e['package'] for e in result], ['com.gentv.weather', 'com.example.lanterntv',
                                                          'com.earthpanda.hongguotv', 'com.ai.playtv', 'com.xingxuan.tv'])
        self.assertEqual([e['source'] for e in result], ['official'] + ['community'] * 4)
        for item in result:
            self.assertTrue(item['screenshots'])
            for shot in item['screenshots']:
                self.assertRegex(shot['url'], r'^https://api\.gentv\.app/tv/extensions/[a-z0-9.-]+\.(?:jpg|webp)\?v=[0-9a-f]{16}$')

    def test_screenshot_urls_follow_content(self):
        self.write(entry())
        first = extensions.manifest('https://x/tv/', self.root)['extensions'][0]['screenshots'][0]['url']
        self.assertTrue(first.startswith('https://x/tv/extensions/demo.jpg?v='))
        (self.root / 'demo.jpg').write_bytes(b'\xff\xd8changed')
        self.assertNotEqual(first, extensions.manifest('https://x/tv', self.root)['extensions'][0]['screenshots'][0]['url'])

    def test_english_falls_back_to_the_primary_text(self):
        self.write(entry())
        item = extensions.manifest('https://x/tv', self.root)['extensions'][0]
        self.assertEqual((item['nameEn'], item['summaryEn'], item['authorEn']), ('Demo', '一句话', '作者'))

    def test_home_shows_are_short_phrases_in_both_languages(self):
        self.write(entry(homeShows=['实时气温', ' 空气质量 '], homeShowsEn=['Live temperature', 'Air quality']),
                   entry(id='plain', package='com.example.plain'),
                   entry(id='same', package='com.example.same', homeShows=['继续观看']),
                   entry(id='many', package='com.example.many', homeShows=['a', 'b', 'c', 'd']),
                   entry(id='long', package='com.example.long', homeShows=['这一句话对卡片来说实在是太长太长了']),
                   entry(id='uneven', package='com.example.uneven', homeShows=['a', 'b'], homeShowsEn=['A']))
        items = {e['id']: e for e in extensions.manifest('https://x/tv', self.root)['extensions']}
        self.assertEqual(sorted(items), ['demo', 'plain', 'same'])
        self.assertEqual(items['demo']['homeShows'], ['实时气温', '空气质量'])
        self.assertEqual(items['demo']['homeShowsEn'], ['Live temperature', 'Air quality'])
        self.assertNotIn('homeShows', items['plain'])
        self.assertNotIn('homeShowsEn', items['same'])

    def test_shipped_catalog_says_what_each_extension_shows(self):
        for item in extensions.manifest('https://x/tv', SHIPPED, self.root, lambda repository: None)['extensions']:
            self.assertTrue(2 <= len(item['homeShows']) <= 3, item['id'])

    def test_invalid_entries_are_skipped_without_hiding_the_rest(self):
        self.write(entry(id='bad', package='com.example.bad', source='verified'),
                   entry(id='nofile', package='com.example.nofile', screenshots=[{'file': 'missing.jpg'}]),
                   entry(id='escape', package='com.example.escape', screenshots=[{'file': '../catalog.json'}]),
                   entry(id='noshots', package='com.example.noshots', screenshots=[]),
                   entry(),
                   entry(id='again', package='com.example.demo'))
        self.assertEqual([e['id'] for e in extensions.manifest('https://x/tv', self.root)['extensions']], ['demo'])

    def test_missing_or_damaged_catalogue_is_empty(self):
        self.assertEqual(extensions.manifest('https://x/tv', self.root), {'extensions': []})
        (self.root / 'catalog.json').write_text('{', encoding='utf-8')
        self.assertEqual(extensions.manifest('https://x/tv', self.root), {'extensions': []})

    def test_image_file_refuses_traversal_links_and_other_types(self):
        (self.root / 'link.jpg').symlink_to(self.root / 'demo.jpg')
        (self.root / 'notes.txt').write_text('x')
        self.assertIsNotNone(extensions.image_file('demo.jpg', self.root))
        for name in ('link.jpg', 'notes.txt', '../demo.jpg', 'catalog.json', '', 'Demo.JPG'):
            self.assertIsNone(extensions.image_file(name, self.root), name)

    def test_routes(self):
        self.write(entry())
        with patch.object(extensions, 'ROOT', self.root):
            status, headers, body = call('/tv/extensions')
            self.assertEqual(status, '200 OK')
            self.assertEqual(json.loads(body)['extensions'][0]['id'], 'demo')
            status, headers, body = call('/tv/extensions/demo.jpg')
            self.assertEqual((status, headers['Content-Type'], body), ('200 OK', 'image/jpeg', b'\xff\xd8demo'))
            self.assertEqual(call('/tv/extensions/catalog.json')[0], '404 Not Found')
            self.assertEqual(call('/tv/extensions/../app.py')[0], '404 Not Found')
            self.assertEqual(call('/tv/extensions', 'POST')[0], '405 Method Not Allowed')


    def test_hosted_apk_is_listed_only_while_its_file_is_there(self):
        sha = 'a' * 64
        self.write(entry(apk={'file': 'demo-v1.apk', 'size': 4, 'sha256': sha, 'versionName': '1.0', 'versionCode': 3},
                         signingCertificateSha256='b' * 64))
        releases = self.root / 'releases'
        releases.mkdir()
        self.assertNotIn('apk', extensions.manifest('https://x/tv', self.root, releases)['extensions'][0])
        (releases / 'demo-v1.apk').write_bytes(b'APK!')
        apk = extensions.manifest('https://x/tv', self.root, releases)['extensions'][0]['apk']
        self.assertEqual(apk, {'url': 'https://x/tv/releases/demo-v1.apk', 'fileName': 'demo-v1.apk', 'size': 4,
                               'sha256': sha, 'versionName': '1.0', 'versionCode': 3,
                               'signingCertificateSha256': 'b' * 64})
        (releases / 'demo-v1.apk').write_bytes(b'APK!!')
        self.assertNotIn('apk', extensions.manifest('https://x/tv', self.root, releases)['extensions'][0])

    def test_downloads_need_a_pinned_certificate_and_valid_metadata(self):
        (self.root / 'releases').mkdir()
        (self.root / 'releases' / 'demo.apk').write_bytes(b'APK!')
        good = {'file': 'demo.apk', 'size': 4, 'sha256': 'a' * 64, 'versionCode': 1}
        self.write(entry(apk=good),
                   entry(id='badsha', package='com.example.badsha', apk=dict(good, sha256='A' * 64),
                         signingCertificateSha256='b' * 64),
                   entry(id='escape', package='com.example.escape', apk=dict(good, file='../demo.apk'),
                         signingCertificateSha256='b' * 64),
                   entry(id='badrepo', package='com.example.badrepo', repository='https://github.com/a/b',
                         signingCertificateSha256='b' * 64))
        self.assertEqual(extensions.manifest('https://x/tv', self.root, self.root / 'releases')['extensions'], [])

    def test_community_repository_supplies_its_newest_release(self):
        calls = []

        def fetch(url):
            calls.append(url)
            if url.endswith('/releases/latest'):
                return {'tag_name': 'v0.2', 'published_at': '2026-12-01T00:00:00Z', 'assets': [
                    {'name': 'notes.txt', 'size': 3},
                    {'name': 'Demo-v0.2.apk', 'size': 9, 'digest': 'sha256:' + 'c' * 64,
                     'browser_download_url': 'https://github.com/Owner/Demo/releases/download/v0.2/Demo-v0.2.apk'}]}
            return {'full_name': 'Owner/Demo', 'description': 'A demo', 'stargazers_count': 5, 'forks_count': 1,
                    'license': {'spdx_id': 'MIT'}, 'pushed_at': '2026-12-01T01:00:00Z'}

        lookup = lambda repository: extensions.github_release(repository, fetch, now=1000.0)
        self.write(entry(repository='Owner/Demo', signingCertificateSha256='d' * 64))
        with patch.dict(extensions._github_cache, clear=True):
            item = extensions.manifest('https://x/tv', self.root, self.root, lookup)['extensions'][0]
            self.assertEqual(item['repository'], {'url': 'https://github.com/Owner/Demo', 'fullName': 'Owner/Demo',
                                                  'description': 'A demo', 'stars': 5, 'forks': 1, 'license': 'MIT',
                                                  'pushedAt': '2026-12-01T01:00:00Z'})
            self.assertEqual(item['apk'], {'url': 'https://github.com/Owner/Demo/releases/download/v0.2/Demo-v0.2.apk',
                                           'fileName': 'Demo-v0.2.apk', 'size': 9, 'sha256': 'c' * 64,
                                           'versionName': 'v0.2', 'publishedAt': '2026-12-01T00:00:00Z',
                                           'signingCertificateSha256': 'd' * 64})
            extensions.manifest('https://x/tv', self.root, self.root, lookup)
            self.assertEqual(len(calls), 2)  # cached

    def test_github_failure_keeps_the_address_and_the_last_answer(self):
        def broken(url):
            raise OSError('offline')

        self.write(entry(repository='Owner/Demo', signingCertificateSha256='d' * 64))
        with patch.dict(extensions._github_cache, clear=True):
            item = extensions.manifest('https://x/tv', self.root, self.root,
                                       lambda r: extensions.github_release(r, broken, now=1.0))['extensions'][0]
            self.assertEqual(item['repository'], {'url': 'https://github.com/Owner/Demo', 'fullName': 'Owner/Demo'})
            self.assertNotIn('apk', item)
            good = {'repository': {'url': 'u'}, 'apk': {'url': 'a'}}
            extensions._github_cache['Owner/Demo'] = (0.0, good)
            self.assertIs(extensions.github_release('Owner/Demo', broken, now=5.0), good)

    def test_github_answers_survive_a_worker_restart(self):
        calls = []

        def fetch(url):
            calls.append(url)
            return self.github_answer(url)

        first = extensions.github_release('Owner/Demo', fetch, now=1000.0)
        self.assertEqual(first['apk']['versionName'], 'v0.2')
        self.assertEqual(len(calls), 2)
        with patch.dict(extensions._github_cache, clear=True):  # a new worker: nothing in memory
            self.assertEqual(extensions.github_release('Owner/Demo', fetch, now=1000.0 + extensions.GITHUB_TTL - 1), first)
            self.assertEqual(len(calls), 2)  # read from disk, GitHub not asked
        with patch.dict(extensions._github_cache, clear=True):
            extensions.github_release('Owner/Demo', fetch, now=1000.0 + extensions.GITHUB_TTL)
            self.assertEqual(len(calls), 4)  # due again

    def test_failure_after_a_restart_keeps_the_saved_answer_and_waits_to_retry(self):
        def broken(url):
            raise OSError('rate limited')

        good = extensions.github_release('Owner/Demo', self.github_answer, now=0.0)
        later = extensions.GITHUB_TTL + 1
        with patch.dict(extensions._github_cache, clear=True):
            self.assertEqual(extensions.github_release('Owner/Demo', broken, now=later), good)
        calls = []
        with patch.dict(extensions._github_cache, clear=True):
            self.assertEqual(extensions.github_release('Owner/Demo', lambda url: calls.append(url) or broken(url),
                                                       now=later + extensions.GITHUB_RETRY - 1), good)
            self.assertEqual(calls, [])  # the failure was saved too: no retry before it is due

    def test_damaged_or_unwritable_disk_cache_only_means_asking_github(self):
        (self.root / 'github.json').write_text('{not json', encoding='utf-8')
        self.assertEqual(extensions.github_release('Owner/Demo', self.github_answer, now=0.0)['apk']['versionName'], 'v0.2')
        missing = self.root / 'missing' / 'github.json'
        with patch.dict(extensions._github_cache, clear=True):
            self.assertIsNotNone(extensions.github_release('Owner/Demo', self.github_answer, now=0.0, cache_file=missing))
        self.assertFalse(missing.exists())

    def test_github_token_is_sent_and_a_rejected_token_falls_back_to_anonymous(self):
        seen = []

        class Answer(io.BytesIO):
            def __enter__(self):
                return self

            def __exit__(self, *args):
                return False

        def urlopen(request, timeout):
            seen.append(request.get_header('Authorization'))
            if request.get_header('Authorization') == 'Bearer revoked':
                raise urllib.error.HTTPError(request.full_url, 401, 'Bad credentials', {}, None)
            return Answer(b'{"ok": true}')

        with patch.object(extensions.urllib.request, 'urlopen', urlopen):
            with patch.dict(os.environ, {'GENTV_GITHUB_TOKEN': ' good\n'}):
                self.assertEqual(extensions._github_json('https://api.github.com/x'), {'ok': True})
            with patch.dict(os.environ, {'GENTV_GITHUB_TOKEN': 'revoked'}):
                self.assertEqual(extensions._github_json('https://api.github.com/x'), {'ok': True})
            with patch.dict(os.environ, {}, clear=True):
                extensions._github_json('https://api.github.com/x')
        self.assertEqual(seen, ['Bearer good', 'Bearer revoked', None, None])

    @staticmethod
    def github_answer(url):
        if url.endswith('/releases/latest'):
            return {'tag_name': 'v0.2', 'assets': [
                {'name': 'Demo-v0.2.apk', 'size': 9, 'digest': 'sha256:' + 'c' * 64,
                 'browser_download_url': 'https://github.com/Owner/Demo/releases/download/v0.2/Demo-v0.2.apk'}]}
        return {'full_name': 'Owner/Demo'}

    def test_github_release_needs_one_apk_with_a_digest(self):
        repo = {'full_name': 'Owner/Demo'}
        apk = {'name': 'a.apk', 'size': 1, 'digest': 'sha256:' + 'c' * 64,
               'browser_download_url': 'https://github.com/Owner/Demo/releases/download/v1/a.apk'}
        for release in ({'assets': []}, {'assets': [apk, dict(apk, name='b.apk')]},
                        {'assets': [dict(apk, digest='')]}, {'prerelease': True, 'assets': [apk]},
                        {'assets': [dict(apk, browser_download_url='https://evil.example/a.apk')]}):
            with self.assertRaises(ValueError):
                extensions._github_info('Owner/Demo', repo, release)
        with self.assertRaises(ValueError):
            extensions._github_info('Owner/Demo', dict(repo, archived=True), {'assets': [apk]})


if __name__ == '__main__':
    unittest.main()
