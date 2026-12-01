import io
import json
import shutil
import tempfile
import unittest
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

    def write(self, *entries):
        (self.root / 'catalog.json').write_text(json.dumps({'extensions': list(entries)}), encoding='utf-8')

    def test_shipped_catalog_lists_only_the_released_extensions(self):
        result = extensions.manifest('https://api.gentv.app/tv', SHIPPED)['extensions']
        self.assertEqual([e['package'] for e in result], ['com.gentv.weather', 'com.ai.playtv'])
        self.assertEqual([e['source'] for e in result], ['official', 'community'])
        for item in result:
            self.assertTrue(item['screenshots'])
            for shot in item['screenshots']:
                self.assertRegex(shot['url'], r'^https://api\.gentv\.app/tv/extensions/[a-z0-9.-]+\.jpg\?v=[0-9a-f]{16}$')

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


if __name__ == '__main__':
    unittest.main()
