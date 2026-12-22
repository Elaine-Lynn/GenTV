"""Refresh reviewed GitHub extension metadata and publish verified APKs under immutable names."""
import fcntl
import hashlib
import http.client
import json
import os
import re
import shutil
import subprocess
import tempfile
import time
import urllib.request
import zipfile
from email.utils import parsedate_to_datetime
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlsplit

import extensions

MIB = 1024 * 1024
MAX_MIRROR_BYTES = 4096 * MIB
DISK_RESERVE = 2048 * MIB
RETAIN_SECONDS = 7 * 86400
MAX_METADATA = 512 * 1024
REPOSITORY_INTERVAL = 24 * 3600
RELEASE_INTERVAL = 2 * 3600
RETRY_INTERVAL = 30 * 60
MAX_APK_RETRIES = 3
POLL_INTERVAL = 5 * 60
MAX_REQUESTS_PER_RUN = 4
MAX_REQUESTS_PER_HOUR = 48
HOUR = 3600
USER_AGENT = 'GenTV-Extensions/1.0'
APK_HOSTS = {'github.com', 'release-assets.githubusercontent.com', 'objects.githubusercontent.com'}


class RejectedApk(ValueError):
    """The downloaded file itself failed a check, so fetching the same file again is unlikely to help."""


class NoApiRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        # One budget slot is one HTTP request. A moved repo needs a reviewed catalogue edit.
        return None


def github_json(path, etag=''):
    headers = {'Accept': 'application/vnd.github+json', 'User-Agent': USER_AGENT}
    token = os.environ.get('GENTV_GITHUB_TOKEN', '').strip()
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if etag:
        headers['If-None-Match'] = etag
    request = urllib.request.Request('https://api.github.com/repos/' + path, headers=headers)
    try:
        with urllib.request.build_opener(NoApiRedirect()).open(request, timeout=10) as response:
            data = response.read(MAX_METADATA + 1)
            received_etag = response.headers.get('ETag', '')
    except HTTPError as error:
        error.close()
        if error.code == 304 and etag:
            return None, etag
        raise
    if len(data) > MAX_METADATA:
        raise ValueError('oversized GitHub metadata')
    value = json.loads(data)
    if not isinstance(value, dict):
        raise ValueError('invalid GitHub metadata')
    return value, received_etag if re.fullmatch(r'(?:W/)?"[\x21\x23-\x7e]{1,200}"', received_etag) else ''


def repository_metadata(repository, value):
    if (value.get('private') or value.get('archived')
            or str(value.get('full_name', '')).lower() != repository.lower()):
        raise ValueError('repository is not the reviewed public repository')
    license_id = (value.get('license') or {}).get('spdx_id') or ''
    return {'description': str(value.get('description') or '')[:200],
            'stars': int(value.get('stargazers_count') or 0), 'forks': int(value.get('forks_count') or 0),
            'license': '' if license_id == 'NOASSERTION' else license_id[:40],
            'pushedAt': str(value.get('pushed_at') or '')[:32]}


def release_asset(repository, release):
    if release.get('draft') or release.get('prerelease'):
        raise ValueError('release is not public and stable')
    apks = [asset for asset in release.get('assets', [])
            if isinstance(asset, dict) and str(asset.get('name', '')).lower().endswith('.apk')]
    if len(apks) != 1:
        raise ValueError('expected exactly one APK in the latest release')
    asset = apks[0]
    digest = re.fullmatch(r'sha256:([a-f0-9]{64})', str(asset.get('digest') or ''))
    url, size = str(asset.get('browser_download_url') or ''), asset.get('size')
    prefix = f'https://github.com/{repository}/releases/download/'
    if (not digest or type(size) is not int or not 0 < size <= extensions.MAX_APK_BYTES
            or not url.startswith(prefix)
            or not re.fullmatch(r'[A-Za-z0-9._%+-]+/[A-Za-z0-9._%+-]+\.apk', url[len(prefix):], re.I)):
        raise ValueError('invalid release APK metadata')
    return {'url': url, 'size': size, 'sha256': digest[1],
            'versionName': str(release.get('tag_name') or '')[:32],
            'publishedAt': str(release.get('published_at') or '')[:32]}


class AssetRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        target = urlsplit(newurl)
        if (target.scheme != 'https' or target.hostname not in APK_HOSTS
                or target.username is not None or target.port not in (None, 443)):
            raise ValueError('unexpected APK download redirect')
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def download_asset(asset, output):
    request = urllib.request.Request(asset['url'], headers={'User-Agent': USER_AGENT, 'Accept-Encoding': 'identity'})
    digest = hashlib.sha256()
    remaining = asset['size']
    deadline = time.monotonic() + 300
    with urllib.request.build_opener(AssetRedirect()).open(request, timeout=20) as response:
        while remaining:
            if time.monotonic() >= deadline:
                raise TimeoutError('APK download exceeded five minutes')
            block = response.read(min(128 * 1024, remaining))
            if not block:
                raise ValueError('incomplete APK')
            remaining -= len(block)
            digest.update(block)
            output.write(block)
        if response.read(1) or digest.hexdigest() != asset['sha256']:
            raise RejectedApk('APK size or SHA-256 mismatch')


def verify_apk(path, identity):
    def tool(*args):
        result = subprocess.run(args, capture_output=True, text=True, timeout=90)
        if result.returncode:
            raise ValueError(f'{args[0]} could not verify the APK')
        return result.stdout

    signers = re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})\s*$',
                         tool('apksigner', 'verify', '--print-certs', str(path)), re.M)
    if signers != [identity['certificate']]:
        raise ValueError('APK signer differs from reviewed certificate')
    badging = tool('aapt', 'dump', 'badging', str(path))
    package = re.search(r"^package: name='([^']+)' versionCode='([0-9]+)'", badging, re.M)
    if not package or package[1] != identity['package'] or int(package[2]) <= 0:
        raise ValueError('APK package or version code mismatch')
    sdk = re.search(r"^sdkVersion:'([^']+)'", badging, re.M)
    # Android defaults to API 1 when the manifest has no minSdkVersion.
    minimum = int(sdk[1]) if sdk else 1
    if not extensions.valid_min_sdk(minimum):
        raise ValueError('Invalid APK minSdkVersion')
    return int(package[2]), minimum


def apk_files(directory):
    return (file for file in directory.iterdir()
            if extensions.MIRROR_NAME.fullmatch(file.name) and not file.is_symlink() and file.is_file())


def check_apk(path, identity, old, verify):
    try:
        version, minimum = verify(path, identity)
    except (ValueError, subprocess.SubprocessError) as failure:
        raise RejectedApk(str(failure)) from failure
    if version < old.get('versionCode', 0):
        raise RejectedApk('upstream versionCode went backwards')
    return version, minimum


def verify_existing(path, apk, identity, verify):
    digest = hashlib.sha256()
    with path.open('rb') as source:
        for block in iter(lambda: source.read(128 * 1024), b''):
            digest.update(block)
    if path.stat().st_size != apk['size'] or digest.hexdigest() != apk['sha256']:
        raise ValueError('existing immutable APK differs')
    return check_apk(path, identity, apk, verify)


def publish_asset(directory, asset, identity, old, download, verify):
    name = f"gentv-ext-{asset['sha256']}.apk"
    apk = {key: asset[key] for key in ('size', 'sha256', 'versionName', 'publishedAt')}
    target = directory / name
    if target.is_symlink():
        raise ValueError('mirrored APK is a symlink')
    if (target.is_file() and old.get('file') == name and target.stat().st_size == asset['size']
            and type(old.get('versionCode')) is int and extensions.valid_min_sdk(old.get('minSdk'))):
        return dict(apk, file=name, versionCode=old['versionCode'], minSdk=old['minSdk'])
    used = sum(file.stat().st_size for file in apk_files(directory))
    if not target.exists() and (used + asset['size'] > MAX_MIRROR_BYTES
                               or shutil.disk_usage(directory).free < DISK_RESERVE + asset['size']):
        raise OSError('mirror capacity or free disk reserve reached')
    with tempfile.NamedTemporaryFile(dir=directory, prefix='.incoming-', suffix='.apk') as temp:
        if target.exists():
            version, minimum = verify_existing(target, dict(asset, versionCode=old.get('versionCode', 0)),
                                               identity, verify)
        else:
            download(asset, temp)
            temp.flush()
            version, minimum = check_apk(Path(temp.name), identity, old, verify)
        if not target.exists():
            os.fchmod(temp.fileno(), 0o644)
            os.fsync(temp.fileno())
            os.link(temp.name, target)
    return dict(apk, file=name, versionCode=version, minSdk=minimum)


def write_json(path, value):
    data = json.dumps(value, ensure_ascii=False, separators=(',', ':')).encode()
    if len(data) > extensions.MAX_CATALOG_BYTES:
        raise ValueError('mirror state too large')
    fd, temporary = tempfile.mkstemp(dir=path.parent, prefix='.state-')
    try:
        with os.fdopen(fd, 'wb') as file:
            file.write(data)
            file.flush()
            os.fsync(file.fileno())
        os.replace(temporary, path)
    finally:
        Path(temporary).unlink(missing_ok=True)


def write_snapshot(directory, entries):
    write_json(directory / 'index.json', entries)


def sync(root=extensions.ROOT, directory=extensions.MIRROR, fetch=github_json, download=download_asset,
         verify=verify_apk, clock=time.time, releases=extensions.RELEASES):
    directory = Path(directory)
    apks = directory / 'apks'
    apks.mkdir(parents=True, exist_ok=True)
    with (directory / 'sync.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        return sync_locked(root, directory, apks, fetch, download, verify, clock, Path(releases))


def referenced(entries):
    return {e['apk']['file'] for e in entries.values() if isinstance(e, dict) and 'apk' in e
            and extensions.MIRROR_NAME.fullmatch(e['apk']['file'])}


def prune_apks(apks, entries, now):
    keep = referenced(entries)
    cutoff = now - RETAIN_SECONDS
    for file in apk_files(apks):
        if file.name not in keep and file.stat().st_mtime < cutoff:
            file.unlink()
    for file in apks.glob('.incoming-*.apk'):
        if file.stat().st_mtime < cutoff:
            file.unlink()


def reviewed_mirrors(root, directory, previous, now):
    entries = {}
    for raw in extensions.catalog_entries(root):
        if not isinstance(raw, dict) or 'repository' not in raw:
            continue
        try:
            name = extensions._entry(raw, '', root, extensions.RELEASES, directory, {})['id']
            identity = extensions.mirror_identity(raw)
        except (OSError, ValueError):
            continue
        if name in entries:
            continue
        old = previous.get(name, {})
        item = dict(old) if isinstance(old, dict) and old.get('identity') == identity else {'identity': identity}
        # Spread the already published catalogue over the first refresh cycle during migration.
        for kind, interval, cache_key in (('repo', REPOSITORY_INTERVAL, 'repository'),
                                           ('release', RELEASE_INTERVAL, 'apk')):
            if kind == 'release' and identity['pinned']:
                continue
            if kind not in item:
                slot = int(hashlib.sha256(f'{name}:{kind}'.encode()).hexdigest()[:8], 16)
                start = now + slot % (interval // POLL_INTERVAL) * POLL_INTERVAL if cache_key in item else 0
                item[kind] = {'next': start}
        entries[name] = item
    return entries


def next_due(entries, now):
    due = []
    for name, item in entries.items():
        if item['repo']['next'] <= now:
            due.append((item['repo']['next'], name, 'repo'))
        elif (not item['identity']['pinned'] and 'repository' in item and not item['repo'].get('blocked')
              and item['release']['next'] <= now):
            due.append((item['release']['next'], name, 'release'))
    return min(due, default=None)


def request_budget(directory, now):
    try:
        data = json.loads((directory / 'requests.json').read_text())
    except FileNotFoundError:
        return {'recent': [], 'pauseUntil': 0, 'rateFailures': 0}
    # Fail closed if the rate-limit state is damaged rather than silently resetting the budget.
    if (not isinstance(data, dict) or not isinstance(data.get('recent'), list)
            or not all(type(value) in (int, float) and 0 <= value <= now + HOUR for value in data['recent'])
            or not isinstance(data.get('pauseUntil'), (int, float)) or type(data.get('rateFailures')) is not int):
        raise ValueError('invalid GitHub request budget')
    data['recent'] = [value for value in data['recent'] if value > now - HOUR]
    return data


def rate_pause(error, now, consecutive):
    if not isinstance(error, HTTPError) or error.code not in (403, 429):
        return None
    headers = error.headers or {}
    retry = headers.get('Retry-After', '')
    reset = headers.get('X-RateLimit-Reset', '')
    until = now + min(3600, 300 * 2 ** min(consecutive, 4))
    if retry.isdigit():
        until = max(until, now + int(retry))
    elif retry:
        try:
            until = max(until, parsedate_to_datetime(retry).timestamp())
        except (ValueError, TypeError, OverflowError):
            pass
    if headers.get('X-RateLimit-Remaining') == '0' and reset.isdigit():
        until = max(until, int(reset) + 1)
    return until


def given_up(item):
    return item.get('rejected', {}).get('failures', 0) > MAX_APK_RETRIES


def publish_release(item, asset, apks, download, verify):
    """Publish a release APK. One that keeps failing its checks is left alone until upstream replaces the file."""
    if item.get('rejected', {}).get('sha256') != asset['sha256']:
        item.pop('rejected', None)
    elif given_up(item):
        return
    try:
        item['apk'] = publish_asset(apks, asset, item['identity'], item.get('apk', {}), download, verify)
    except RejectedApk:
        failures = item.get('rejected', {}).get('failures', 0) + 1
        item['rejected'] = {'sha256': asset['sha256'], 'failures': failures}
        raise
    item.pop('rejected', None)


def refresh_task(item, kind, apks, fetch, download, verify):
    identity = item['identity']
    upstream = identity['upstream']
    task = item[kind]
    etag = task.get('etag', '')
    if kind == 'repo':
        data, etag = fetch(upstream, etag)
        if data is not None:
            item['repository'] = repository_metadata(upstream, data)
        task.pop('blocked', None)
    else:
        old = item.get('apk', {})
        if not old or not (apks / old['file']).is_file():
            etag = ''
        data, etag = fetch(upstream + '/releases/latest', etag)
        if data is not None:
            publish_release(item, release_asset(upstream, data), apks, download, verify)
    task['etag'] = etag


def extract_artwork(apk_path, icons_dir, sha256):
    """Extract the TV banner or highest-DPI raster app icon from a verified APK."""
    result = subprocess.run(['aapt', 'dump', 'badging', str(apk_path)], capture_output=True, text=True, timeout=90)
    if result.returncode:
        raise ValueError('aapt could not read APK artwork')
    badging = result.stdout
    candidates = []
    for match in re.finditer(r"^application-banner:'([^']+)'", badging, re.M):
        candidates.append(match.group(1))
    for match in re.finditer(r"\bbanner='([^']+)'", badging):
        candidates.append(match.group(1))
    dpi_icons = [(int(m.group(1)), m.group(2))
                 for m in re.finditer(r"^application-icon-(\d+):'([^']+)'", badging, re.M)]
    for _, res_path in sorted(dpi_icons, key=lambda pair: pair[0], reverse=True):
        candidates.append(res_path)
    for match in re.finditer(r"\bicon='([^']+)'", badging):
        candidates.append(match.group(1))
    icons_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(apk_path) as archive:
        names = set(archive.namelist())
        seen = set()
        for res_path in candidates:
            if res_path in seen or res_path not in names:
                continue
            seen.add(res_path)
            ext = Path(res_path).suffix.lower()
            if ext not in extensions.IMAGE_TYPES:
                continue
            data = archive.read(res_path)
            if not 0 < len(data) <= extensions.MAX_IMAGE_BYTES:
                continue
            name = f'gentv-ext-icon-{sha256}{ext}'
            target = icons_dir / name
            if not target.exists():
                fd, temporary = tempfile.mkstemp(dir=icons_dir, prefix='.icon-')
                try:
                    with os.fdopen(fd, 'wb') as file:
                        file.write(data)
                        file.flush()
                        os.fsync(file.fileno())
                    os.chmod(temporary, 0o644)
                    os.replace(temporary, target)
                finally:
                    Path(temporary).unlink(missing_ok=True)
            return name
    return None


def prune_icons(icons, entries, now):
    if not icons.is_dir():
        return
    keep = {e.get('icon') for e in entries.values()
            if isinstance(e, dict) and extensions.MIRROR_ICON_NAME.fullmatch(str(e.get('icon', '')))}
    cutoff = now - RETAIN_SECONDS
    for file in icons.iterdir():
        if file.is_file() and not file.is_symlink() and file.name not in keep and file.stat().st_mtime < cutoff:
            file.unlink()


def backfill_icons(directory, apks, entries, failures):
    icons = directory / 'icons'
    for name, item in entries.items():
        apk = item.get('apk')
        if not apk or not extensions.MIRROR_NAME.fullmatch(str(apk.get('file', ''))):
            continue
        existing = item.get('icon')
        if isinstance(existing, str) and extensions.MIRROR_ICON_NAME.fullmatch(existing) and (icons / existing).is_file():
            continue
        apk_path = apks / apk['file']
        if not apk_path.is_file():
            continue
        try:
            icon_name = extract_artwork(apk_path, icons, apk['sha256'])
            if icon_name:
                item['icon'] = icon_name
        except (OSError, ValueError, zipfile.BadZipFile, subprocess.SubprocessError) as failure:
            failures[f'{name}:icon'] = str(failure)


def backfill_min_sdks(root, directory, releases, apks, entries, verify, failures):
    """Read already hosted files once, without spending GitHub requests or downloading them again."""
    for name, item in entries.items():
        apk = item.get('apk')
        if not apk or extensions.valid_min_sdk(apk.get('minSdk')):
            continue
        try:
            hosted = extensions._hosted_apk(apk, '', apks)
            if hosted and extensions.MIRROR_NAME.fullmatch(hosted['fileName']):
                version, minimum = verify_existing(apks / hosted['fileName'], apk, item['identity'], verify)
                if version != apk['versionCode']:
                    raise ValueError('Cached APK versionCode mismatch')
                apk['minSdk'] = minimum
        except (OSError, ValueError, subprocess.SubprocessError) as failure:
            failures[f'{name}:minSdk'] = str(failure)

    name = 'pinned-min-sdk.json'
    previous = extensions.read_snapshot(directory, name)
    pinned_sdks = {}
    for item in extensions.catalog_entries(root):
        if not isinstance(item, dict) or 'apk' not in item:
            continue
        try:
            raw = item['apk']
            apk = extensions._hosted_apk(raw, '', releases)
            if not apk:
                continue
            sha = apk['sha256']
            minimum = previous.get(sha)
            if not extensions.valid_min_sdk(minimum):
                identity = {'package': item.get('package'), 'certificate': extensions._certificate(item)}
                version, minimum = verify_existing(releases / apk['fileName'], raw, identity, verify)
                if version != apk['versionCode']:
                    raise ValueError('Pinned APK versionCode mismatch')
            pinned_sdks[sha] = minimum
        except (OSError, ValueError, subprocess.SubprocessError) as failure:
            failures[f"{item.get('id', 'pinned')}:minSdk"] = str(failure)
    if pinned_sdks != previous:
        write_json(directory / name, pinned_sdks)


def sync_locked(root, directory, apks, fetch, download, verify, clock, releases):
    now = clock()
    previous = extensions.read_snapshot(directory)
    previous_files = referenced(previous)
    entries = reviewed_mirrors(root, directory, previous, now)
    prune_apks(apks, previous, now)
    failures = {}
    backfill_min_sdks(root, directory, releases, apks, entries, verify, failures)
    backfill_icons(directory, apks, entries, failures)
    budget = request_budget(directory, now)
    budget_path = directory / 'requests.json'
    count = 0
    while count < MAX_REQUESTS_PER_RUN and len(budget['recent']) < MAX_REQUESTS_PER_HOUR:
        now = clock()
        due = next_due(entries, now)
        if not due or now < budget['pauseUntil']:
            break
        _, name, kind = due
        item = entries[name]
        task = item[kind]
        # Reserve quota on disk before sending the request, including failed requests and 304s.
        budget['recent'].append(now)
        write_json(budget_path, budget)
        count += 1
        try:
            refresh_task(item, kind, apks, fetch, download, verify)
        except (OSError, ValueError, AttributeError, KeyError, TypeError, http.client.HTTPException,
                subprocess.SubprocessError) as failure:
            task['next'] = clock() + RETRY_INTERVAL
            pause = rate_pause(failure, clock(), budget['rateFailures'])
            if pause is not None:
                budget['rateFailures'] += 1
                budget['pauseUntil'] = pause
                write_json(budget_path, budget)
            elif kind == 'repo':
                task['blocked'] = True
                if isinstance(failure, HTTPError) and failure.code in (301, 302, 307, 308, 404, 410):
                    task['next'] = clock() + REPOSITORY_INTERVAL
            failures[f'{name}:{kind}'] = str(failure)
        else:
            task['next'] = clock() + (REPOSITORY_INTERVAL if kind == 'repo' else RELEASE_INTERVAL)
            budget['rateFailures'] = 0
            budget['pauseUntil'] = 0
            write_json(budget_path, budget)
        # Persist each completed job so a later long or failed APK transfer cannot lose progress.
        save_entries(directory, entries, previous_files, apks)
    backfill_icons(directory, apks, entries, failures)
    prune_icons(directory / 'icons', entries, clock())
    save_entries(directory, entries, previous_files, apks)
    return {'requests': count, 'requestsLastHour': len(budget['recent']), 'pauseUntil': budget['pauseUntil'],
            'repositories': sum('repository' in item for item in entries.values()),
            'mirrored': sorted(name for name, item in entries.items() if 'apk' in item),
            'rejected': sorted(name for name, item in entries.items() if given_up(item)), 'failures': failures}


def save_entries(directory, entries, previous_files, apks):
    # Give cached directory responses time to finish downloading a superseded APK.
    retired = previous_files - referenced(entries)
    for name in retired:
        file = apks / name
        if file.is_file() and not file.is_symlink():
            os.utime(file, None)
    write_snapshot(directory, entries)
    previous_files.difference_update(retired)


if __name__ == '__main__':
    print(json.dumps(sync(), ensure_ascii=False))
