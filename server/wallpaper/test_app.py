import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import app

class WallpaperApiTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.old=app.MEDIA;self.oldstate=app.STATE;app.MEDIA=Path(self.tmp.name);app.STATE=app.MEDIA/"state"
    def tearDown(self):
        app.MEDIA=self.old;app.STATE=self.oldstate;self.tmp.cleanup()
    def get(self,path='/tv/wallpaper',method='GET',etag='',query='platform=tv',agent=''):
        result={}
        def start(status,headers):result.update(status=status,headers=dict(headers))
        body=b''.join(app.app({'PATH_INFO':path,'QUERY_STRING':query,'REQUEST_METHOD':method,
                               'HTTP_IF_NONE_MATCH':etag,'HTTP_USER_AGENT':agent},start))
        return result,body
    def test_old_routes_are_not_exposed(self):
        self.assertEqual(self.get("/wallpaper")[0]["status"], "404 Not Found")
        self.assertEqual(self.get("/wallpapers/one.jpg")[0]["status"], "404 Not Found")
    def test_update_manifest_and_missing(self):
        self.assertEqual(self.get('/tv/update')[0]['status'], '503 Service Unavailable')
        app.STATE.mkdir();(app.STATE/'update.json').write_text('{"versionCode":13}')
        self.assertEqual(json.loads(self.get('/tv/update')[1])['versionCode'],13)
    def test_tv_release_notes_are_preserved_with_or_without_the_sdk_floor(self):
        notes = {'zh':'修复壁纸\n改善焦点','en':'Fixed wallpaper\nImproved focus'}
        manifest = {'versionCode':58,'versionName':'3.7.36','minSdk':17,'releaseNotes':notes}
        app.STATE.mkdir()
        (app.STATE/'update.json').write_text(json.dumps(manifest, ensure_ascii=False), encoding='utf-8')
        for agent, minimum in (('GenTV/3.7.35',17),('GenTV/3.7.27',24)):
            with self.subTest(agent=agent):
                response, body = self.get('/tv/update', agent=agent)
                self.assertEqual(response['status'], '200 OK')
                self.assertEqual(json.loads(body), dict(manifest, minSdk=minimum))
    def test_tv_update_keeps_notes_at_65536_bytes(self):
        self.check_tv_update_notes_size(65536, keep_notes=True)
    def test_tv_update_omits_notes_at_65537_bytes(self):
        self.check_tv_update_notes_size(65537, keep_notes=False)
    def check_tv_update_notes_size(self, size, *, keep_notes):
        metadata = {'versionCode':58,'minSdk':17,'sha256':'a'*64}
        notes = {'zh':'更新','en':''}
        manifest = dict(metadata, releaseNotes=notes)
        overhead = len(json.dumps(manifest, separators=(',', ':')).encode('utf-8'))
        notes['en'] = 'x' * (size - overhead)
        app.STATE.mkdir()
        (app.STATE/'update.json').write_text(json.dumps(manifest, ensure_ascii=False), encoding='utf-8')
        for agent, minimum in (('GenTV/3.7.35',17),('GenTV/3.7.27',24)):
            with self.subTest(agent=agent):
                response, body = self.get('/tv/update', agent=agent)
                self.assertEqual(response['status'], '200 OK')
                self.assertEqual(int(response['headers']['Content-Length']), len(body))
                if keep_notes:
                    self.assertEqual(len(body), size)
                    self.assertEqual(json.loads(body), dict(manifest, minSdk=minimum))
                else:
                    self.assertLess(len(body), 65536)
                    self.assertEqual(json.loads(body), dict(metadata, minSdk=minimum))
    def test_statistics_aggregate_and_reject_identifiers(self):
        def post(payload):
            raw=json.dumps(payload).encode();result={}
            app.app({'PATH_INFO':'/tv/stats','REQUEST_METHOD':'POST','CONTENT_LENGTH':str(len(raw)),'wsgi.input':io.BytesIO(raw)},
                    lambda status,headers:result.update(status=status))
            return result['status']
        event={'event':'session','versionCode':13,'foregroundSeconds':42}
        self.assertEqual(post(event),'204 No Content');self.assertEqual(post(event),'204 No Content')
        with app.sqlite3.connect(app.STATE/'stats.sqlite3') as db:
            self.assertEqual(db.execute('SELECT sessions,seconds FROM daily').fetchone(),(2,84))
        self.assertEqual(post(dict(event,deviceId='private')),'400 Bad Request')
        self.assertEqual(post(dict(event,foregroundSeconds=-1)),'400 Bad Request')
        self.assertEqual(self.get('/tv/stats')[0]['status'],'405 Method Not Allowed')
    def test_empty(self):
        r,b=self.get();self.assertEqual(r['status'],'200 OK');self.assertEqual(json.loads(b)['wallpapers'],[])

    def test_catalog_summary_returns_available_ids_and_varies_by_host_version(self):
        for name in (app.DEFAULT_IMAGE, app.CAT_VIDEO, app.CAT_PREVIEW, 'mountain.jpg',
                     'mountain-preview.jpg', 'pet-sunlit-cat.mp4', 'pet-sunlit-cat-preview.jpg',
                     'pet-rainbow-ducks.mp4'):
            (app.MEDIA / name).write_bytes(b'fixture')
        extension_root = app.MEDIA / 'extensions'
        extension_root.mkdir()
        (extension_root / 'demo.jpg').write_bytes(b'fixture')
        demo = {'id': 'demo', 'package': 'com.example.demo', 'source': 'official',
                'name': 'Demo', 'summary': 'Summary', 'description': 'Description', 'author': 'Author',
                'screenshots': [{'file': 'demo.jpg'}]}
        (extension_root / 'catalog.json').write_text(json.dumps({'extensions': [
            demo,
            dict(demo, id='duplicate'),
            dict(demo, id='future', package='com.example.future', minHostVersion='3.8.0'),
            dict(demo, id='missing-shot', package='com.example.missing', screenshots=[{'file': 'absent.jpg'}]),
        ]}), encoding='utf-8')

        path = '/tv/catalog-summary'
        agent = 'GenTV/3.7.38'
        with (patch.object(app.extensions, 'ROOT', extension_root),
              patch.object(app.extensions, 'read_snapshot', side_effect=AssertionError('read mirror')),
              patch.object(Path, 'read_bytes', side_effect=AssertionError('read media'))):
            response, body = self.get(path, agent=agent)
            self.assertEqual(response['status'], '200 OK')
            self.assertEqual(json.loads(body), {
                'wallpaper_ids': ['cat-loop', 'default', 'image-mountain.jpg', 'pet-sunlit-cat'],
                'wallpaper_count': 4, 'extension_ids': ['demo'], 'extension_count': 1,
            })
            headers = response['headers']
            self.assertEqual(headers['Content-Type'], 'application/json; charset=utf-8')
            self.assertEqual(headers['Cache-Control'], 'private, max-age=600')
            self.assertEqual(headers['Vary'], 'User-Agent')
            self.assertEqual(self.get(path, agent=agent, etag=headers['ETag'])[0]['status'], '304 Not Modified')
            head, head_body = self.get(path, method='HEAD', agent=agent)
            self.assertEqual(int(head['headers']['Content-Length']), len(body))
            self.assertEqual(head_body, b'')
            self.assertEqual(self.get(path, method='POST')[0]['status'], '405 Method Not Allowed')
            newer, newer_body = self.get(path, agent='GenTV/3.8.0', etag=headers['ETag'])
            self.assertEqual(newer['status'], '200 OK')
            self.assertEqual(json.loads(newer_body)['extension_ids'], ['demo', 'future'])
            self.assertEqual(json.loads(newer_body)['extension_count'], 2)

    def test_empty_catalogs_are_authoritative(self):
        empty = {'wallpaper_ids': [], 'wallpaper_count': 0, 'extension_ids': [], 'extension_count': 0}
        with patch.object(app.extensions, 'ROOT', app.MEDIA / 'extensions'):
            app.extensions.ROOT.mkdir()
            (app.extensions.ROOT / 'catalog.json').write_text('{"extensions":[]}', encoding='utf-8')
            response, body = self.get('/tv/catalog-summary')
            self.assertEqual(response['status'], '200 OK')
            self.assertEqual(json.loads(body), empty)
            self.assertEqual(json.loads(self.get('/tv/extensions')[1]), {'extensions': []})
            groups = json.loads(self.get(query='view=catalog')[1])['categories']
            self.assertFalse([i for g in groups for i in g['items'] if i['kind'] in ('image', 'video')])

    def assert_catalog_unavailable(self, path, query=''):
        for method in ('GET', 'HEAD'):
            response, body = self.get(path, query=query, method=method)
            self.assertEqual(response['status'], '503 Service Unavailable')
            self.assertEqual(response['headers']['Cache-Control'], 'no-store')
            self.assertEqual(body, b'')

    def test_unreadable_media_directory_fails_summary_and_both_wallpaper_views(self):
        with patch.object(app, 'MEDIA', app.MEDIA / 'missing'):
            self.assert_catalog_unavailable('/tv/catalog-summary')
            self.assert_catalog_unavailable('/tv/wallpaper', 'view=catalog')
            self.assert_catalog_unavailable('/tv/wallpaper')
            self.assertEqual(self.get('/tv/wallpapers/one.jpg')[0]['status'], '404 Not Found')

    def test_one_unreadable_video_or_preview_fails_catalog_and_summary(self):
        for name in (app.CAT_VIDEO, app.CAT_PREVIEW, 'good.jpg'):
            (app.MEDIA / name).write_bytes(b'fixture')
        lstat = Path.lstat
        def read_info(path):
            if path == broken:
                raise PermissionError('media unavailable')
            return lstat(path)

        for broken in (app.MEDIA / app.CAT_VIDEO, app.MEDIA / app.CAT_PREVIEW):
            with self.subTest(file=broken.name), patch.object(Path, 'lstat', read_info):
                self.assert_catalog_unavailable('/tv/wallpaper', 'view=catalog')
                self.assert_catalog_unavailable('/tv/catalog-summary')

    def test_bad_image_fails_catalogs_but_does_not_affect_another_image(self):
        broken = app.MEDIA / 'broken.jpg'
        broken.write_bytes(b'bad')
        (app.MEDIA / 'good.jpg').write_bytes(b'good')
        lstat = Path.lstat
        def read_info(path):
            if path == broken:
                raise OSError('media I/O failure')
            return lstat(path)

        with patch.object(Path, 'lstat', read_info):
            self.assert_catalog_unavailable('/tv/wallpaper')
            self.assert_catalog_unavailable('/tv/wallpaper', 'view=catalog')
            self.assert_catalog_unavailable('/tv/catalog-summary')
            with patch.object(Path, 'iterdir', side_effect=AssertionError('scanned siblings')):
                get, body = self.get('/tv/wallpapers/good.jpg')
                head, empty = self.get('/tv/wallpapers/good.jpg', method='HEAD')
                self.assertEqual((get['status'], body), ('200 OK', b'good'))
                self.assertEqual((head['status'], empty), ('200 OK', b''))
                self.assertEqual(head['headers'], get['headers'])
                self.assertEqual(head['headers']['Content-Length'], '4')

    def test_missing_invalid_and_deep_catalog_fail_summary_and_extensions(self):
        deep = b'{"extensions":' + b'[' * 20000 + b']' * 20000 + b'}'
        with patch.object(app.extensions, 'ROOT', app.MEDIA):
            for data in (None, b'{', b'{"extensions":{}}', b'\xff', deep):
                with self.subTest(size=len(data) if data else None):
                    if data is not None:
                        (app.MEDIA / 'catalog.json').write_bytes(data)
                    self.assert_catalog_unavailable('/tv/catalog-summary')
                    self.assert_catalog_unavailable('/tv/extensions')
            (app.MEDIA / 'index.json').write_bytes(deep)
            self.assertEqual(app.extensions.read_snapshot(app.MEDIA), {})

    def test_non_utf8_filename_is_skipped_in_every_view(self):
        valid = app.MEDIA / '海.jpg'
        valid.write_bytes(b'fixture')
        # Simulate Linux surrogateescape even on filesystems that reject invalid bytes.
        invalid = app.MEDIA / 'bad\udcff.jpg'
        lstat = Path.lstat
        with (patch.object(Path, 'iterdir', return_value=[invalid, valid]),
              patch.object(Path, 'lstat', lambda path: lstat(valid if path == invalid else path)),
              patch.object(app.extensions, 'catalog_ids', return_value=[])):
            self.assertEqual(json.loads(self.get('/tv/catalog-summary')[1])['wallpaper_ids'], ['image-海.jpg'])
            groups = json.loads(self.get(query='view=catalog')[1])['categories']
            self.assertEqual([item['id'] for item in groups[3]['items']], ['image-海.jpg'])
            self.assertEqual([item['title'] for item in json.loads(self.get()[1])['wallpapers']], ['海'])

    def test_catalog_preserves_legacy_rotation_and_serves_seed_video(self):
        for name in (app.CAT_VIDEO, app.CAT_PREVIEW, app.AROWANA_VIDEO, app.AROWANA_PREVIEW, app.DEFAULT_IMAGE, 'existing.jpg'):
            (app.MEDIA / name).write_bytes(b'fixture')
        response, body = self.get(query='view=catalog')
        self.assertEqual(response['status'], '200 OK')
        groups = json.loads(body)['categories']
        self.assertEqual([group['id'] for group in groups],
                         ['pets', 'nature', 'dreamy', 'images', 'shuffle'])
        self.assertEqual(groups[0]['items'][0]['path'], 'wallpapers/' + app.CAT_VIDEO)
        self.assertEqual(groups[0]['items'][1]['id'], 'arowana-loop')
        self.assertEqual(groups[0]['items'][1]['path'], 'wallpapers/' + app.AROWANA_VIDEO)
        self.assertEqual(groups[0]['items'][1]['preview'], 'wallpapers/' + app.AROWANA_PREVIEW)
        self.assertEqual(len(groups[0]['items']), 2)
        self.assertNotIn('placeholder', [i['kind'] for g in groups for i in g['items']])
        self.assertEqual(groups[3]['items'][0]['id'], 'default')
        self.assertEqual([i['id'] for i in groups[4]['items']],
                         ['shuffle-all', 'shuffle-pets', 'shuffle-nature', 'shuffle-dreamy', 'shuffle-images'])
        self.assertEqual(len(json.loads(self.get()[1])['wallpapers']), 1)
        self.assertEqual(self.get('/tv/wallpapers/' + app.CAT_VIDEO)[1], b'fixture')
        self.assertEqual(self.get('/tv/wallpapers/' + app.AROWANA_VIDEO)[1], b'fixture')

    def test_list_and_media(self):
        (app.MEDIA/'one.jpg').write_bytes(b'fixture')
        r,b=self.get();items=json.loads(b)['wallpapers'];self.assertEqual(len(items),1)
        self.assertTrue(items[0]['url'].startswith('https://api.gentv.app/tv/wallpapers/one.jpg?v='))
        self.assertEqual(self.get('/tv/wallpapers/one.jpg')[1],b'fixture')
    def test_redeploy_with_same_bytes_keeps_version_and_etag(self):
        import os
        image = app.MEDIA / 'one.jpg'
        image.write_bytes(b'fixture')
        first, body = self.get()
        stat = image.stat()
        os.utime(image, ns=(stat.st_atime_ns, stat.st_mtime_ns + 1_000_000_000))
        second, again = self.get()
        self.assertEqual(body, again)
        self.assertEqual(first['headers']['ETag'], second['headers']['ETag'])
        self.assertEqual(self.get(etag=first['headers']['ETag'])[0]['status'], '304 Not Modified')

    def test_same_length_content_change_changes_version_even_with_restored_mtime(self):
        import os
        image = app.MEDIA / 'one.jpg'
        image.write_bytes(b'first')
        stat = image.stat()
        first = json.loads(self.get()[1])['wallpapers'][0]['id']
        image.write_bytes(b'other')
        os.utime(image, ns=(stat.st_atime_ns, stat.st_mtime_ns))
        second = json.loads(self.get()[1])['wallpapers'][0]['id']
        self.assertNotEqual(first, second)

    def test_pre_rendered_previews_are_served_but_never_listed(self):
        (app.MEDIA/'coast.jpg').write_bytes(b'full')
        (app.MEDIA/'coast-preview.jpg').write_bytes(b'small')
        (app.MEDIA/'desert.jpg').write_bytes(b'full')
        rotation=json.loads(self.get()[1])['wallpapers']
        self.assertEqual([i['url'].split('?')[0].rsplit('/',1)[1] for i in rotation],['coast.jpg','desert.jpg'])
        stills={i['id']:i for i in json.loads(self.get(query='view=catalog')[1])['categories'][3]['items']}
        self.assertEqual(stills['image-coast.jpg']['preview'],'wallpapers/coast-preview.jpg')
        self.assertEqual(stills['image-coast.jpg']['path'],'wallpapers/coast.jpg')
        self.assertEqual(stills['image-desert.jpg']['preview'],'wallpapers/desert.jpg')
        self.assertNotIn('image-coast-preview.jpg',stills)
        self.assertEqual(self.get('/tv/wallpapers/coast-preview.jpg')[1],b'small')
    def test_extra_videos_appear_only_with_their_preview(self):
        (app.MEDIA/'pet-tea-bear.mp4').write_bytes(b'video')
        (app.MEDIA/'pet-tea-bear-preview.jpg').write_bytes(b'still')
        (app.MEDIA/'nature-alpine-lake.mp4').write_bytes(b'video')   # preview not published yet
        groups={g['id']:g['items'] for g in json.loads(self.get(query='view=catalog')[1])['categories']}
        bear=[i for i in groups['pets'] if i['id']=='pet-tea-bear']
        self.assertEqual(bear[0]['path'],'wallpapers/pet-tea-bear.mp4')
        self.assertEqual(bear[0]['preview'],'wallpapers/pet-tea-bear-preview.jpg')
        self.assertEqual(groups['nature'],[])
        self.assertNotIn('image-pet-tea-bear-preview.jpg',[i['id'] for i in groups['images']])
        self.assertEqual(self.get('/tv/wallpapers/pet-tea-bear.mp4')[1],b'video')
    def test_known_stills_carry_localized_titles(self):
        (app.MEDIA/'milky-way.jpg').write_bytes(b'full')
        (app.MEDIA/'harbour.jpg').write_bytes(b'full')
        stills={i['id']:i for i in json.loads(self.get(query='view=catalog')[1])['categories'][3]['items']}
        self.assertEqual((stills['image-milky-way.jpg']['title'],stills['image-milky-way.jpg']['titleEn']),('银河','Milky Way'))
        self.assertEqual(stills['image-harbour.jpg']['title'],'harbour')
        rotation=json.loads(self.get()[1])['wallpapers']
        self.assertEqual({w['title'] for w in rotation},{'银河','harbour'})
    def test_utf8_filenames(self):
        (app.MEDIA/'海岸.jpg').write_bytes(b'fixture')
        self.assertIn('%E6%B5%B7',json.loads(self.get()[1])['wallpapers'][0]['url'])
        path=('/tv/wallpapers/海岸.jpg').encode('utf-8').decode('latin-1')
        self.assertEqual(self.get(path)[1],b'fixture')
    def test_head_and_etag(self):
        r,b=self.get();self.assertEqual(self.get(method='HEAD')[1],b'')
        self.assertEqual(self.get(etag=r['headers']['ETag'])[0]['status'],'304 Not Modified')
    def test_traversal_and_writes_refused(self):
        self.assertEqual(self.get('/tv/wallpapers/../app.py')[0]['status'],'404 Not Found')
        self.assertEqual(self.get(method='POST')[0]['status'],'405 Method Not Allowed')
    def test_symlinks_and_non_images_ignored(self):
        (app.MEDIA/'file.txt').write_text('private');(app.MEDIA/'link.jpg').symlink_to(app.MEDIA/'file.txt')
        (app.MEDIA/'.hidden.jpg').write_bytes(b'hidden')
        (app.MEDIA/'empty.jpg').touch()
        (app.MEDIA/'unknown.mp4').write_bytes(b'video')
        (app.MEDIA/'folder.jpg').mkdir()
        self.assertEqual(json.loads(self.get()[1])['wallpapers'],[])
        for name in ('file.txt', 'link.jpg', '.hidden.jpg', 'empty.jpg', 'unknown.mp4',
                     'folder.jpg', 'nested/../link.jpg', 'bad\x00.jpg'):
            self.assertEqual(self.get('/tv/wallpapers/' + name)[0]['status'], '404 Not Found', name)

if __name__=='__main__':unittest.main()

class HeldUpdateTest(unittest.TestCase):
    def test_held_versions_get_their_own_release_and_others_the_latest(self):
        import tempfile
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as directory:
            state=Path(directory)
            (state/'update.json').write_text('{"versionCode":49,"versionName":"3.7.27"}')
            (state/'update-legacy.json').write_text('{"versionCode":21}')
            (state/'update-hold.json').write_text(json.dumps({
                '3.7.26':{'versionCode':48,'versionName':'3.7.26'},
                '3.7.25':{'versionCode':47,'versionName':'3.7.24'}}))
            def fetch(agent,query='platform=tv'):
                with patch.object(app,'STATE',state):
                    return json.loads(b''.join(app.app({'PATH_INFO':'/tv/update','QUERY_STRING':query,'REQUEST_METHOD':'GET',
                                                        'HTTP_USER_AGENT':agent},lambda s,h:None)))['versionCode']
            self.assertEqual(fetch('GenTV/3.7.26'),48)
            # Not held, or an entry that names another version: the latest release as before.
            for agent in ('GenTV/3.7.27','GenTV/3.7.25','GenTV/3.7.26-debug','curl'):
                self.assertEqual(fetch(agent),49)
            self.assertEqual(fetch('GenTV/3.6.1'),21)
            (state/'update-hold.json').write_text('not json')
            self.assertEqual(fetch('GenTV/3.7.26'),49)
            (state/'update-hold.json').unlink()
            self.assertEqual(fetch('GenTV/3.7.26'),49)


class OldBuildSdkFloorTest(unittest.TestCase):
    def test_builds_before_the_fixes_update_on_android_7_and_later_only(self):
        import tempfile
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as directory:
            state=Path(directory)
            latest={'versionCode':51,'versionName':'3.7.29','minSdk':17,'sha256':'a'*64}
            (state/'update.json').write_text(json.dumps(latest))
            (state/'update-legacy.json').write_text('{"versionCode":21}')
            (state/'update-hold.json').write_text(json.dumps({'3.7.20':{'versionCode':42,'versionName':'3.7.20','minSdk':17}}))
            def fetch(agent):
                with patch.object(app,'STATE',state):
                    return json.loads(b''.join(app.app({'PATH_INFO':'/tv/update','QUERY_STRING':'platform=tv','REQUEST_METHOD':'GET',
                                                        'HTTP_USER_AGENT':agent},lambda s,h:None)))
            # Older builds: the same release, offered to Android 7.0+ only.
            for agent in ('GenTV/3.7.14','GenTV/3.7.26','GenTV/3.7.27','GenTV/3.7.9'):
                self.assertEqual(fetch(agent),dict(latest,minSdk=24))
            # Builds with the fixes, and anything that is not a release build, read the manifest as published.
            for agent in ('GenTV/3.7.28','GenTV/3.7.29','GenTV/3.8.0','GenTV/4.0.0','GenTV/3.10.0','GenTV/3.7.27-debug','curl',''):
                self.assertEqual(fetch(agent),latest)
            # A held build keeps its own manifest untouched; the legacy channel has no minSdk to raise.
            self.assertEqual(fetch('GenTV/3.7.20'),{'versionCode':42,'versionName':'3.7.20','minSdk':17})
            self.assertEqual(fetch('GenTV/3.6.1'),{'versionCode':21})
            # A release that already asks for more, or names no minSdk (26 on a TV), is left alone.
            for manifest in (dict(latest,minSdk=26),{'versionCode':51},dict(latest,minSdk='17')):
                (state/'update.json').write_text(json.dumps(manifest))
                self.assertEqual(fetch('GenTV/3.7.26'),manifest)

    def test_phone_manifest_is_never_changed(self):
        import tempfile
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as directory:
            state=Path(directory)
            (state/'update-mobile.json').write_text('{"versionCode":20,"minSdk":17}')
            with patch.object(app,'STATE',state):
                body=b''.join(app.app({'PATH_INFO':'/tv/update','QUERY_STRING':'platform=mobile','REQUEST_METHOD':'GET',
                                       'HTTP_USER_AGENT':'GenTV/3.7.26'},lambda s,h:None))
            self.assertEqual(json.loads(body),{'versionCode':20,'minSdk':17})


class LegacyReleaseCompatibilityTest(unittest.TestCase):
    def test_debug_user_agent_uses_compatible_channel(self):
        import tempfile
        from unittest.mock import patch
        with tempfile.TemporaryDirectory() as directory:
            state=Path(directory)
            (state/'update.json').write_text('{"versionCode":22}')
            (state/'update-legacy.json').write_text('{"versionCode":21}')
            for agent,expected in [('GenTV/3.6.1',21),('GenTV/3.7.0',22),('curl',22)]:
                result={}
                with patch.object(app,'STATE',state):
                    body=b''.join(app.app({'PATH_INFO':'/tv/update','QUERY_STRING':'platform=tv','REQUEST_METHOD':'GET','HTTP_USER_AGENT':agent},lambda s,h:result.update(status=s)))
                self.assertEqual(result['status'],'200 OK')
                self.assertEqual(json.loads(body)['versionCode'],expected)
