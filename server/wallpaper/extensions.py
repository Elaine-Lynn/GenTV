"""Gen Extensions catalogue: the reviewed GHCP 1 apps the TV's Gen Extensions page lists.

``extensions/catalog.json`` is the source of truth and ships with each deployment, so every listed
app is reviewed in Git. Screenshots sit next to it and are real captures of the app on a GenTV home
screen; ``manifest()`` turns their names into content-versioned URLs. Entries whose screenshots are
missing are left out rather than shown with stand-in art.

An entry can be installed from the TV when it names an APK and the signing certificate that APK must carry:
``apk`` for a file GenTV hosts under ``/tv/releases/`` (pinned size and SHA-256, listed only while the file is
there), or ``repository`` for a community app published on GitHub, whose newest release supplies the APK and
whose public repository facts are shown next to it. GitHub answers are cached in memory and in the state
directory, so a restarted worker reuses them and GitHub is asked at most once per ``GITHUB_TTL`` for each repository,
however many TVs open the page. ``GENTV_GITHUB_TOKEN`` (a token with no permissions, read from the service's
environment) lifts GitHub's limit for anonymous callers. While GitHub cannot be read the entry keeps the last good
answer, or shows its repository address but offers no download.
"""
import hashlib
import json
import os
import re
import threading
import time
import urllib.error
import urllib.request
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
TEXT_LIMITS = {'name': 40, 'summary': 120, 'description': 600, 'author': 60}
STATE = Path(os.environ.get('GENTV_STATE_DIR', '/var/lib/gentv-tv'))
RELEASES = STATE / 'releases'
GITHUB_CACHE = STATE / 'extensions-github.json'
APK_NAME = re.compile(r'[a-z0-9][a-z0-9._-]{0,94}\.apk')
SHA256 = re.compile(r'[0-9a-f]{64}')
REPOSITORY = re.compile(r'[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}')
MAX_APK_BYTES = 128 * 1024 * 1024
GITHUB_TTL = 1800
GITHUB_RETRY = 300
GITHUB_TIMEOUT = 6
MAX_GITHUB_BYTES = 512 * 1024
USER_AGENT = 'GenTV-Extensions/1.0'
_github_cache = {}
_github_lock = threading.Lock()
_refresh_lock = threading.Lock()


def _github_json(url):
    headers = {'Accept': 'application/vnd.github+json', 'User-Agent': USER_AGENT}
    token = os.environ.get('GENTV_GITHUB_TOKEN', '').strip()
    if token:
        headers['Authorization'] = 'Bearer ' + token
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=GITHUB_TIMEOUT) as response:
            data = response.read(MAX_GITHUB_BYTES + 1)
    except urllib.error.HTTPError as error:
        if error.code != 401 or not token:
            raise
        # An expired or revoked token must not cost the listing: ask again without it.
        headers.pop('Authorization')
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=GITHUB_TIMEOUT) as response:
            data = response.read(MAX_GITHUB_BYTES + 1)
    if len(data) > MAX_GITHUB_BYTES:
        raise ValueError('GitHub answer too large')
    return json.loads(data.decode('utf-8'))


def _github_info(repository, repo, release):
    """Public repository facts and the newest release's only APK, or ValueError for anything else."""
    if not isinstance(repo, dict) or not isinstance(release, dict):
        raise ValueError('GitHub answer')
    if repo.get('private') or repo.get('archived') or str(repo.get('full_name', '')).lower() != repository.lower():
        raise ValueError('repository')
    if release.get('draft') or release.get('prerelease'):
        raise ValueError('release')
    apks = [a for a in release.get('assets') or [] if isinstance(a, dict) and str(a.get('name', '')).lower().endswith('.apk')]
    if len(apks) != 1:
        raise ValueError('a release must carry exactly one APK')
    asset = apks[0]
    digest, url, size = str(asset.get('digest') or ''), str(asset.get('browser_download_url') or ''), asset.get('size')
    sha = digest[len('sha256:'):] if digest.startswith('sha256:') else ''
    if not SHA256.fullmatch(sha) or not url.startswith(f'https://github.com/{repository}/releases/download/') \
            or not isinstance(size, int) or not 0 < size <= MAX_APK_BYTES:
        raise ValueError('asset')
    licence = (repo.get('license') or {}).get('spdx_id') or ''
    return {
        'repository': {'url': f'https://github.com/{repository}', 'fullName': repository,
                       'description': str(repo.get('description') or '')[:200],
                       'stars': int(repo.get('stargazers_count') or 0), 'forks': int(repo.get('forks_count') or 0),
                       'license': '' if licence == 'NOASSERTION' else str(licence)[:40],
                       'pushedAt': str(repo.get('pushed_at') or '')[:32]},
        'apk': {'url': url, 'fileName': str(asset['name'])[:120], 'size': size, 'sha256': sha,
                'versionName': str(release.get('tag_name') or '')[:32],
                'publishedAt': str(release.get('published_at') or '')[:32]},
    }


def _read_disk_cache(file):
    try:
        data = json.loads(Path(file).read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def _disk_entry(file, repository):
    """(expires, info) saved by any worker, or None for a missing or damaged record."""
    item = _read_disk_cache(file).get(repository)
    if not isinstance(item, dict) or not isinstance(item.get('expires'), (int, float)):
        return None
    info = item.get('info')
    return (float(item['expires']), info if isinstance(info, dict) else None)


def _save_disk_entry(file, repository, expires, info):
    """Best effort: an unwritable state directory only means the next worker asks GitHub again."""
    file = Path(file)
    try:
        data = _read_disk_cache(file)
        data[repository] = {'expires': expires, 'info': info}
        temp = file.with_name(f'.{file.name}.{os.getpid()}.{threading.get_ident()}')
        temp.write_text(json.dumps(data, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')
        os.replace(temp, file)
    except OSError:
        pass


def github_release(repository, fetch=None, now=None, cache_file=None):
    """Cached GitHub facts for a repository; a failed refresh keeps the last good answer for a while.

    The answer, good or failed, is also kept on disk, so a restarted worker neither asks GitHub again before it
    is due nor loses the last good answer.
    """
    now = time.time() if now is None else now
    cache_file = cache_file or GITHUB_CACHE
    with _github_lock:
        cached = _github_cache.get(repository)
        if cached and now < cached[0]:
            return cached[1]
    with _refresh_lock:
        with _github_lock:
            cached = _github_cache.get(repository)  # another thread may have refreshed it meanwhile
            if cached and now < cached[0]:
                return cached[1]
        saved = _disk_entry(cache_file, repository)
        if saved and now < saved[0]:
            # Another worker's fresh answer; if its refresh failed with nothing to keep, ours still counts.
            saved = (saved[0], saved[1] or (cached and cached[1]) or None)
            with _github_lock:
                _github_cache[repository] = saved
            return saved[1]
        last = (cached and cached[1]) or (saved and saved[1]) or None
        fetch = fetch or _github_json
        try:
            info = _github_info(repository, fetch(f'https://api.github.com/repos/{repository}'),
                                fetch(f'https://api.github.com/repos/{repository}/releases/latest'))
            expires = now + GITHUB_TTL
        except (OSError, ValueError, KeyError, TypeError):
            info, expires = last, now + GITHUB_RETRY
        with _github_lock:
            _github_cache[repository] = (expires, info)
        _save_disk_entry(cache_file, repository, expires, info)
        return info


def _certificate(raw):
    value = raw.get('signingCertificateSha256') if isinstance(raw, dict) else None
    if not isinstance(value, str) or not SHA256.fullmatch(value):
        raise ValueError('signingCertificateSha256')
    return value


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
    file = Path(releases) / name
    try:
        if file.is_symlink() or not file.is_file() or file.stat().st_size != size:
            return None
    except OSError:
        return None
    return {'url': f'{base}/releases/{quote(name)}', 'fileName': name, 'size': size, 'sha256': sha,
            'versionName': version, 'versionCode': code}


def image_file(name, root=None):
    """The screenshot file for a public name, or None for anything that is not one."""
    base = Path(root or ROOT)
    if not FILE_NAME.fullmatch(name or ''):
        return None
    file = base / name
    try:
        if file.is_symlink() or not file.is_file() or not 0 < file.stat().st_size <= MAX_IMAGE_BYTES:
            return None
    except OSError:
        return None
    return file


def content_type(name):
    return IMAGE_TYPES[Path(name).suffix.lower()]


def _text(entry, key, limit_key=None):
    value = entry.get(key)
    if not isinstance(value, str) or not value.strip() or len(value) > TEXT_LIMITS[limit_key or key]:
        raise ValueError(key)
    return value.strip()


def _entry(raw, base, root, releases, github):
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
        version = hashlib.sha256(file.read_bytes()).hexdigest()[:16]
        result['screenshots'].append({'url': f'{base}/extensions/{quote(file.name)}?v={version}',
                                      'caption': caption, 'captionEn': caption_en})
    repository = raw.get('repository')
    if repository is not None:
        if not isinstance(repository, str) or not REPOSITORY.fullmatch(repository):
            raise ValueError('repository')
        result['repository'] = {'url': f'https://github.com/{repository}', 'fullName': repository}
    if 'apk' in raw or repository is not None:
        certificate = _certificate(raw)
        apk = _hosted_apk(raw['apk'], base, releases) if 'apk' in raw else None
        if repository is not None:
            info = github(repository)
            if info:
                result['repository'] = info['repository']
                if 'apk' not in raw:
                    apk = dict(info['apk'])
        if apk:
            apk['signingCertificateSha256'] = certificate
            result['apk'] = apk
    return result


def manifest(base, root=None, releases=None, github=None):
    """The public catalogue; invalid entries are skipped so one bad edit never hides the rest."""
    root = Path(root or ROOT)
    releases = Path(releases or RELEASES)
    github = github or github_release
    try:
        data = (root / 'catalog.json').read_bytes()
        if len(data) > MAX_CATALOG_BYTES:
            raise ValueError('catalog too large')
        raw = json.loads(data.decode('utf-8'))
        entries = raw.get('extensions')
        if not isinstance(entries, list):
            raise ValueError('extensions')
    except (OSError, ValueError, AttributeError):
        return {'extensions': []}
    result, seen = [], set()
    for item in entries[:MAX_ENTRIES]:
        try:
            entry = _entry(item, base.rstrip('/'), root, releases, github)
        except (OSError, ValueError):
            continue
        if entry['id'] in seen or entry['package'] in seen:
            continue
        seen.update((entry['id'], entry['package']))
        result.append(entry)
    return {'extensions': result}
