"""Prepare/publish the TV APK and independent config.json on GitHub. No signing secrets uploaded."""
import base64
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from urllib.request import Request, urlopen
from urllib.parse import urlparse

REPO = 'Elaine-Lynn/GenTV'
BRANCH = 'update-manifest'
CONFIG_URL = f'https://raw.githubusercontent.com/{REPO}/{BRANCH}/config.json'
CERT = '8d5b5378f9056880f3036d44bc2f4a48322141fbb8d8bc91951d61a4652d997f'
# How firmly TVs offer a release (UpdatePolicy.java). Unspecified releases use the standard prompt.
UPDATE_PROMPTS = ('badge', 'standard', 'persistent', 'force')
DEFAULT_UPDATE_PROMPT = 'standard'
# The backup manifest is one static file for every TV build, so it carries the minSdk that is safe for the oldest:
# builds before 3.7.28 crash on their update page on Android 5.0 and older and cannot install an in-app update
# below Android 7.0 (server/wallpaper/app.py: sdk_floor). A TV below it skips the offer on this channel only.
BACKUP_MIN_SDK = 24
MAX_MANIFEST_BYTES = 65536


def release_policy(prompt=DEFAULT_UPDATE_PROMPT):
    """Manifest fields for a prompt level. forceUpdate mirrors force so TVs older than updatePrompt still enforce it."""
    if prompt not in UPDATE_PROMPTS:
        raise ValueError('Unknown update prompt level: ' + str(prompt))
    return dict(updatePrompt=prompt, forceUpdate=prompt == 'force', minSupportedVersionCode=0)


def digest(file):
    value = hashlib.sha256()
    with Path(file).open('rb') as source:
        for block in iter(lambda: source.read(65536), b''):
            value.update(block)
    return value.hexdigest()


def validate_release_notes(notes):
    if not isinstance(notes, dict) or notes.keys() - {'zh', 'en'}:
        raise ValueError('Release notes must be a JSON object with only zh and en keys')
    for text in notes.values():
        if not isinstance(text, str):
            raise ValueError('Release notes values must be strings')
        try:
            text.encode('utf-8', errors='strict')
        except UnicodeEncodeError as error:
            raise ValueError('Release notes values must be valid UTF-8 without unpaired surrogates') from error
    if not any(text.strip() for text in notes.values()):
        raise ValueError('Release notes must include nonblank text in at least one language')


def serialize_manifest(metadata, *, backup=False):
    if 'releaseNotes' in metadata:
        validate_release_notes(metadata['releaseNotes'])
    # Keep the primary representation in sync with the compact, ASCII-escaped API response.
    payload = json.dumps(metadata, indent=2) + '\n' if backup else json.dumps(metadata, separators=(',', ':'))
    size = len(payload.encode('utf-8'))
    if size > MAX_MANIFEST_BYTES:
        name = 'Backup config.json' if backup else 'Primary update.json'
        raise ValueError(f'{name} is {size} UTF-8 bytes, exceeding the {MAX_MANIFEST_BYTES}-byte limit')
    return payload


def backup_manifest(metadata):
    data = dict(metadata)
    version = data['versionName']
    code = data['versionCode']
    if not re.fullmatch(r'\d+\.\d+\.\d+', version) or type(code) is not int or code <= 0:
        raise ValueError('Invalid release version')
    if data['packageName'] != 'com.gentv.tv' or data['signingCertificateSha256'].lower() != CERT:
        raise ValueError('Unexpected release identity or signer')
    if not re.fullmatch(r'[a-fA-F0-9]{64}', data['sha256']) or not 0 < data['sizeBytes'] <= 128 * 1024 * 1024:
        raise ValueError('Invalid release content metadata')
    prompt = data.get('updatePrompt', DEFAULT_UPDATE_PROMPT)
    if prompt not in UPDATE_PROMPTS or (prompt == 'force') != bool(data.get('forceUpdate', False)):
        raise ValueError('Inconsistent update prompt policy')
    if type(data.get('minSdk')) is not int or data['minSdk'] < 1:
        raise ValueError('Invalid minimum SDK')
    data['minSdk'] = max(data['minSdk'], BACKUP_MIN_SDK)
    name = f'gentv-tv-v{version}-code{code}.apk'
    data['url'] = f'https://github.com/{REPO}/releases/download/v{version}/{name}'
    return data


def prepare(apk, metadata, output, license_bundle=None):
    data = backup_manifest(metadata)
    config_text = serialize_manifest(data, backup=True)
    if digest(apk) != data['sha256'] or Path(apk).stat().st_size != data['sizeBytes']:
        raise ValueError('APK differs from verified release metadata')
    output = Path(output)
    output.mkdir(parents=True, exist_ok=True)
    target = output / data['url'].rsplit('/', 1)[1]
    if target.exists() and digest(target) != data['sha256']:
        raise ValueError('Refusing to overwrite a different versioned APK')
    if not target.exists():
        shutil.copyfile(apk, target)
    config = output / 'config.json'
    config.write_text(config_text, encoding='utf-8', newline='\n')
    assets = [target, config]
    if license_bundle is not None:
        source = Path(license_bundle)
        if not source.is_file():
            raise ValueError('Build the release distribution with its licence notices first')
        licensed = output / f"gentv-tv-v{data['versionName']}-code{data['versionCode']}-licenses.zip"
        if licensed.exists() and digest(licensed) != digest(source):
            raise ValueError('Refusing to overwrite different release distribution bytes')
        if not licensed.exists(): shutil.copyfile(source, licensed)
        assets.append(licensed)
    sums = output / 'SHA256SUMS.txt'
    sums.write_text(''.join(f'{digest(f)}  {f.name}\n' for f in assets), encoding='ascii')
    return data, (target, config, sums, *assets[2:])


def gh(*args):
    return subprocess.check_output(['gh', *args], text=True, encoding='utf-8')


def api_optional(path):
    result = subprocess.run(['gh', 'api', path], capture_output=True, text=True, encoding='utf-8')
    if result.returncode:
        if '404' in result.stderr:
            return None
        raise RuntimeError('GitHub API failed; check gh authentication and repository permissions')
    return json.loads(result.stdout)


def release_by_tag(tag):
    """The release for a tag, drafts included, or None.

    GET releases/tags/{tag} answers 404 for a draft, so a draft made by publish() (or left by an earlier run) could
    not be found again. The release list includes drafts for an account that can push; releases come newest first,
    so a draft for the version being published is on the first page.
    """
    releases = json.loads(gh('api', f'repos/{REPO}/releases?per_page=100'))
    return next((release for release in releases if release.get('tag_name') == tag), None)


def verify_public_apk(metadata):
    request = Request(metadata['url'], headers={'User-Agent': 'GenTV-Release/1'})
    with urlopen(request, timeout=30) as response:
        final = urlparse(response.geturl())
        if final.scheme != 'https' or final.hostname not in ('github.com', 'release-assets.githubusercontent.com', 'objects.githubusercontent.com'):
            raise ValueError('Unexpected public APK download host')
        size = 0
        value = hashlib.sha256()
        for block in iter(lambda: response.read(65536), b''):
            size += len(block)
            if size > metadata['sizeBytes']:
                raise ValueError('Public APK is larger than expected')
            value.update(block)
    if size != metadata['sizeBytes'] or value.hexdigest() != metadata['sha256']:
        raise ValueError('Public APK checksum mismatch')


def publish(metadata, files):
    if not shutil.which('gh'):
        raise RuntimeError('Install GitHub CLI and authenticate (or set GH_TOKEN) before publishing')
    path = f'repos/{REPO}/contents/config.json'
    current = api_optional(path + '?ref=' + BRANCH)
    if current:
        old = json.loads(base64.b64decode(current['content']))
        if old['versionCode'] > metadata['versionCode']:
            raise ValueError('Refusing to downgrade the GitHub update channel')
        if old['versionCode'] == metadata['versionCode'] and old.get('sha256') != metadata['sha256']:
            raise ValueError('Same version must keep the same APK bytes')
    tag = 'v' + metadata['versionName']
    release = release_by_tag(tag)
    if release is None:
        target = subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip()
        gh('release', 'create', tag, '--repo', REPO, '--draft', '--target', target,
           '--title', 'GenTV TV ' + tag, '--notes', 'GenTV TV official signed release. See repository release notes.')
        release = release_by_tag(tag)
        if release is None:
            raise RuntimeError('Created draft release ' + tag + ' is not listed; check GitHub permissions')
    assets = {asset['name']: asset for asset in release['assets']}
    for file in files:
        if file.name in assets:
            asset = assets[file.name]
            if asset.get('digest') == 'sha256:' + digest(file) and asset['size'] == file.stat().st_size:
                continue
            # Older GitHub assets may not report a digest; compare actual bytes without clobbering.
            with tempfile.TemporaryDirectory() as temp:
                gh('release', 'download', tag, '--repo', REPO, '--pattern', file.name, '--dir', temp)
                if digest(Path(temp) / file.name) != digest(file):
                    raise ValueError('Refusing to overwrite a different published release asset: ' + file.name)
            continue
        gh('release', 'upload', tag, str(file), '--repo', REPO)
    if release['draft']:
        gh('release', 'edit', tag, '--repo', REPO, '--draft=false', '--latest')
    # Do not advertise a release until an anonymous download verifies successfully.
    verify_public_apk(metadata)
    payload = {'message': 'server: Publish TV update backup ' + tag, 'branch': BRANCH,
               'content': base64.b64encode(files[1].read_bytes()).decode('ascii')}
    if current:
        payload['sha'] = current['sha']
    with tempfile.TemporaryDirectory() as temp:
        body = Path(temp) / 'request.json'
        body.write_text(json.dumps(payload), encoding='utf-8')
        gh('api', '--method', 'PUT', path, '--input', str(body))
    print('GitHub TV backup published: ' + CONFIG_URL)
