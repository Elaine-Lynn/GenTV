"""GenTV TV API: read-only wallpaper/releases, anonymous aggregate session counters and share codes."""
from contextlib import closing
import mobile
import analytics
import location
import app_icons
import extensions
import share_codes
from rate_limit import limited
import hashlib
import json
import mimetypes
import os
import re
import sqlite3
import stat
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import quote, parse_qs

MEDIA = Path(os.environ.get('WALLPAPER_DIR', Path(__file__).parent / 'media')).resolve()
BASE = os.environ.get('PUBLIC_BASE_URL', 'https://api.gentv.app/tv').rstrip('/')
STATE = Path(os.environ.get('GENTV_STATE_DIR', '/var/lib/gentv-tv'))
MAX_TV_UPDATE_BYTES = 65536

# Recover files from a stopped worker even before the next analytics upload.
analytics.recover_spool(STATE)


def held_release(agent):
    """The update offer paused for this TV version: its own release manifest from update-hold.json, else None.

    update-hold.json maps a versionName to that version's own release manifest. A held TV then finds no newer
    version, so it neither opens its update page nor offers anything. Used when a version's update page crashes
    (December 2026: Resources.NotFoundException in UiFont.get from 3.7.27's offer onward). Delete the file to resume.
    """
    match = re.fullmatch(r'GenTV/([0-9]+\.[0-9]+\.[0-9]+)', agent)
    if not match: return None
    try:
        held = json.loads((STATE / 'update-hold.json').read_text()).get(match[1])
    except (OSError, ValueError, AttributeError):
        return None
    return held if isinstance(held, dict) and held.get('versionName') == match[1] else None


# TV builds before FIXED_TV_VERSION cannot take an in-app update on older Android: on Android 5.0 and older their
# update page crashes (the bundled font's XML loses its attributes there) and Home reopens it in a loop; below
# Android 7.0 the system installer cannot open the content:// APK they hand over.
FIXED_TV_VERSION = (3, 7, 28)
OLD_TV_MIN_SDK = 24


def sdk_floor(agent, release):
    """The release with minSdk raised to OLD_TV_MIN_SDK for a TV build older than FIXED_TV_VERSION.

    The server cannot see a TV's Android version (the User-Agent names only the build), but every build checks the
    manifest's minSdk on the device and skips a release above its own Android without opening the update page.
    Older builds therefore update on Android 7.0+ only; FIXED_TV_VERSION and later read the manifest as published.
    The static GitHub backup manifest carries OLD_TV_MIN_SDK for everyone (tools/tv_update_backup.py).
    """
    match = re.fullmatch(r'GenTV/([0-9]+)\.([0-9]+)\.([0-9]+)', agent)
    if not match or tuple(int(part) for part in match.groups()) >= FIXED_TV_VERSION: return release
    declared = release.get('minSdk') if isinstance(release, dict) else None
    if type(declared) is not int or declared >= OLD_TV_MIN_SDK: return release   # no minSdk reads as 26 on a TV
    return dict(release, minSdk=OLD_TV_MIN_SDK)
ALLOWED = {'.jpg', '.jpeg', '.png', '.webp'}
MAX_BYTES = 8 * 1024 * 1024
MAX_VIDEO_BYTES = 100 * 1024 * 1024
WALLPAPER_TITLES = {
    'alpine-lake': ('高山湖泊', 'Alpine lake'),
    'autumn': ('秋日', 'Autumn'),
    'coast': ('海岸', 'Coast'),
    'desert': ('沙漠', 'Desert'),
    'forest': ('森林', 'Forest'),
    'milky-way': ('银河', 'Milky Way'),
    'winter': ('冬日', 'Winter'),
}

def wallpaper_titles(path):
    return WALLPAPER_TITLES.get(path.stem, (path.stem, path.stem))

PREVIEW_SUFFIX = '-preview'

def images():
    """Every servable image, gallery previews included."""
    try:
        files = sorted(MEDIA.iterdir())
    except OSError:
        return []
    result = []
    for path in files:
        if path.name.startswith('.') or path.suffix.lower() not in ALLOWED:
            continue
        try:
            info = path.lstat()
        except OSError:
            continue
        if stat.S_ISREG(info.st_mode) and 0 < info.st_size <= MAX_BYTES:
            result.append(path)
    return result

def pictures(available=None):
    """Wallpapers proper: previews (``<name>-preview.jpg``) are served but never listed as wallpapers."""
    return [p for p in (images() if available is None else available)
            if not p.stem.endswith(PREVIEW_SUFFIX)][:100]

def preview_name(picture, available):
    """The pre-rendered 640x360 preview made by tools/make_wallpaper_previews.py, or the picture itself."""
    candidate = MEDIA / (picture.stem + PREVIEW_SUFFIX + '.jpg')
    return candidate.name if candidate in available else picture.name

def content_version(path):
    # Timestamp metadata can collide on Linux: always derive the public version from bytes.
    with path.open('rb') as source:
        data = source.read(MAX_BYTES + 1)
    if not 0 < len(data) <= MAX_BYTES:
        raise ValueError('Invalid wallpaper size')
    return hashlib.sha256(data).hexdigest()

CAT_VIDEO = 'catWallpaperLoop1080p.mp4'
CAT_PREVIEW = 'catWallpaperLoop1080p-preview.jpg'
AROWANA_VIDEO_LEGACY = 'arowanaWallpaperLoop1080p.mp4'
AROWANA_PREVIEW_LEGACY = 'arowanaWallpaperLoop1080p-preview.jpg'
AROWANA_VIDEO_PREVIOUS = 'arowanaWallpaperLoop1080p-v2.mp4'
AROWANA_PREVIEW_PREVIOUS = 'arowanaWallpaperLoop1080p-v2-preview.jpg'
AROWANA_VIDEO = 'arowanaWallpaperLoop1080p-v3.mp4'
AROWANA_PREVIEW = 'arowanaWallpaperLoop1080p-v3-preview.jpg'
DEFAULT_IMAGE = 'gentv-default.jpg'
# Optional media is published separately from source deployments. Keep a card hidden
# until both the video and its still preview are present in the public media directory.
EXTRA_VIDEOS = (
    ('pets', 'pet-sunlit-cat', '午后橘猫', 'Sunlit cat', 'pet-sunlit-cat.mp4'),
    ('pets', 'pet-halloween-cat', '万圣夜小猫', 'Halloween kitten', 'pet-halloween-cat.mp4'),
    ('pets', 'pet-tea-bear', '茶会小熊', 'Tea-time teddy', 'pet-tea-bear.mp4'),
    ('pets', 'pet-rainbow-ducks', '彩虹小鸭', 'Rainbow ducklings', 'pet-rainbow-ducks.mp4'),
    ('pets', 'pet-bichon', '宠物比熊', 'Bichon puppy', 'pet-bichon.mp4'),
    ('nature', 'nature-sunlit-leaves', '绿叶光影', 'Sunlit leaves', 'nature-sunlit-leaves.mp4'),
    ('nature', 'nature-alpine-lake', '山间湖泊', 'Mountain lake', 'nature-alpine-lake.mp4'),
    ('nature', 'nature-sea', '海岸', 'Coast', 'nature-coast.mp4'),
    ('nature', 'nature-forest', '晴日草甸', 'Sunny meadow', 'nature-forest-meadow.mp4'),
    ('nature', 'nature-mountain', '晴空雪岭', 'Snowy mountains', 'nature-snow-mountain.mp4'),
    ('nature', 'nature-sunflower', '向日葵', 'Sunflowers', 'nature-sunflower.mp4'),
    ('nature', 'nature-sky-stream', '天空溪流', 'Sky and stream', 'nature-sky-stream.mp4'),
    ('nature', 'nature-aurora-night', '星夜极光', 'Aurora night', 'nature-aurora-night.mp4'),
    ('nature', 'nature-clear-sky-riverside', '晴空河畔', 'Clear sky riverside', 'nature-clear-sky-riverside.mp4'),
    ('dreamy', 'dreamy-sakura-girl', '樱花幻梦', 'Sakura dream', 'dreamy-sakura-girl.mp4'),
    ('dreamy', 'dreamy-afternoon-girl', '午后时光', 'Afternoon reverie', 'dreamy-afternoon-girl.mp4'),
    ('dreamy', 'dreamy-purple-girl', '紫夜少女', 'Violet night', 'dreamy-purple-girl.mp4'),
    ('dreamy', 'dreamy-underwater-girl', '水下幻梦', 'Underwater dream', 'dreamy-underwater-girl.mp4'),
    ('dreamy', 'dreamy-profile-art', '侧脸艺术', 'Profile art', 'dreamy-profile-art.mp4'),
    ('dreamy', 'dreamy-ancient-light', '光点古风', 'Ancient lights', 'dreamy-ancient-light.mp4'),
    ('dreamy', 'dreamy-cute-foxtail', '可爱狐尾', 'Cute fox tail', 'dreamy-cute-foxtail.mp4'),
    ('dreamy', 'dreamy-blue-flower-sea', '蓝色花海', 'Blue flower sea', 'dreamy-blue-flower-sea.mp4'),
)

def video_preview(name):
    return name[:-4] + '-preview.jpg'

def available_video(name):
    video, preview = MEDIA / name, MEDIA / video_preview(name)
    try:
        return (video.is_file() and not video.is_symlink() and preview.is_file()
                and not preview.is_symlink() and 0 < video.stat().st_size <= MAX_VIDEO_BYTES
                and 0 < preview.stat().st_size <= MAX_BYTES)
    except OSError:
        return False

VIDEOS = {CAT_VIDEO, AROWANA_VIDEO, AROWANA_VIDEO_PREVIOUS,
          AROWANA_VIDEO_LEGACY} | {entry[4] for entry in EXTRA_VIDEOS}
RESERVED_IMAGES = {DEFAULT_IMAGE, CAT_PREVIEW, AROWANA_PREVIEW,
                   AROWANA_PREVIEW_PREVIOUS, AROWANA_PREVIEW_LEGACY} | {
    video_preview(entry[4]) for entry in EXTRA_VIDEOS}

def gallery_pictures(available):
    # Leave one of the 24 still slots for the default wallpaper.
    return [p for p in pictures(available) if p.name not in RESERVED_IMAGES][:23]

def arowana_video():
    return next((name for name in (AROWANA_VIDEO, AROWANA_VIDEO_PREVIOUS, AROWANA_VIDEO_LEGACY)
                 if available_video(name)), None)

def deployed_extra_videos():
    return [entry for entry in EXTRA_VIDEOS if available_video(entry[4])]

def catalog_summary(user_agent):
    available = images()
    wallpaper_ids = ['image-' + picture.name for picture in gallery_pictures(available)]
    if (MEDIA / DEFAULT_IMAGE) in available:
        wallpaper_ids.append('default')
    if available_video(CAT_VIDEO):
        wallpaper_ids.append('cat-loop')
    if arowana_video():
        wallpaper_ids.append('arowana-loop')
    wallpaper_ids.extend(entry[1] for entry in deployed_extra_videos())
    wallpaper_ids = sorted(set(wallpaper_ids))
    extension_ids = extensions.catalog_ids(user_agent)
    return {'wallpaper_ids': wallpaper_ids, 'wallpaper_count': len(wallpaper_ids),
            'extension_ids': extension_ids, 'extension_count': len(extension_ids)}

def catalog():
    def item(id, title, en, kind, **extra):
        return dict(id=id, title=title, titleEn=en, kind=kind, **extra)

    def group(id, title, en, items):
        return dict(id=id, title=title, titleEn=en, items=items)

    def asset(name):
        return f'wallpapers/{quote(name)}'

    extras = {}
    for group_id, video_id, title, title_en, name in deployed_extra_videos():
        extras.setdefault(group_id, []).append(item(video_id, title, title_en, 'video',
                                                    path=asset(name), preview=asset(video_preview(name))))

    arowana_name = arowana_video() or AROWANA_VIDEO_LEGACY

    images_in_order = images()
    available = set(images_in_order)
    stills = [item('default', '默认壁纸', 'Default wallpaper', 'image',
                   path=asset(DEFAULT_IMAGE), preview=asset(preview_name(MEDIA / DEFAULT_IMAGE, available)))]
    for picture in gallery_pictures(images_in_order):
        title, title_en = wallpaper_titles(picture)
        stills.append(item('image-' + picture.name, title, title_en, 'image',
                           path=asset(picture.name), preview=asset(preview_name(picture, available))))
    return {'categories': [
        group('pets', '萌宠', 'Pets', [
            item('cat-loop', '小猫', 'Kitten', 'video', path=asset(CAT_VIDEO),
                 preview=asset(CAT_PREVIEW)),
            item('arowana-loop', '金龙鱼', 'Arowana', 'video', path=asset(arowana_name),
                 preview=asset(video_preview(arowana_name))),
            *extras.get('pets', [])]),
        # Categories list only wallpapers that are deployed; never "coming soon" stand-ins.
        group('nature', '自然', 'Nature', extras.get('nature', [])),
        group('dreamy', '唯美', 'Dreamy', extras.get('dreamy', [])),
        group('images', '图片', 'Pictures', stills),
        group('shuffle', '随机', 'Shuffle', [
            item('shuffle-all', '全部随机', 'Shuffle all', 'shuffle', scope='all'),
            item('shuffle-pets', '随机播放萌宠', 'Shuffle pets', 'shuffle', scope='pets'),
            item('shuffle-nature', '随机播放自然', 'Shuffle nature', 'shuffle', scope='nature'),
            item('shuffle-dreamy', '随机播放唯美', 'Shuffle dreamy', 'shuffle', scope='dreamy'),
            item('shuffle-images', '随机播放图片', 'Shuffle pictures', 'shuffle', scope='images')]),
    ]}

def app(environ, start_response):
    method = environ.get('REQUEST_METHOD', 'GET')
    path = environ.get('PATH_INFO', '/')
    try:
        path = path.encode('latin-1').decode('utf-8')
    except (UnicodeEncodeError, UnicodeDecodeError):
        pass
    if path == '/tv/share-codes' or path.startswith('/tv/share-codes/'):
        return share_codes.handle(environ, start_response, STATE)
    if path == '/tv/analytics':
        return mobile.handle_analytics(environ,start_response,STATE)
    if path in ('/tv/events','/tv/feedback'):
        return mobile.handle(environ,start_response,STATE)
    if path == '/tv/location':
        if method != 'GET':
            start_response('405 Method Not Allowed', [('Allow', 'GET'), ('Content-Length', '0')]); return []
        if limited('location', environ):
            start_response('429 Too Many Requests', [('Retry-After', '60'), ('Content-Length', '0')]); return []
        return location.handle(environ, start_response)
    if path == '/tv/stats':
        if method != 'POST':
            start_response('405 Method Not Allowed', [('Allow', 'POST'), ('Content-Length', '0')]); return []
        if limited('stats',environ):
            start_response('429 Too Many Requests', [('Retry-After','60'),('Content-Length','0')]); return []
        try:
            length = int(environ.get('CONTENT_LENGTH', '0'))
            if not 0 < length <= 1024: raise ValueError()
            event = json.loads(environ['wsgi.input'].read(length))
            if set(event) != {'event', 'versionCode', 'foregroundSeconds'} or event['event'] != 'session': raise ValueError()
            version, seconds = event['versionCode'], event['foregroundSeconds']
            if type(version) is not int or not 1 <= version <= 1000000 or type(seconds) is not int or not 0 <= seconds <= 86400: raise ValueError()
        except (ValueError, KeyError, TypeError):
            start_response('400 Bad Request', [('Content-Length', '0')]); return []
        try:
            STATE.mkdir(parents=True, exist_ok=True)
            with closing(sqlite3.connect(STATE / 'stats.sqlite3', timeout=5)) as db, db:
                db.execute('CREATE TABLE IF NOT EXISTS daily(day TEXT, version INTEGER, sessions INTEGER, seconds INTEGER, PRIMARY KEY(day,version))')
                db.execute('INSERT INTO daily VALUES(?,?,1,?) ON CONFLICT(day,version) DO UPDATE SET sessions=sessions+1,seconds=seconds+excluded.seconds',
                           (datetime.now(timezone.utc).strftime('%Y-%m-%d'), version, seconds))
            start_response('204 No Content', [('Cache-Control', 'no-store'), ('Content-Length', '0')]); return []
        except (OSError, sqlite3.Error):
            start_response('503 Service Unavailable', [('Content-Length', '0')]); return []
    if method not in ('GET', 'HEAD'):

        start_response('405 Method Not Allowed', [('Allow', 'GET, HEAD'), ('Content-Length', '0')]); return []
    if path == '/tv/update':
        platform = parse_qs(environ.get('QUERY_STRING', '')).get('platform', ['mobile'])
        manifest = STATE / ('update.json' if platform == ['tv'] else 'update-mobile.json')
        # Previously distributed TV builds used a debug certificate. Keep their compatible
        # channel immutable; an Android certificate change requires a deliberate reinstall.
        if platform == ['tv'] and re.fullmatch(r'GenTV/3\.(?:[0-6])(?:\.[0-9]+)?',environ.get('HTTP_USER_AGENT','')):
            legacy=STATE/'update-legacy.json'
            if legacy.is_file(): manifest=legacy
        try:
            release = json.loads(manifest.read_text())
        except (OSError, ValueError):
            start_response('503 Service Unavailable', [('Content-Length', '0'), ('Cache-Control', 'no-store')]); return []
        if platform == ['tv']:
            agent = environ.get('HTTP_USER_AGENT', '')
            release = held_release(agent) or sdk_floor(agent, release)
        body = json.dumps(release, separators=(',', ':')).encode()
        if platform == ['tv'] and len(body) > MAX_TV_UPDATE_BYTES and isinstance(release, dict) and 'releaseNotes' in release:
            del release['releaseNotes']
            body = json.dumps(release, separators=(',', ':')).encode()
        kind = 'application/json; charset=utf-8'; cache = 'no-cache'
    elif path == '/tv/catalog-summary':
        body = json.dumps(catalog_summary(environ.get('HTTP_USER_AGENT', '')),
                          ensure_ascii=False, separators=(',', ':')).encode()
        kind = 'application/json; charset=utf-8'; cache = 'private, max-age=600'
    elif path == '/tv/wallpaper':
        if parse_qs(environ.get('QUERY_STRING', '')).get('view') == ['catalog']:
            payload = json.dumps(catalog(), ensure_ascii=False).encode()
            start_response('200 OK', [('Content-Type', 'application/json; charset=utf-8'),
                                      ('Cache-Control', 'no-cache'),
                                      ('Content-Length', str(len(payload)))])
            return [] if method == 'HEAD' else [payload]
        items = []
        for p in pictures():
            try:
                if p.name in RESERVED_IMAGES:
                    continue
                version = content_version(p)
            except (OSError, ValueError):
                continue
            items.append({'id': version, 'title': wallpaper_titles(p)[0],
                          'url': f'{BASE}/wallpapers/{quote(p.name)}?v={version}'})
        body = json.dumps({'wallpapers': items, 'intervalSeconds': 120}, ensure_ascii=False, separators=(',', ':')).encode()
        kind = 'application/json; charset=utf-8'; cache = 'public, max-age=60'
    elif path == '/tv/app-icons':
        # Tile artwork mirrored by app_icons.py; clients never contact the upstream source.
        body = json.dumps(app_icons.manifest(BASE, STATE), ensure_ascii=False, separators=(',', ':')).encode()
        kind = 'application/json; charset=utf-8'; cache = 'public, max-age=3600'
    elif path == '/tv/extensions':
        # Reviewed Gen Extensions catalogue; screenshot URLs carry their content version.
        body = json.dumps(extensions.manifest(BASE, user_agent=environ.get('HTTP_USER_AGENT', '')),
                          ensure_ascii=False, separators=(',', ':')).encode()
        kind = 'application/json; charset=utf-8'; cache = 'private, max-age=600'
    elif path.startswith('/tv/extensions/'):
        name = path[len('/tv/extensions/'):]
        file = extensions.image_file(name)
        try:
            body = file.read_bytes() if file else b''
        except OSError:
            body = b''
        if not 0 < len(body) <= extensions.MAX_IMAGE_BYTES:
            start_response('404 Not Found', [('Content-Length', '0')]); return []
        kind = extensions.content_type(name); cache = 'public, max-age=86400'
    elif path.startswith('/tv/app-icons/'):
        name = path[len('/tv/app-icons/'):]
        file = app_icons.image_file(name, STATE)
        try:
            body = file.read_bytes() if file else b''
        except OSError:
            body = b''
        if not 0 < len(body) <= app_icons.MAX_IMAGE_BYTES:
            start_response('404 Not Found', [('Content-Length', '0')]); return []
        # File names are content hashes, so a URL never changes meaning.
        kind = app_icons.content_type(name); cache = 'public, max-age=31536000, immutable'
    elif path.startswith('/tv/wallpapers/'):
        name = path[len('/tv/wallpapers/'):]
        # WSGI already decodes PATH_INFO. Accept one filename only; never follow links.
        file = MEDIA / name
        is_video = name in VIDEOS and file.is_file() and not file.is_symlink()
        if '/' in name or '\\' in name or (file not in images() and not is_video):
            start_response('404 Not Found', [('Content-Length', '0')]); return []
        limit = MAX_VIDEO_BYTES if is_video else MAX_BYTES
        try:
            if file.stat().st_size > limit:
                start_response('404 Not Found', [('Content-Length', '0')]); return []
            body = file.read_bytes()
        except OSError:
            start_response('404 Not Found', [('Content-Length', '0')]); return []
        if len(body) > limit:
            start_response('404 Not Found', [('Content-Length', '0')]); return []
        kind = mimetypes.guess_type(name)[0] or 'application/octet-stream'; cache = 'public, max-age=86400'
    else:
        start_response('404 Not Found', [('Content-Length', '0')]); return []
    etag = '"' + hashlib.sha256(body).hexdigest() + '"'
    headers = [('Content-Type', kind), ('Cache-Control', cache), ('ETag', etag), ('X-Content-Type-Options', 'nosniff')]
    if path in ('/tv/extensions', '/tv/catalog-summary'):
        headers.append(('Vary', 'User-Agent'))
    if environ.get('HTTP_IF_NONE_MATCH') == etag:
        start_response('304 Not Modified', headers); return []
    start_response('200 OK', headers + [('Content-Length', str(len(body)))])
    return [] if method == 'HEAD' else [body]

if __name__ == '__main__':
    from socketserver import ThreadingMixIn
    from wsgiref.simple_server import WSGIServer, make_server
    class Server(ThreadingMixIn, WSGIServer):
        daemon_threads = True
    with make_server('127.0.0.1', int(os.environ.get('PORT', '18765')), app, server_class=Server) as httpd:
        httpd.serve_forever()
