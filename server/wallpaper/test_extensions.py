import hashlib
import io
import json
import shutil
import tempfile
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch
from urllib.error import HTTPError

import app
import extensions
import extension_sync

SHIPPED = Path(__file__).parent / 'extensions'


def entry(**changes):
    value = {'id': 'demo', 'package': 'com.example.demo', 'source': 'community',
             'name': '示例', 'nameEn': 'Demo', 'summary': '一句话', 'description': '介绍',
             'author': '作者', 'tags': ['免费'], 'tagsEn': ['Free'],
             'screenshots': [{'file': 'demo.jpg', 'caption': '桌面'}]}
    value.update(changes)
    return value


def call(path, method='GET', user_agent='', etag=''):
    status = []
    body = b''.join(app.app({'PATH_INFO': path, 'REQUEST_METHOD': method, 'wsgi.input': io.BytesIO(),
                            'HTTP_USER_AGENT': user_agent, 'HTTP_IF_NONE_MATCH': etag},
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
        base = 'https://api.gentv.app/tv'
        game_apk_name = 'gameontv-v1.0.23-code24.apk'
        game_apk_size = 8_096_561
        # The catalogue publishes a pinned APK when the hosted file has the expected size.
        with (self.root / game_apk_name).open('wb') as output:
            output.truncate(game_apk_size)
        weather = next(e for e in extensions.catalog_entries(SHIPPED) if e['id'] == 'gen-weather')['apk']
        with (self.root / weather['file']).open('wb') as output:
            output.truncate(weather['size'])
        with (
            patch.multiple(extensions, ROOT=SHIPPED, RELEASES=self.root, MIRROR=self.root / 'mirror'),
            patch.object(app, 'BASE', base),
        ):
            status, _, body = call('/tv/extensions', user_agent='GenTV/3.7.33')
        self.assertEqual(status, '200 OK')
        result = json.loads(body)['extensions']
        self.assertEqual(len(result), 35)
        self.assertEqual(next(e for e in result if e['id'] == 'gen-weather')['apk']['minSdk'], 26)
        # The TV shows entries in this order: four fixed ones, then by downloads.
        self.assertEqual([e['package'] for e in result],
                         ['com.gentv.weather', 'com.dangbei.yungallery', 'com.xingxuan.tv', 'app.tvbee.send',
                          'com.earthpanda.qishuimusictv', 'com.github.tvbox.osc.jun', 'com.xx.blbl.backrt',
                          'com.earthpanda.hongguotv', 'org.smarttube.stable.backrt', 'com.example.lanterntv',
                          'me.zhanghai.android.files.backrt', 'com.ai.playtv', 'org.localsend.localsend_app',
                          'org.jellyfin.androidtv.backrt', 'org.schabi.newpipe', 'org.courville.nova.backrt',
                          'com.lagradost.cloudstream3.backrt', 'com.backrt.screencast.tv',
                          'com.earthpanda.hotview', 'com.fredrikburmester.streamyfin.backrt', 'com.oriontv',
                          'com.yexingyu.nuvio', 'com.backrt.gameontv', 'com.kuaishoutv.tv',
                          'com.earthpanda.newsnow', 'com.backrt.kidskart', 'com.amaze.filemanager',
                          'org.azahar_emu.azahar', 'com.limelight.noir', 'com.chinesepoetry.tv',
                          'org.supertuxkart.stk', 'com.earthpanda.acgtv', 'com.yexingyu.howtocook.tv',
                          'com.earthpanda.karaoketv', 'org.videolan.vlc.community'])
        self.assertEqual([e['id'] for e in result if e['source'] == 'official'],
                         ['gen-weather', 'game-on-tv', 'minikart-tv'])
        acgtv = next(e for e in result if e['id'] == 'acgtv')
        self.assertEqual((acgtv['source'], acgtv['category'], acgtv['versionName']),
                         ('community', 'entertainment', '0.1.1'))
        self.assertEqual(acgtv['repository']['fullName'], 'earthpanda/ACGTV')
        self.assertEqual([shot['url'].split('?')[0].rsplit('/', 1)[-1] for shot in acgtv['screenshots']], [
            'acgtv-gentv-home.webp',
            'acgtv-library.webp',
            'acgtv-detail.webp',
            'acgtv-comic-reader.webp',
            'acgtv-novel-reader.webp',
        ])
        howtocook = next(e for e in result if e['id'] == 'howtocook')
        self.assertEqual((howtocook['source'], howtocook['category'], howtocook['versionName']),
                         ('community', 'tools', '0.5.1'))
        self.assertEqual(howtocook['repository']['fullName'], 'earthpanda/programmer-cook-custom')
        self.assertEqual([shot['url'].split('?')[0].rsplit('/', 1)[-1] for shot in howtocook['screenshots']], [
            'howtocook-gentv-home.webp',
            'howtocook-home.webp',
            'howtocook-categories.webp',
            'howtocook-search.webp',
            'howtocook-search-result.webp',
        ])
        karaoke = next(e for e in result if e['id'] == 'karaoketv')
        self.assertEqual((karaoke['name'], karaoke['nameEn']), ('唱点', 'KaraokeTV'))
        self.assertEqual((karaoke['source'], karaoke['category'], karaoke['versionName']),
                         ('community', 'entertainment', '0.2.1'))
        self.assertEqual(karaoke['repository']['fullName'], 'earthpanda/KaraokeTV')
        self.assertEqual([shot['url'].split('?')[0].rsplit('/', 1)[-1] for shot in karaoke['screenshots']], [
            'karaoketv-gentv-home.webp',
            'karaoketv-sing.webp',
            'karaoketv-singers.webp',
            'karaoketv-charts.webp',
            'karaoketv-mv.webp',
        ])
        home, *app_shots = karaoke['screenshots']
        self.assertTrue(home['caption'].startswith('GenTV 首页'))
        self.assertTrue(home['captionEn'].startswith('GenTV Home'))
        for shot in app_shots:
            self.assertTrue(shot['caption'].startswith('应用内：'))
            self.assertTrue(shot['captionEn'].startswith('In the app:'))
        game_on_tv = next(e for e in result if e['id'] == 'game-on-tv')
        self.assertEqual(game_on_tv['versionName'], '1.0.23')
        game_apk = game_on_tv['apk']
        self.assertEqual(game_apk['versionName'], '1.0.23')
        self.assertEqual(game_apk['versionCode'], 24)
        self.assertEqual(game_apk['fileName'], game_apk_name)
        self.assertEqual(game_apk['size'], game_apk_size)
        self.assertEqual(game_apk['sha256'],
                         'd66b42751c3f0790a0cdc59fc594c40ae22fc0d9c8d7bebb030ecf9598df3aa2')
        self.assertEqual(game_apk['url'], f'{base}/releases/{game_apk_name}')
        self.assertRegex(game_on_tv['icon'],
                         r'^https://api\.gentv\.app/tv/extensions/gameontv-icon\.webp\?v=[0-9a-f]{16}$')
        shots = [shot['url'].split('?')[0].rsplit('/', 1)[-1] for shot in game_on_tv['screenshots']]
        self.assertEqual(shots, [
            'gameontv-gentv-home.webp',
            'gameontv-app-home.webp',
            'gameontv-app-detail.webp',
            'gameontv-app-remote.webp',
            'gameontv-app-gameplay-3d.webp',
            'gameontv-app-gameplay-puzzle.webp',
        ])
        self.assertEqual(len(next(e for e in result if e['id'] == 'lantern-tv')['screenshots']), 4)
        self.assertEqual(len(next(e for e in result if e['id'] == 'hongguo-tv')['screenshots']), 4)
        self.assertEqual(len(next(e for e in result if e['id'] == 'smarttube')['screenshots']), 5)
        self.assertEqual(len(next(e for e in result if e['id'] == 'cloudstream')['screenshots']), 5)
        self.assertEqual(len(next(e for e in result if e['id'] == 'bbll')['screenshots']), 5)
        self.assertEqual(len(next(e for e in result if e['id'] == 'materialfiles')['screenshots']), 5)
        self.assertEqual(len(next(e for e in result if e['id'] == 'jellyfin')['screenshots']), 5)
        self.assertEqual(len(next(e for e in result if e['id'] == 'nova')['screenshots']), 5)
        self.assertEqual(len(next(e for e in result if e['id'] == 'streamyfin')['screenshots']), 5)
        self.assertEqual(len(next(e for e in result if e['id'] == 'yun-gallery')['screenshots']), 3)
        for extension_id in ('newpipe', 'tvbox', 'localsend'):
            item = next(e for e in result if e['id'] == extension_id)
            self.assertEqual(len(item['screenshots']), 4)
            for shot in item['screenshots']:
                self.assertLessEqual((SHIPPED / shot['url'].split('/extensions/')[1].split('?')[0]).stat().st_size,
                                     2 * 1024 * 1024)
        for item in result:
            if item['id'] in ('lantern-tv', 'hongguo-tv', 'smarttube', 'cloudstream', 'bbll', 'materialfiles',
                              'jellyfin', 'nova', 'vlc'):
                for shot in item['screenshots']:
                    self.assertLess((SHIPPED / shot['url'].split('/extensions/')[1].split('?')[0]).stat().st_size,
                                    100_000)
        for item in result:
            self.assertTrue(item['screenshots'])
            for shot in item['screenshots']:
                self.assertRegex(shot['url'], r'^https://api\.gentv\.app/tv/extensions/[a-z0-9.-]+\.(?:jpg|png|webp)\?v=[0-9a-f]{16}$')

    def test_shipped_catalog_references_every_image(self):
        rows = extensions.catalog_entries(SHIPPED)
        referenced = {shot['file'] for row in rows for shot in row['screenshots']}
        referenced.update(row['icon'] for row in rows if 'icon' in row)
        images = {p.name for p in SHIPPED.iterdir() if p.suffix.lower() in extensions.IMAGE_TYPES}
        self.assertEqual(images, referenced)

    def test_howtocook_uses_the_reviewed_community_mirror(self):
        raw = next(row for row in extensions.catalog_entries(SHIPPED) if row['id'] == 'howtocook')
        identity = extensions.mirror_identity(raw)
        self.assertFalse(identity['pinned'])
        self.assertEqual(identity['package'], 'com.yexingyu.howtocook.tv')
        self.assertEqual(identity['certificate'], '07d651dfa63af6685b515fd1ac8a048a0d80b39d67328bfa03ed9d9696e62fc7')

        mirror = self.root / 'mirror'
        (mirror / 'apks').mkdir(parents=True)
        digest = 'a' * 64
        filename = f'gentv-ext-{digest}.apk'
        size = 40_858_582
        with (mirror / 'apks' / filename).open('wb') as output:
            output.truncate(size)
        extension_sync.write_snapshot(mirror, {'howtocook': {
            'identity': identity, 'apk': {
                'file': filename, 'versionName': 'v0.5.1', 'versionCode': 68, 'minSdk': 26, 'size': size, 'sha256': digest,
            },
        }})
        entries = extensions.manifest('https://x/tv', SHIPPED, self.root, mirror)['extensions']
        apk = next(e for e in entries if e['id'] == 'howtocook')['apk']
        self.assertEqual(apk['url'], f'https://x/tv/releases/{filename}')
        self.assertEqual(apk['signingCertificateSha256'], identity['certificate'])
        self.assertEqual((apk['versionCode'], apk['minSdk'], apk['size']), (68, 26, size))

    def test_karaoketv_uses_the_reviewed_community_mirror(self):
        raw = next(row for row in extensions.catalog_entries(SHIPPED) if row['id'] == 'karaoketv')
        self.write(raw)
        for shot in raw['screenshots']:
            shutil.copyfile(SHIPPED / shot['file'], self.root / shot['file'])
        mirror = self.root / 'mirror'
        repository = 'earthpanda/KaraokeTV'
        certificate = '07d651dfa63af6685b515fd1ac8a048a0d80b39d67328bfa03ed9d9696e62fc7'
        name = 'KaraokeTV-v0.2.1-universal.apk'
        size = 47_857_639
        digest = 'b' * 64

        def fetch(path, etag):
            if path == repository:
                return {'full_name': repository}, '"repo"'
            self.assertEqual(path, repository + '/releases/latest')
            return {'tag_name': 'v0.2.1', 'assets': [{
                'name': name, 'size': size, 'digest': 'sha256:' + digest,
                'browser_download_url': f'https://github.com/{repository}/releases/download/v0.2.1/{name}',
            }]}, '"release"'

        def download(asset, output):
            # Use a sparse file so the mirror can check the release size without a real APK.
            output.truncate(asset['size'])

        def verify(path, identity):
            self.assertEqual(path.stat().st_size, size)
            self.assertFalse(identity['pinned'])
            self.assertEqual(identity['package'], 'com.earthpanda.karaoketv')
            self.assertEqual(identity['certificate'], certificate)
            return 2, 26

        with (patch.object(extension_sync, 'DISK_RESERVE', 0),
              patch.object(extension_sync, 'extract_artwork', return_value=None)):
            result = extension_sync.sync(self.root, mirror, fetch, download, verify)
        self.assertEqual(result['failures'], {})
        self.assertEqual(result['mirrored'], ['karaoketv'])
        entries = extensions.manifest('https://x/tv', SHIPPED, self.root, mirror)['extensions']
        apk = next(e for e in entries if e['id'] == 'karaoketv')['apk']
        self.assertEqual(apk['url'], f'https://x/tv/releases/gentv-ext-{digest}.apk')
        self.assertEqual(apk['signingCertificateSha256'], certificate)
        self.assertEqual((apk['versionName'], apk['versionCode'], apk['minSdk'], apk['size']), ('v0.2.1', 2, 26, size))

    def test_minikart_tv_uses_home_and_game_screenshots_and_mirrored_apk_artwork(self):
        raw = next(row for row in extensions.catalog_entries(SHIPPED) if row['id'] == 'minikart-tv')
        self.assertNotIn('icon', raw)
        self.assertNotIn('apk', raw)
        identity = extensions.mirror_identity(raw)
        self.assertEqual(identity['upstream'], 'backrt/stk-code')
        self.assertEqual(identity['package'], 'com.backrt.kidskart')
        self.assertEqual(identity['certificate'], '90f7ea0d97e74f482ca8da15c0844e717d4cc4b74ce04b135be5c3020376a122')
        self.assertEqual(raw['versionName'], '1.5')

        mirror = self.root / 'mirror'
        (mirror / 'apks').mkdir(parents=True)
        (mirror / 'icons').mkdir()
        digest = 'a' * 64
        apk, icon = f'gentv-ext-{digest}.apk', f'gentv-ext-icon-{digest}.png'
        (mirror / 'apks' / apk).write_bytes(b'APK')
        (mirror / 'icons' / icon).write_bytes(b'PNG')
        extension_sync.write_snapshot(mirror, {'minikart-tv': {
            'identity': identity, 'icon': icon, 'apk': {
                'file': apk, 'versionName': '1.5', 'versionCode': 2, 'size': 3, 'sha256': digest, 'minSdk': 21,
            },
        }})

        base = 'https://x/tv'
        entries = extensions.manifest(base, SHIPPED, self.root, mirror)['extensions']
        kart = next(entry for entry in entries if entry['id'] == 'minikart-tv')
        self.assertEqual(kart['source'], 'official')
        self.assertEqual(kart['homeShows'], ['单人竞速', '故事模式', '游戏设置'])
        self.assertEqual(kart['homeShowsEn'], ['Single Race', 'Story Mode', 'Settings'])
        self.assertEqual(kart['apk']['url'], f'{base}/releases/{apk}')
        self.assertEqual(kart['apk']['signingCertificateSha256'], identity['certificate'])
        self.assertTrue(kart['icon'].startswith(f'{base}/extensions/{icon}?v='))

        filenames = ['minikart-tv-gentv-home.webp', 'minikart-tv-main-menu.webp', 'minikart-tv-kart-select.webp',
                     'minikart-tv-tracks.webp', 'minikart-tv-race.webp', 'minikart-tv-settings.webp']
        self.assertEqual([shot['file'] for shot in raw['screenshots']], filenames)
        self.assertEqual(len(kart['screenshots']), len(filenames))
        home_shot, *game_shots = kart['screenshots']
        self.assertTrue(home_shot['caption'].startswith('GenTV 桌面三卡：'))
        self.assertTrue(home_shot['captionEn'].startswith('GenTV Home three-card view:'))
        for shot in game_shots:
            self.assertTrue(shot['caption'].startswith('应用内：'))
            self.assertTrue(shot['captionEn'].startswith('In the app:'))
        for filename, shot in zip(filenames, kart['screenshots']):
            with self.subTest(filename=filename):
                self.assertTrue(shot['url'].startswith(f'{base}/extensions/{filename}?v='))
                with (SHIPPED / filename).open('rb') as image:
                    header = image.read(12)
                self.assertEqual((header[:4], header[8:]), (b'RIFF', b'WEBP'))
                self.assertLess((SHIPPED / filename).stat().st_size, extensions.MAX_IMAGE_BYTES)

    def test_catalogue_carries_the_presentation_tvs_no_longer_bundle(self):
        items = {e['id']: e for e in extensions.manifest('https://x/tv', SHIPPED, self.root, self.root / 'mirror',
                                                         user_agent='GenTV/3.7.38')['extensions']}
        self.assertEqual({e.get('category') for e in items.values()}, {None, *extensions.CATEGORIES})
        weather = items['gen-weather']
        self.assertEqual((weather['category'], weather['headline'], weather['headlineEn']),
                         ('tools', '出门前，看一眼天气', 'Before you head out'))
        self.assertTrue(weather['icon'].startswith('https://x/tv/extensions/gen-weather-cover.jpg?v='))
        self.assertIn('notice', items['qishui-music-tv'])
        self.assertEqual({i for i, e in items.items() if 'requirement' in e}, {'yun-gallery', 'localsend', 'tvbee-store'})
        # Released TVs draw their bundled star cover for the old ID; under this one they use the app's own banner.
        self.assertNotIn('xingxuan-tv', items)
        self.assertEqual(items['tvbee-store']['category'], 'tools')
        for field in ('description', 'descriptionEn', 'requirement', 'requirementEn'):
            self.assertIn('Android 6', items['tvbee-store'][field])
        self.assertEqual(items['tvbee-send']['versionName'], '1.2.3')
        self.assertNotIn('icon', next(r for r in extensions.catalog_entries(SHIPPED) if r['id'] == 'tvbee-store'))

    def test_presentation_fields_are_checked(self):
        pair = {'headline': '标题', 'headlineEn': 'Title', 'intro': '第一行\n第二行', 'introEn': 'Intro'}
        self.write(entry(**pair, category='tools', notice='提示', noticeEn='Note'))
        item = extensions.manifest('https://x/tv', self.root)['extensions'][0]
        self.assertEqual({k: item[k] for k in pair}, pair)
        self.assertEqual(item['notice'], '提示')
        self.assertNotIn('requirement', item)
        for bad in ({'category': 'games'}, {'category': None}, {'headline': '标题', 'headlineEn': 'Title'},
                    {'notice': '提示'}, {'noticeEn': 'Note'}, dict(pair, headline='长' * 41), dict(pair, introEn=' ')):
            with self.subTest(bad=bad):
                self.write(entry(**bad))
                self.assertEqual(extensions.manifest('https://x/tv', self.root)['extensions'], [])

    def test_screenshot_urls_follow_content(self):
        self.write(entry())
        first = extensions.manifest('https://x/tv/', self.root)['extensions'][0]['screenshots'][0]['url']
        self.assertTrue(first.startswith('https://x/tv/extensions/demo.jpg?v='))
        (self.root / 'demo.jpg').write_bytes(b'\xff\xd8changed')
        self.assertNotEqual(first, extensions.manifest('https://x/tv', self.root)['extensions'][0]['screenshots'][0]['url'])

    def test_new_community_listings_keep_pinned_signers_and_hosted_downloads(self):
        mirror = self.root / 'mirror'
        (mirror / 'apks').mkdir(parents=True)
        apk = 'gentv-ext-' + 'a' * 64 + '.apk'
        (mirror / 'apks' / apk).write_bytes(b'APK')
        ids = {'newpipe', 'tvbox', 'localsend'}
        snapshot = {row['id']: {'identity': extensions.mirror_identity(row),
                               'apk': {'file': apk, 'versionName': 'v1', 'versionCode': 1,
                                       'size': 3, 'sha256': 'a' * 64}}
                    for row in extensions.catalog_entries(SHIPPED) if row['id'] in ids}
        extension_sync.write_snapshot(mirror, snapshot)
        for agent in ('', 'GenTV/3.7.29', 'GenTV/3.7.30'):
            items = extensions.manifest('https://x/tv', SHIPPED, self.root, mirror,
                                         user_agent=agent)['extensions']
            for item in (e for e in items if e['id'] in ids):
                identity = snapshot[item['id']]['identity']
                self.assertEqual(item['repository']['fullName'], identity['upstream'])
                self.assertEqual(item['apk']['url'], 'https://x/tv/releases/' + apk)
                self.assertEqual(item['apk']['signingCertificateSha256'], identity['certificate'])

    def test_tvbee_store_mirrors_from_tvbee_store_repository(self):
        row = next(e for e in extensions.catalog_entries(SHIPPED) if e['id'] == 'tvbee-store')
        self.assertEqual(row['repository'], 'aitvbee/tvbee-store')
        self.assertEqual(row['versionName'], '1.7.1')
        mirror = self.root / 'mirror'
        (mirror / 'apks').mkdir(parents=True)
        apk = 'gentv-ext-' + 'b' * 64 + '.apk'
        (mirror / 'apks' / apk).write_bytes(b'apk')
        snapshot = {'tvbee-store': {'identity': extensions.mirror_identity(row),
                                    'repository': {'stars': 10, 'forks': 1},
                                    'apk': {'file': apk, 'versionName': 'v' + row['versionName'], 'versionCode': 9,
                                            'minSdk': 23, 'size': 3, 'sha256': 'b' * 64}}}
        extension_sync.write_snapshot(mirror, snapshot)
        with patch('urllib.request.urlopen', side_effect=AssertionError('API must not use the network')):
            items = extensions.manifest('https://x/tv', SHIPPED, self.root, mirror)['extensions']
        store = next(e for e in items if e['id'] == 'tvbee-store')
        self.assertEqual(store['repository']['fullName'], 'aitvbee/tvbee-store')
        self.assertEqual(store['apk']['url'], 'https://x/tv/releases/' + apk)
        self.assertEqual((store['apk']['versionCode'], store['apk']['minSdk']), (9, 23))
        self.assertEqual(store['apk']['signingCertificateSha256'], row['signingCertificateSha256'])

    def test_omnicast_serves_the_pinned_tv_apk_without_a_host_version_gate(self):
        base = 'https://api.gentv.app/tv'
        filename = 'omnicast-tv-v0.1.6-code7.apk'
        # The public catalogue checks the hosted file's size. Use a sparse fixture instead of shipping the APK.
        with (self.root / filename).open('wb') as output:
            output.truncate(20_011_419)

        for agent in ('', 'curl/8', 'GenTV/3.7.22', 'GenTV/3.7.32', 'GenTV/3.7.33', 'GenTV/3.8.0'):
            with self.subTest(agent=agent):
                items = extensions.manifest(base, SHIPPED, self.root, self.root / 'mirror',
                                            user_agent=agent)['extensions']
                omnicast = next((item for item in items if item['id'] == 'omnicast'), None)
                self.assertIsNotNone(omnicast)
                self.assertEqual(omnicast['package'], 'com.backrt.screencast.tv')
                self.assertNotIn('minHostVersion', omnicast)
                self.assertEqual(omnicast['repository']['url'], 'https://github.com/backrt/OmniCast-releases')
                self.assertEqual(omnicast['apk'], {
                    'url': f'{base}/releases/{filename}',
                    'fileName': filename,
                    'versionName': '0.1.6',
                    'versionCode': 7,
                    'size': 20_011_419,
                    'sha256': '2752953efbf8c6c19792c6feb68368ad3ed037a1970a3f9c1e79ca1345b603b1',
                    'signingCertificateSha256': '3227871d850a71f91f21c58c4c79cebb1a8b2a461c45ecdf769005ef6787847a',
                })
                shots = [shot['url'].split('?')[0].rsplit('/', 1)[-1] for shot in omnicast['screenshots']]
                self.assertEqual(shots, [
                    'omnicast-gentv-home.jpg',
                    'omnicast-app-home.png',
                    'omnicast-app-mirror.png',
                    'omnicast-app-settings.png',
                ])

    def test_vlc_lists_home_shortcuts_and_screenshots_without_a_hosted_apk(self):
        base = 'https://x/tv'
        items = extensions.manifest(base, SHIPPED, self.root, self.root / 'mirror')['extensions']
        vlc = next(item for item in items if item['id'] == 'vlc')
        self.assertEqual(vlc['package'], 'org.videolan.vlc.community')
        self.assertEqual((vlc['source'], vlc['category'], vlc['versionName']), ('community', 'home-media', '3.80.0'))
        self.assertEqual((vlc['name'], vlc['nameEn']), ('VLC 社区版', 'VLC Community'))
        self.assertEqual(vlc['repository']['fullName'], 'backrt/vlc-android')
        self.assertEqual(vlc['homeShows'], ['影视', '音乐专辑', '文件与 NAS'])
        self.assertEqual(vlc['homeShowsEn'], ['Movies & TV', 'Music Albums', 'Files & NAS'])
        self.assertNotIn('apk', vlc)
        self.assertTrue(vlc['icon'].startswith(f'{base}/extensions/vlc-cover.jpg?v='))
        self.assertEqual([shot['url'].split('?')[0].rsplit('/', 1)[-1] for shot in vlc['screenshots']], [
            'vlc-gentv-home.webp',
            'vlc-app-home-dark.webp',
            'vlc-app-home-light.webp',
            'vlc-app-player.webp',
            'vlc-app-panel.webp',
        ])
        home, *app_shots = vlc['screenshots']
        self.assertTrue(home['caption'].startswith('GenTV 首页：'))
        self.assertTrue(home['captionEn'].startswith('GenTV Home: '))
        for shot in app_shots:
            self.assertTrue(shot['caption'].startswith('应用内：'))
            self.assertTrue(shot['captionEn'].startswith('In the app: '))

    def test_vlc_serves_the_pinned_universal_arm_apk(self):
        base = 'https://x/tv'
        filename = 'vlc-v3.80.0-code13800206.apk'
        # Only the hosted file size is needed to build the download link.
        with (self.root / filename).open('wb') as output:
            output.truncate(128_405_574)
        items = extensions.manifest(base, SHIPPED, self.root, self.root / 'mirror')['extensions']
        vlc = next(item for item in items if item['id'] == 'vlc')
        self.assertEqual(vlc['apk'], {
            'url': f'{base}/releases/{filename}',
            'fileName': filename,
            'versionName': '3.80.0',
            'versionCode': 13800206,
            'minSdk': 23,
            'size': 128_405_574,
            'sha256': 'ed71eb93f6bdedd64ba72a26247ce79c181f271388b9303746113d0bdad57e02',
            'signingCertificateSha256': '3bc62d224421f87328e3bbd645c246f8111267ab840514dcd729a9fcb177f469',
        })

    def test_vlc_sync_refreshes_only_repository_metadata_despite_two_release_apks(self):
        raw = next(row for row in extensions.catalog_entries(SHIPPED) if row['id'] == 'vlc')
        repository = 'backrt/vlc-android'
        responses = {
            repository: {'full_name': repository, 'stargazers_count': 12},
            repository + '/releases/latest': {'tag_name': 'v3.80.0', 'assets': [
                {'name': 'vlc-armeabi-v7a.apk'}, {'name': 'vlc-arm64-v8a.apk'},
            ]},
        }
        fetch = MagicMock(side_effect=lambda path, etag: (responses[path], ''))
        download = MagicMock()
        mirror = self.root / 'mirror'
        with patch.object(extensions, 'catalog_entries', return_value=[raw]):
            result = extension_sync.sync(SHIPPED, mirror, fetch, download, releases=self.root)
        self.assertEqual(result['failures'], {})
        self.assertEqual(result['mirrored'], [])
        fetch.assert_called_once_with(repository, '')
        download.assert_not_called()
        item = extensions.read_snapshot(mirror)['vlc']
        self.assertTrue(item['identity']['pinned'])
        self.assertEqual(item['repository']['stars'], 12)
        self.assertNotIn('release', item)

    def test_qishui_listing_requires_the_first_music_capable_release(self):
        legacy = extensions.manifest('https://x/tv', SHIPPED, self.root,
                                      self.root / 'mirror')['extensions']
        self.assertNotIn('qishui-music-tv', [e['id'] for e in legacy])
        for version, visible in (('3.7.29', False), ('3.7.30', True), ('3.7.32', True)):
            with self.subTest(version=version):
                items = extensions.manifest('https://x/tv', SHIPPED, self.root,
                                             self.root / 'mirror', user_agent='GenTV/' + version)['extensions']
                music = [e for e in items if e['id'] == 'qishui-music-tv']
                self.assertEqual(bool(music), visible)
                self.assertEqual([e for e in items if e['id'] != 'qishui-music-tv'], legacy)
                self.assertEqual(len(items), len(legacy) + int(visible))
                if visible:
                    self.assertEqual(music[0]['package'], 'com.earthpanda.qishuimusictv')
                    self.assertEqual(music[0]['minHostVersion'], '3.7.30')
                    self.assertEqual(len(music[0]['screenshots']), 3)

    def test_minimum_host_version_filters_old_and_unknown_clients(self):
        self.write(entry(), entry(id='music', package='com.example.music', minHostVersion='3.7.30',
                                  repository='Owner/Music', signingCertificateSha256='b' * 64))
        for agent in ('', 'curl/8', 'GenTV/3.7.9', 'GenTV/3.7.29', 'GenTV/3.7.30-rc1',
                      'GenTV/3.7', 'GenTV/3.7.030', 'Other/9.0.0'):
            with self.subTest(agent=agent):
                result = extensions.manifest('https://x/tv', self.root, user_agent=agent)
                self.assertEqual([e['id'] for e in result['extensions']], ['demo'])
        for agent in ('GenTV/3.7.30', 'GenTV/3.7.100', 'GenTV/3.8.0', 'GenTV/4.0.0'):
            with self.subTest(agent=agent):
                result = extensions.manifest('https://x/tv', self.root, user_agent=agent)
                self.assertEqual([e['id'] for e in result['extensions']], ['demo', 'music'])
                self.assertEqual(result['extensions'][1]['minHostVersion'], '3.7.30')

    def test_invalid_minimum_host_version_never_turns_into_an_unrestricted_entry(self):
        for minimum in (None, True, 30730, '', '3.7', '3.7.30-debug', '3.7.030', '3.7.1000000', []):
            with self.subTest(minimum=minimum):
                self.write(entry(), entry(id='music', package='com.example.music', minHostVersion=minimum))
                result = extensions.manifest('https://x/tv', self.root, user_agent='GenTV/4.0.0')
                self.assertEqual([e['id'] for e in result['extensions']], ['demo'])

    def test_versioned_route_keeps_cache_validators_separate(self):
        self.write(entry(), entry(id='music', package='com.example.music', minHostVersion='3.7.30'))
        with patch.object(extensions, 'ROOT', self.root):
            old_status, old_headers, old = call('/tv/extensions', user_agent='GenTV/3.7.29')
            status, headers, new = call('/tv/extensions', user_agent='GenTV/3.7.30', etag=old_headers['ETag'])
            self.assertEqual((old_status, status), ('200 OK', '200 OK'))
            self.assertEqual(len(json.loads(old)['extensions']), 1)
            self.assertEqual(len(json.loads(new)['extensions']), 2)
            self.assertNotEqual(old_headers['ETag'], headers['ETag'])
            self.assertEqual(headers['Vary'], 'User-Agent')
            self.assertEqual(headers['Cache-Control'], 'private, max-age=600')
            self.assertEqual(call('/tv/extensions', user_agent='GenTV/3.7.29', etag=headers['ETag'])[0], '200 OK')
            status, cached_headers, body = call('/tv/extensions', user_agent='GenTV/3.7.30', etag=headers['ETag'])
            self.assertEqual((status, body), ('304 Not Modified', b''))
            self.assertEqual(cached_headers['Vary'], 'User-Agent')

    def test_english_falls_back_to_the_primary_text(self):
        self.write(entry())
        item = extensions.manifest('https://x/tv', self.root)['extensions'][0]
        self.assertEqual((item['nameEn'], item['summaryEn'], item['authorEn']), ('Demo', '一句话', '作者'))

    def assert_unavailable(self, path):
        for method in ('GET', 'HEAD'):
            status, headers, body = call(path, method)
            self.assertEqual((status, body), ('503 Service Unavailable', b''))
            self.assertEqual(headers['Cache-Control'], 'no-store')

    def test_one_asset_stat_failure_invalidates_manifest_and_summary(self):
        self.write(entry(), entry(id='other', package='com.example.other',
                                  screenshots=[{'file': 'other.jpg'}], signingCertificateSha256='a' * 64,
                                  apk={'file': 'other.apk', 'size': 3, 'sha256': 'f' * 64, 'versionCode': 1}))
        (self.root / 'other.jpg').write_bytes(b'jpg')
        (self.root / 'other.apk').write_bytes(b'apk')
        lstat = Path.lstat
        def read_info(path):
            if path == broken:
                raise PermissionError('asset unavailable')
            return lstat(path)

        with (patch.object(extensions, 'ROOT', self.root), patch.object(extensions, 'RELEASES', self.root),
              patch.object(app, 'MEDIA', self.root / 'media')):
            app.MEDIA.mkdir()
            self.assertEqual(json.loads(call('/tv/catalog-summary')[2])['extension_ids'], ['demo', 'other'])
            for broken in (self.root / 'other.jpg', self.root / 'other.apk'):
                with self.subTest(file=broken.name), patch.object(Path, 'lstat', read_info):
                    self.assert_unavailable('/tv/extensions')
                    self.assert_unavailable('/tv/catalog-summary')

    def test_one_unreadable_screenshot_or_icon_invalidates_manifest(self):
        (self.root / 'other.jpg').write_bytes(b'jpg')
        read_bytes = Path.read_bytes
        def read_asset(path):
            if path == self.root / 'other.jpg':
                raise OSError('asset I/O failure')
            return read_bytes(path)

        for field in ({'screenshots': [{'file': 'other.jpg'}]}, {'icon': 'other.jpg'}):
            self.write(entry(), entry(id='other', package='com.example.other', **field))
            with (self.subTest(field=field), patch.object(extensions, 'ROOT', self.root),
                  patch.object(Path, 'read_bytes', read_asset)):
                self.assert_unavailable('/tv/extensions')

    def test_optional_mirror_can_be_absent_but_io_failures_are_not_cached(self):
        self.write(entry())
        mirror = self.root / 'mirror'
        with patch.object(extensions, 'ROOT', self.root), patch.object(extensions, 'MIRROR', mirror):
            self.assertEqual(call('/tv/extensions')[0], '200 OK')
            mirror.mkdir()
            (mirror / 'index.json').mkdir()
            self.assert_unavailable('/tv/extensions')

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
        items = extensions.manifest('https://x/tv', SHIPPED, self.root, self.root / 'mirror',
                                    user_agent='GenTV/3.7.33')['extensions']
        for item in items:
            self.assertTrue(2 <= len(item['homeShows']) <= 3, item['id'])

    def test_invalid_entries_are_skipped_without_hiding_the_rest(self):
        self.write(entry(id='bad', package='com.example.bad', source='verified'),
                   entry(id='nofile', package='com.example.nofile', screenshots=[{'file': 'missing.jpg'}]),
                   entry(id='escape', package='com.example.escape', screenshots=[{'file': '../catalog.json'}]),
                   entry(id='noshots', package='com.example.noshots', screenshots=[]),
                   entry(),
                   entry(id='again', package='com.example.demo'))
        self.assertEqual([e['id'] for e in extensions.manifest('https://x/tv', self.root)['extensions']], ['demo'])

    def test_missing_or_damaged_catalogue_is_unavailable(self):
        with self.assertRaises(OSError):
            extensions.manifest('https://x/tv', self.root)
        (self.root / 'catalog.json').write_text('{', encoding='utf-8')
        with self.assertRaises(ValueError):
            extensions.manifest('https://x/tv', self.root)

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

    def test_pinned_min_sdk_is_backfilled_from_hosted_bytes(self):
        releases, mirror = self.root / 'releases', self.root / 'mirror'
        releases.mkdir()
        payload = b'APK!'
        file = releases / 'demo.apk'
        file.write_bytes(payload)
        apk = {'file': file.name, 'size': len(payload), 'sha256': hashlib.sha256(payload).hexdigest(),
               'versionCode': 3}
        self.write(entry(apk=apk, signingCertificateSha256='b' * 64))
        verify = MagicMock(return_value=(3, 29))
        fetch = MagicMock(side_effect=AssertionError('No GitHub requests for a pinned APK'))
        for _ in range(2):
            result = extension_sync.sync(self.root, mirror, fetch, verify=verify, releases=releases)
            self.assertEqual(result['failures'], {})
            self.assertEqual(extensions.manifest('https://x/tv', self.root, releases, mirror)['extensions'][0]
                             ['apk']['minSdk'], 29)
        verify.assert_called_once_with(file, {'package': 'com.example.demo', 'certificate': 'b' * 64})
        fetch.assert_not_called()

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

    def test_sync_publishes_only_verified_mirrors_and_retains_last_good_download(self):
        mirror = self.root / 'mirror'
        raw = entry(repository='Owner/Demo', signingCertificateSha256='d' * 64)
        self.write(raw)
        version = 2
        broken = False
        payload = b'APK v2'
        downloads = []
        now = 10000

        def fetch(path, etag):
            if path.endswith('/releases/latest'):
                return {'tag_name': f'v{version}', 'assets': [
                    {'name': 'demo.apk', 'size': len(payload), 'digest': 'sha256:' + hashlib.sha256(payload).hexdigest(),
                     'browser_download_url': f'https://github.com/Owner/Demo/releases/download/v{version}/demo.apk'}]}, f'"v{version}"'
            return {'full_name': 'Owner/Demo', 'description': 'Demo', 'stargazers_count': 5}, '"repo"'

        def download(asset, output):
            downloads.append(asset['url'])
            output.write(payload)

        def verify(path, identity):
            self.assertEqual(path.read_bytes(), payload)
            self.assertEqual(identity['certificate'], 'd' * 64)
            if broken:
                raise ValueError('signer changed')
            return version, 24 + version

        with patch.object(extension_sync, 'DISK_RESERVE', 0):
            first = extension_sync.sync(self.root, mirror, fetch, download, verify, clock=lambda: now)
            self.assertEqual(first['mirrored'], ['demo'])
            extension_sync.sync(self.root, mirror, fetch, download, verify, clock=lambda: now)
            self.assertEqual(len(downloads), 1)
            with patch('urllib.request.urlopen', side_effect=AssertionError('API must not use the network')):
                before = extensions.manifest('https://x/tv', self.root, mirror=mirror)['extensions'][0]
            self.assertEqual(before['repository']['stars'], 5)
            name = before['apk']['fileName']
            self.assertEqual(before['apk']['url'], 'https://x/tv/releases/' + name)
            self.assertEqual(before['apk']['minSdk'], 26)
            self.assertEqual((mirror / 'apks' / name).read_bytes(), payload)
            snapshot = extensions.read_snapshot(mirror)
            snapshot['demo']['apk'].pop('minSdk')
            extension_sync.write_snapshot(mirror, snapshot)
            self.assertEqual(extension_sync.sync(self.root, mirror, fetch, download, verify,
                                                clock=lambda: now)['requests'], 0)
            self.assertEqual(extensions.manifest('https://x/tv', self.root, mirror=mirror)['extensions'][0], before)
            self.assertEqual(len(downloads), 1)
            now += extension_sync.RELEASE_INTERVAL
            version, payload, broken = 3, b'APK v3', True
            self.assertIn('signer changed', extension_sync.sync(self.root, mirror, fetch, download, verify, clock=lambda: now)['failures']['demo:release'])
            self.assertEqual(extensions.manifest('https://x/tv', self.root, mirror=mirror)['extensions'][0], before)
            self.assertEqual(list((mirror / 'apks').iterdir()), [mirror / 'apks' / name])
            broken = False
            now += extension_sync.RETRY_INTERVAL
            extension_sync.sync(self.root, mirror, fetch, download, verify, clock=lambda: now)
            current = extensions.manifest('https://x/tv', self.root, mirror=mirror)['extensions'][0]
            self.assertEqual(current['apk']['versionCode'], 3)
            self.assertEqual(current['apk']['minSdk'], 27)
            self.assertTrue((mirror / 'apks' / name).is_file())
            self.write(dict(raw, signingCertificateSha256='e' * 64))
            self.assertNotIn('apk', extensions.manifest('https://x/tv', self.root, mirror=mirror)['extensions'][0])

    def test_github_requests_use_the_configured_token(self):
        response = MagicMock()
        response.__enter__.return_value = response
        response.read.return_value = b'{"ok":true}'
        response.headers = {'ETag': '"new"'}
        with patch.dict(extension_sync.os.environ, {'GENTV_GITHUB_TOKEN': 'catalog-token'}), \
                patch.object(extension_sync.urllib.request, 'build_opener') as build:
            build.return_value.open.return_value = response
            self.assertEqual(extension_sync.github_json('Owner/Demo', '"old"'), ({'ok': True}, '"new"'))
        request = build.return_value.open.call_args.args[0]
        self.assertEqual(request.get_header('Authorization'), 'Bearer catalog-token')
        self.assertEqual(request.get_header('User-agent'), extension_sync.USER_AGENT)
        self.assertEqual(request.get_header('If-none-match'), '"old"')

    def test_conditional_release_reuses_mirror_and_checks_repo_less_often(self):
        mirror = self.root / 'mirror'
        self.write(entry(repository='Owner/Demo', signingCertificateSha256='d' * 64))
        repo = {'full_name': 'Owner/Demo'}
        payload = b'APK'
        release = {'assets': [{'name': 'demo.apk', 'size': len(payload),
                              'digest': 'sha256:' + hashlib.sha256(payload).hexdigest(),
                              'browser_download_url': 'https://github.com/Owner/Demo/releases/download/v1/demo.apk'}]}
        fetch = MagicMock(side_effect=[(repo, '"repo"'), (release, '"r1"'), (None, '"r1"')])
        download = MagicMock(side_effect=lambda asset, output: output.write(payload))
        with patch.object(extension_sync, 'DISK_RESERVE', 0):
            extension_sync.sync(self.root, mirror, fetch, download, lambda *_: (1, 21), clock=lambda: 10000)
            original = extensions.read_snapshot(mirror)['demo']['apk']
            result = extension_sync.sync(self.root, mirror, fetch, download, lambda *_: (1, 21),
                                         clock=lambda: 10000 + extension_sync.RELEASE_INTERVAL)
        self.assertEqual(result['requests'], 1)
        fetch.assert_called_with('Owner/Demo/releases/latest', '"r1"')
        download.assert_called_once()
        self.assertEqual(extensions.read_snapshot(mirror)['demo']['apk'], original)

    def rejected_sync(self, download, verify, state):
        """Runs every due release check for a day and a half; state['payload'] is what upstream offers."""
        mirror = self.root / 'mirror'
        self.write(entry(repository='Owner/Demo', signingCertificateSha256=state['certificate']))

        def fetch(path, etag):
            if not path.endswith('/releases/latest'):
                return {'full_name': 'Owner/Demo'}, '"repo"'
            sha = hashlib.sha256(state['payload']).hexdigest()
            if etag == f'"{sha}"':
                return None, etag
            return {'assets': [{'name': 'demo.apk', 'size': len(state['payload']), 'digest': 'sha256:' + sha,
                                'browser_download_url': 'https://github.com/Owner/Demo/releases/download/v1/demo.apk'}]}, f'"{sha}"'

        with patch.object(extension_sync, 'DISK_RESERVE', 0):
            for _ in range(432):
                state['now'] += extension_sync.POLL_INTERVAL
                result = extension_sync.sync(self.root, mirror, fetch, download, verify, clock=lambda: state['now'])
        return result

    def test_rejected_apk_is_retried_three_times_then_left_until_replaced(self):
        state = {'payload': b'BAD', 'now': 10000, 'certificate': 'd' * 64}
        download = MagicMock(side_effect=lambda asset, output: output.write(state['payload']))

        def verify(path, identity):
            if path.read_bytes() == b'BAD' and identity['certificate'] == 'd' * 64:
                raise ValueError('signer changed')
            return 1, 21

        result = self.rejected_sync(download, verify, state)
        self.assertEqual(download.call_count, 1 + extension_sync.MAX_APK_RETRIES)
        self.assertEqual((result['rejected'], result['mirrored']), (['demo'], []))
        state['payload'] = b'GOOD'
        result = self.rejected_sync(download, verify, state)
        self.assertEqual(download.call_count, 2 + extension_sync.MAX_APK_RETRIES)
        self.assertEqual((result['rejected'], result['mirrored']), ([], ['demo']))
        state['payload'] = b'BAD'
        self.assertEqual(self.rejected_sync(download, verify, state)['rejected'], ['demo'])
        self.assertEqual(download.call_count, 3 + 2 * extension_sync.MAX_APK_RETRIES)
        state['certificate'] = 'e' * 64
        result = self.rejected_sync(download, verify, state)
        self.assertEqual((result['rejected'], result['mirrored']), ([], ['demo']), 'a reviewed certificate starts over')

    def test_transfer_errors_do_not_use_up_the_apk_retries(self):
        state = {'payload': b'APK', 'now': 10000, 'certificate': 'd' * 64}
        failures = [OSError('offline')] * 6

        def download(asset, output):
            if failures:
                raise failures.pop()
            output.write(state['payload'])

        result = self.rejected_sync(download, lambda *_: (1, 21), state)
        self.assertEqual((result['rejected'], result['mirrored']), ([], ['demo']))

    def test_rate_limit_pauses_all_jobs_across_runs(self):
        mirror = self.root / 'mirror'
        self.write(entry(repository='Owner/Demo', signingCertificateSha256='d' * 64),
                   entry(id='second', package='com.example.second', repository='Owner/Second',
                         signingCertificateSha256='d' * 64))
        limited = HTTPError('https://api.github.com/', 429, 'limited', {'Retry-After': '900'}, None)
        fetch = MagicMock(side_effect=limited)
        first = extension_sync.sync(self.root, mirror, fetch, clock=lambda: 10000)
        self.assertEqual(first['requests'], 1)
        self.assertEqual(first['pauseUntil'], 10900)
        second = extension_sync.sync(self.root, mirror, fetch, clock=lambda: 10600)
        self.assertEqual(second['requests'], 0)
        fetch.assert_called_once()
        third = extension_sync.sync(self.root, mirror, fetch, clock=lambda: 10900)
        self.assertEqual(third['requests'], 1)
        self.assertEqual(fetch.call_count, 2)

    def test_due_jobs_drain_in_batches_under_a_persistent_hourly_budget(self):
        mirror = self.root / 'mirror'
        pinned = {'file': 'demo.apk', 'size': 3, 'sha256': 'a' * 64, 'versionCode': 1}
        self.write(*(entry(id=f'demo-{i}', package=f'com.example.demo{i}', repository=f'Owner/Demo-{i}',
                           signingCertificateSha256='d' * 64, apk=pinned) for i in range(8)))
        fetch = MagicMock(side_effect=lambda path, etag: ({'full_name': path}, ''))
        with patch.object(extension_sync, 'MAX_REQUESTS_PER_HOUR', 6):
            first = extension_sync.sync(self.root, mirror, fetch, clock=lambda: 10000)
            second = extension_sync.sync(self.root, mirror, fetch, clock=lambda: 10001)
            self.assertEqual((first['requests'], second['requests']), (4, 2))
            self.assertEqual(extension_sync.sync(self.root, mirror, fetch, clock=lambda: 13599)['requests'], 0)
            last = extension_sync.sync(self.root, mirror, fetch, clock=lambda: 13601)
        self.assertEqual(last['requests'], 2)
        self.assertEqual(last['repositories'], 8)
        self.assertEqual(len({call.args[0] for call in fetch.call_args_list}), 8)

    def test_unavailable_upstream_leaves_reviewed_entry_visible(self):
        mirror = self.root / 'mirror'
        self.write(entry(repository='Owner/Demo', signingCertificateSha256='d' * 64))
        fetch = MagicMock(side_effect=OSError('offline'))
        extension_sync.sync(self.root, mirror, fetch)
        item = extensions.manifest('https://x/tv', self.root, mirror=mirror)['extensions'][0]
        self.assertEqual(item['repository'], {'url': 'https://github.com/Owner/Demo', 'fullName': 'Owner/Demo'})
        self.assertNotIn('apk', item)
        fetch.assert_called_once_with('Owner/Demo', '')

    def test_github_release_needs_one_apk_with_a_digest(self):
        apk = {'name': 'a.apk', 'size': 1, 'digest': 'sha256:' + 'c' * 64,
               'browser_download_url': 'https://github.com/Owner/Demo/releases/download/v1/a.apk'}
        for release in ({'assets': []}, {'assets': [apk, dict(apk, name='b.apk')]},
                        {'assets': [dict(apk, digest='')]}, {'prerelease': True, 'assets': [apk]},
                        {'assets': [dict(apk, browser_download_url='https://evil.example/a.apk')]}):
            with self.assertRaises(ValueError):
                extension_sync.release_asset('Owner/Demo', release)
        with self.assertRaises(ValueError):
            extension_sync.repository_metadata('Owner/Demo', {'full_name': 'Owner/Demo', 'archived': True})


if __name__ == '__main__':
    unittest.main()
