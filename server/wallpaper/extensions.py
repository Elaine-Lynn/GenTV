"""Gen Extensions catalogue: the reviewed GHCP 1 apps the TV's Gen Extensions page lists.

``extensions/catalog.json`` is the source of truth and ships with each deployment, so every listed
app is reviewed in Git. Screenshots sit next to it and are real captures of the app on a GenTV home
screen; ``manifest()`` turns their names into content-versioned URLs. Entries whose screenshots are
missing are left out rather than shown with stand-in art.

An entry can be installed from a pinned hosted APK or from a verified GitHub APK
mirrored by extension_sync.py. Request handling only reads local files.
"""
import hashlib
import json
import os
import re
import stat
from pathlib import Path
from urllib.parse import quote

ROOT = Path(os.environ.get('EXTENSIONS_DIR', Path(__file__).parent / 'extensions')).resolve()
MAX_CATALOG_BYTES = 256 * 1024
MAX_IMAGE_BYTES = 2 * 1024 * 1024
MAX_ENTRIES = 100
MAX_SCREENSHOTS = 6
MAX_HOME_SHOWS = 3
IMAGE_TYPES = {'.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp'}
FILE_NAME = re.compile(r'[a-z0-9][a-z0-9._-]{0,94}\.(?:jpg|jpeg|png|webp)')
ID = re.compile(r'[a-z0-9][a-z0-9-]{0,63}')
PACKAGE = re.compile(r'[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+')
SOURCES = ('official', 'community')
CATEGORIES = ('entertainment', 'home-media', 'tools')
TEXT_LIMITS = {'name': 40, 'summary': 120, 'description': 600, 'author': 60}
# Shown by TVs that keep no per-app text of their own. A headline and intro replace the name and summary on the
# preview; a requirement is shown until the app is installed, a notice always.
OPTIONAL_TEXT_LIMITS = {'headline': 40, 'intro': 120, 'requirement': 80, 'notice': 80}
STATE = Path(os.environ.get('GENTV_STATE_DIR', '/var/lib/gentv-tv'))
RELEASES = STATE / 'releases'
MIRROR = STATE / 'extension-mirror'
APK_NAME = re.compile(r'[a-z0-9][a-z0-9._-]{0,94}\.apk')
SHA256 = re.compile(r'[0-9a-f]{64}')
REPOSITORY = re.compile(r'[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}')
HOST_VERSION = re.compile(r'(0|[1-9][0-9]{0,5})\.(0|[1-9][0-9]{0,5})\.(0|[1-9][0-9]{0,5})')
MAX_APK_BYTES = 256 * 1024 * 1024
MIRROR_NAME = re.compile(r'gentv-ext-[a-f0-9]{64}\.apk')
MIRROR_ICON_NAME = re.compile(r'gentv-ext-icon-[a-f0-9]{64}\.(?:jpg|jpeg|png|webp)')


def read_snapshot(directory, name='index.json'):
    try:
        with (Path(directory) / name).open('rb') as file:
            data = file.read(MAX_CATALOG_BYTES + 1)
        if len(data) <= MAX_CATALOG_BYTES:
            snapshot = json.loads(data)
            if isinstance(snapshot, dict):
                return snapshot
    except (FileNotFoundError, ValueError, RecursionError):
        pass
    return {}


def valid_min_sdk(value):
    return type(value) is int and 1 <= value <= 10000


def mirror_identity(raw):
    repository = raw.get('repository')
    if not isinstance(repository, str) or not REPOSITORY.fullmatch(repository):
        raise ValueError('repository')
    return {'upstream': repository, 'package': raw['package'], 'certificate': _certificate(raw),
            'pinned': 'apk' in raw}


def _certificate(raw):
    value = raw.get('signingCertificateSha256') if isinstance(raw, dict) else None
    if not isinstance(value, str) or not SHA256.fullmatch(value):
        raise ValueError('signingCertificateSha256')
    return value


def _regular_size(file):
    """Skip absent or invalid assets, but let the API report storage outages."""
    try:
        info = file.lstat()
    except FileNotFoundError:
        return 0
    return info.st_size if stat.S_ISREG(info.st_mode) else 0


def _hosted_apk(raw, base, releases):
    """An APK GenTV serves itself, listed only while the pinned file is in the releases directory."""
    if not isinstance(raw, dict):
        raise ValueError('apk')
    name, size, sha = raw.get('file'), raw.get('size'), raw.get('sha256')
    version, code = raw.get('versionName', ''), raw.get('versionCode')
    if not isinstance(name, str) or not APK_NAME.fullmatch(name) or not isinstance(size, int) \
            or not 0 < size <= MAX_APK_BYTES or not isinstance(sha, str) or not SHA256.fullmatch(sha) \
            or not isinstance(version, str) or len(version) > 32 or not isinstance(code, int) or code <= 0:
        raise ValueError('apk')
    if _regular_size(Path(releases) / name) != size:
        return None
    apk = {'url': f'{base}/releases/{quote(name)}', 'fileName': name, 'size': size, 'sha256': sha,
           'versionName': version, 'versionCode': code}
    if valid_min_sdk(raw.get('minSdk')):
        apk['minSdk'] = raw['minSdk']
    return apk


def _valid_image(file):
    return file if 0 < _regular_size(file) <= MAX_IMAGE_BYTES else None


def image_file(name, root=None, mirror=None):
    """The screenshot or mirrored icon file for a public name, or None for anything that is not one."""
    base = Path(root or ROOT)
    if not FILE_NAME.fullmatch(name or ''):
        return None
    found = _valid_image(base / name)
    if found is not None:
        return found
    if MIRROR_ICON_NAME.fullmatch(name or ''):
        return _valid_image(Path(mirror or MIRROR) / 'icons' / name)
    return None


def content_type(name):
    return IMAGE_TYPES[Path(name).suffix.lower()]


def _text(entry, key, limit_key=None):
    value = entry.get(key)
    limit = {**TEXT_LIMITS, **OPTIONAL_TEXT_LIMITS}[limit_key or key]
    if not isinstance(value, str) or not value.strip() or len(value) > limit:
        raise ValueError(key)
    return value.strip()


def _entry(raw, base, root, releases, mirror, snapshot, *, ids_only=False):
    if not isinstance(raw, dict):
        raise ValueError('entry')
    entry_id, package = raw.get('id'), raw.get('package')
    if not isinstance(entry_id, str) or not ID.fullmatch(entry_id):
        raise ValueError('id')
    if not isinstance(package, str) or len(package) > 120 or not PACKAGE.fullmatch(package):
        raise ValueError('package')
    if raw.get('source') not in SOURCES:
        raise ValueError('source')
    result = {'id': entry_id, 'package': package, 'source': raw['source']}
    for key in TEXT_LIMITS:
        result[key] = _text(raw, key)
        result[key + 'En'] = _text(raw, key + 'En', key) if key + 'En' in raw else result[key]
    if 'category' in raw:
        if raw['category'] not in CATEGORIES:
            raise ValueError('category')
        result['category'] = raw['category']
    for key in OPTIONAL_TEXT_LIMITS:
        if key in raw or key + 'En' in raw:
            # Both languages are required, so no TV shows text in the wrong one.
            result[key], result[key + 'En'] = _text(raw, key), _text(raw, key + 'En', key)
    if ('headline' in result) != ('intro' in result):
        raise ValueError('headline and intro belong together')
    tags = raw.get('tags', [])
    if not isinstance(tags, list) or len(tags) > 6 or not all(isinstance(t, str) and 0 < len(t) <= 16 for t in tags):
        raise ValueError('tags')
    tags_en = raw.get('tagsEn', tags)
    if not isinstance(tags_en, list) or len(tags_en) != len(tags) \
            or not all(isinstance(t, str) and 0 < len(t) <= 24 for t in tags_en):
        raise ValueError('tagsEn')
    result['tags'], result['tagsEn'] = tags, tags_en
    # What the app shows on Home when its icon is focused: two or three short phrases for the TV's cards.
    shows = raw.get('homeShows', [])
    if not isinstance(shows, list) or len(shows) > MAX_HOME_SHOWS \
            or not all(isinstance(s, str) and 0 < len(s.strip()) <= 16 for s in shows):
        raise ValueError('homeShows')
    # No English phrases: other languages get none (the card shows its summary), never the Chinese ones.
    shows_en = raw.get('homeShowsEn')
    if shows_en is not None and (not isinstance(shows_en, list) or len(shows_en) != len(shows)
                                 or not all(isinstance(s, str) and 0 < len(s.strip()) <= 24 for s in shows_en)):
        raise ValueError('homeShowsEn')
    if shows:
        result['homeShows'] = [s.strip() for s in shows]
        if shows_en:
            result['homeShowsEn'] = [s.strip() for s in shows_en]
    version = raw.get('versionName', '')
    if not isinstance(version, str) or len(version) > 32:
        raise ValueError('versionName')
    if version:
        result['versionName'] = version
    shots = raw.get('screenshots')
    if not isinstance(shots, list) or not 0 < len(shots) <= MAX_SCREENSHOTS:
        raise ValueError('screenshots')
    result['screenshots'] = []
    for shot in shots:
        if not isinstance(shot, dict) or not isinstance(shot.get('file'), str):
            raise ValueError('screenshot')
        file = image_file(shot['file'], root)
        if file is None:
            raise ValueError('missing screenshot ' + shot['file'])
        caption = shot.get('caption', '')
        caption_en = shot.get('captionEn', caption)
        if not isinstance(caption, str) or not isinstance(caption_en, str) or len(caption) > 60 or len(caption_en) > 80:
            raise ValueError('caption')
        if not ids_only:
            version = hashlib.sha256(file.read_bytes()).hexdigest()[:16]
            result['screenshots'].append({'url': f'{base}/extensions/{quote(file.name)}?v={version}',
                                          'caption': caption, 'captionEn': caption_en})
    repository = raw.get('repository')
    if repository is not None:
        if not isinstance(repository, str) or not REPOSITORY.fullmatch(repository):
            raise ValueError('repository')
        result['repository'] = {'url': f'https://github.com/{repository}', 'fullName': repository}
    certificate = _certificate(raw) if 'apk' in raw or repository is not None else None
    apk = _hosted_apk(raw['apk'], base, releases) if 'apk' in raw else None
    if ids_only:
        return {'id': entry_id, 'package': package}

    icon_file = image_file(raw['icon'], root, mirror) if isinstance(raw.get('icon'), str) else None
    if icon_file is not None:
        icon_ver = hashlib.sha256(icon_file.read_bytes()).hexdigest()[:16]
        result['icon'] = f'{base}/extensions/{quote(icon_file.name)}?v={icon_ver}'
    if certificate is not None:
        if repository is not None:
            info = snapshot.get(entry_id)
            if isinstance(info, dict) and info.get('identity') == mirror_identity(raw):
                if isinstance(info.get('repository'), dict):
                    result['repository'].update(info['repository'])
                if 'icon' not in result and isinstance(info.get('icon'), str):
                    mirrored_icon = image_file(info['icon'], root, mirror)
                    if mirrored_icon is not None:
                        icon_ver = hashlib.sha256(mirrored_icon.read_bytes()).hexdigest()[:16]
                        result['icon'] = f'{base}/extensions/{quote(mirrored_icon.name)}?v={icon_ver}'
                if 'apk' not in raw:
                    cached = info.get('apk')
                    if isinstance(cached, dict) and MIRROR_NAME.fullmatch(str(cached.get('file', ''))):
                        apk = _hosted_apk(cached, base, mirror / 'apks')
                        if apk and cached.get('publishedAt'):
                            apk['publishedAt'] = cached['publishedAt']
        if apk:
            apk['signingCertificateSha256'] = certificate
            result['apk'] = apk
    return result


def _host_version(value):
    match = HOST_VERSION.fullmatch(value) if isinstance(value, str) else None
    if match is None:
        raise ValueError('host version')
    return tuple(int(part) for part in match.groups())


def catalog_entries(root):
    with (Path(root) / 'catalog.json').open('rb') as file:
        data = file.read(MAX_CATALOG_BYTES + 1)
    if len(data) > MAX_CATALOG_BYTES:
        raise ValueError('catalog too large')
    try:
        raw = json.loads(data)
    except RecursionError as error:
        raise ValueError('catalog nesting too deep') from error
    if not isinstance(raw, dict) or not isinstance(raw.get('extensions'), list):
        raise ValueError('extensions')
    return raw['extensions'][:MAX_ENTRIES]


def manifest(base, root=None, releases=None, mirror=None, user_agent=''):
    """The public catalogue; the deployed catalogue remains authoritative for visibility and signers."""
    return {'extensions': _visible_entries(base, root, releases, mirror, user_agent)}


def catalog_ids(user_agent):
    """Apply catalogue visibility rules without loading or hashing artwork or loading mirror metadata."""
    return [entry['id'] for entry in _visible_entries('', None, None, None, user_agent, ids_only=True)]


def _visible_entries(base, root, releases, mirror, user_agent, *, ids_only=False):
    root = Path(root or ROOT)
    releases = Path(releases or RELEASES)
    mirror = Path(mirror or MIRROR)
    # An unreadable catalogue must never look like a successful empty publication.
    entries = catalog_entries(root)
    snapshot = {} if ids_only else read_snapshot(mirror)
    pinned_sdks = {} if ids_only else read_snapshot(mirror, 'pinned-min-sdk.json')
    try:
        client = _host_version(user_agent[len('GenTV/'):]) if user_agent.startswith('GenTV/') else None
    except (ValueError, AttributeError):
        client = None
    result, seen = [], set()
    for item in entries:
        try:
            # Old TVs already send GenTV/<version>. Filter here before showing cached entries: older
            # clients cannot interpret a new compatibility field, even in an offline cache.
            minimum = item.get('minHostVersion') if isinstance(item, dict) and 'minHostVersion' in item else None
            if isinstance(item, dict) and 'minHostVersion' in item:
                required = _host_version(minimum)
                if client is None or client < required:
                    continue
            entry = _entry(item, base.rstrip('/'), root, releases, mirror, snapshot, ids_only=ids_only)
            if not ids_only:
                if 'apk' in item and 'apk' in entry:
                    apk = entry['apk']
                    sdk = pinned_sdks.get(apk['sha256'])
                    if valid_min_sdk(sdk):
                        apk['minSdk'] = sdk
                if minimum is not None:
                    entry['minHostVersion'] = minimum
        except ValueError:
            continue
        if entry['id'] in seen or entry['package'] in seen:
            continue
        seen.update((entry['id'], entry['package']))
        result.append(entry)
    return result
