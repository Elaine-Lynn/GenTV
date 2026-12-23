#!/usr/bin/env python3
"""Build, verify, and publish immutable TV releases for 3 default channels (GitHub, homepage, EmotnStore).

Usage:
  ANDROID_HOME=... GENTV_API_BASE_URL=https://your-api/tv/ python3 tools/publish_tv_release.py --host admin@host

Default channels built and verified with the formal production signing key:
  1. GitHub     (UMENG_CHANNEL=GenTV_TV)   -> GitHub Releases + update-manifest/config.json + <api_base_url>releases/
  2. Homepage   (UMENG_CHANNEL=homepage)   -> <api_base_url>homepage/   (gentv-tv-<ver>.apk, latest.apk, latest.json)
  3. EmotnStore (UMENG_CHANNEL=EmotnStore) -> <api_base_url>emotnstore/ (gentv-tv-<ver>.apk, latest.apk, latest.json)

The GitHub APK is the app-release.apk already built and tested; it is built only when missing. The two channel APKs are
built from the same commit and kept in work/tv-release-channels/, so a retry uploads the same bytes.
No private key/password is copied. The release uses the standard update prompt unless --update-prompt says otherwise.
"""
import argparse
import hashlib
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

from tv_update_backup import (
    DEFAULT_UPDATE_PROMPT, UPDATE_PROMPTS, prepare, publish, release_policy, serialize_manifest, validate_release_notes,
)

EXTRA_CHANNELS = (
    ('homepage', 'homepage'),
    ('emotnstore', 'EmotnStore'),
)
LICENSE_BUNDLE = 'launcher/app/build/outputs/distribution/GenTV-TV-release.zip'
ENGLISH_SUMMARY_HEADING = re.compile(r'^##[^\S\n]+English[^\S\n]+summary[^\S\n]*$', re.IGNORECASE | re.MULTILINE)
INLINE_RELEASE_MARKDOWN = re.compile(
    r'(?<!`)(?P<ticks>`+)(?P<code>[^`]+)(?P=ticks)(?!`)'
    r'|\[(?P<label>[^\[\]]+)\]\((?:[^()]|\([^()]*\))*\)'
    r'|(?P<strong>\*\*|__)(?P<bold>.+?)(?P=strong)'
)


def _find_build_tool(sdk: Path, tool: str) -> Path:
    exe = tool + ('.bat' if os.name == 'nt' and tool == 'apksigner' else ('.exe' if os.name == 'nt' else ''))
    preferred = sdk / 'build-tools/34.0.0' / exe
    if preferred.is_file():
        return preferred
    candidates = sorted((sdk / 'build-tools').glob(f'*/{exe}'), reverse=True)
    if not candidates:
        raise FileNotFoundError(f'Android build tool not found: {exe} under {sdk}/build-tools')
    return candidates[0]


def _built_apk(root: Path) -> Path:
    return root / 'launcher/app/build/outputs/apk/release/app-release.apk'


def _build_channel_apk(root: Path, channel: str, api_base: str) -> Path:
    gradlew = root / ('launcher/gradlew.bat' if os.name == 'nt' else 'launcher/gradlew')
    cmd = [
        str(gradlew), '-p', str(root / 'launcher'), '--no-daemon',
        ':app:assembleRelease', f'-PgentvChannel={channel}',
    ]
    if api_base:
        cmd.append(f'-PgentvApiBaseUrl={api_base}')
    print(f'Building TV release APK for channel={channel} ...', flush=True)
    subprocess.run(cmd, check=True)
    return _built_apk(root)


def _source_id(root: Path) -> str:
    """The commit the channel APKs come from; '-dirty' keeps a trial build apart from a release."""
    commit = subprocess.check_output(['git', 'rev-parse', '--short=12', 'HEAD'], cwd=root, text=True).strip()
    dirty = subprocess.check_output(['git', 'status', '--porcelain'], cwd=root, text=True).strip()
    return commit + ('-dirty' if dirty else '')


def _channel_apks(root: Path, stage: Path, version: str, api_base: str, reuse: bool) -> dict:
    """The APK of each extra channel, built once per version and commit.

    The build output is one shared path, and the licence ZIP next to it holds the APK of the last build: both are put
    back afterwards, so the tested GitHub APK stays the one that is published.
    """
    outputs = {slug: stage / slug / f'gentv-tv-{version}.apk' for slug, _ in EXTRA_CHANNELS}
    missing = [(slug, channel) for slug, channel in EXTRA_CHANNELS if not (reuse and outputs[slug].is_file())]
    if not missing:
        return outputs
    shared = (_built_apk(root), root / LICENSE_BUNDLE)
    with tempfile.TemporaryDirectory() as temp:
        kept = [(file, Path(temp) / file.name) for file in shared if file.is_file()]
        for file, copy in kept:
            shutil.copy2(file, copy)
        try:
            for slug, channel in missing:
                built = _build_channel_apk(root, channel, api_base)
                outputs[slug].parent.mkdir(parents=True, exist_ok=True)
                partial = outputs[slug].with_suffix('.part')
                shutil.copy2(built, partial)
                partial.replace(outputs[slug])
        finally:
            for file, copy in kept:
                shutil.copy2(copy, file)
    return outputs


def _verify_apk(
    apk: Path,
    sdk: Path,
    expected_cert: str,
    expected_umeng_sha: str,
    expected_channel: str,
) -> dict:
    apksigner = _find_build_tool(sdk, 'apksigner')
    aapt = _find_build_tool(sdk, 'aapt')

    certs = subprocess.check_output([str(apksigner), 'verify', '--print-certs', str(apk)], text=True)
    assert 'Android Debug' not in certs, f'Refusing debug-signed release ({expected_channel})'
    cert = re.search(r'Signer #1 certificate SHA-256 digest: ([0-9a-f]{64})', certs)[1]
    assert cert == expected_cert, f'Unexpected release certificate for {expected_channel}: {cert}'

    with zipfile.ZipFile(apk) as z:
        dex = b''.join(z.read(n) for n in z.namelist() if re.fullmatch(r'classes[0-9]*\.dex', n))
    assert expected_umeng_sha in {
        hashlib.sha256(k).hexdigest()
        for k in re.findall(rb'(?<![0-9A-Za-z])[0-9A-Fa-f]{24}(?![0-9A-Za-z])', dex)
    }, f'Release APK ({expected_channel}) lacks the configured Umeng AppKey'
    # Some TV firmware has its own Guava on the boot class path, which then replaces ours and stops Home from opening
    # (launcher/app/proguard-rules.pro moves Guava to com.gentv.tv.shaded).
    assert b'Lcom/google/common/' not in dex, (
        f'Release APK ({expected_channel}) still contains classes named com.google.common'
    )

    badging = subprocess.check_output([str(aapt), 'dump', 'badging', str(apk)], text=True)
    identity = re.search(r"package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", badging)
    assert identity and identity[1] == 'com.gentv.tv', f'Invalid package identity for {expected_channel}'
    code, version = int(identity[2]), identity[3]
    assert re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+', version), f'Invalid versionName: {version}'
    min_sdk_match = re.search(r"sdkVersion:'([0-9]+)'", badging)
    assert min_sdk_match, 'Cannot verify TV APK minimum SDK'
    min_sdk = int(min_sdk_match[1])

    xml = subprocess.check_output([str(aapt), 'dump', 'xmltree', str(apk), 'AndroidManifest.xml'], text=True)
    ch_match = re.search(
        r'android:name\([^)]+\)="UMENG_CHANNEL".*?\n\s*A: android:value\([^)]+\)="([^"]+)"',
        xml,
    )
    assert ch_match and ch_match[1] == expected_channel, (
        f'Manifest UMENG_CHANNEL mismatch: expected={expected_channel}, got={ch_match[1] if ch_match else None}'
    )

    size = apk.stat().st_size
    sha = hashlib.sha256(apk.read_bytes()).hexdigest()
    print(f'Verified channel={expected_channel:10s} ver={version}({code}) minSdk={min_sdk} size={size:,} sha256={sha[:16]}...')
    return {
        'channel': expected_channel,
        'versionCode': code,
        'versionName': version,
        'packageName': 'com.gentv.tv',
        'sha256': sha,
        'signingCertificateSha256': cert,
        'minSdk': min_sdk,
        'sizeBytes': size,
    }


def unique_json_keys(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError(f'Duplicate JSON key: {key!r}')
        obj[key] = value
    return obj


def normalize_release_note_newlines(text):
    return re.sub(r'\r\n|[\r\x85\u2028\u2029]', '\n', text)


def load_release_notes(path):
    if path is None:
        return None
    notes = json.loads(path.read_text(encoding='utf-8'), object_pairs_hook=unique_json_keys)
    validate_release_notes(notes)
    normalized = {}
    for language, text in notes.items():
        text = normalize_release_note_newlines(text).strip()
        if text:
            normalized[language] = text
    return normalized


def plain_release_note_line(line):
    def plain(match):
        code = match.group('code')
        if code is not None:
            return code
        return plain_release_note_line(match.group('label') or match.group('bold'))

    return INLINE_RELEASE_MARKDOWN.sub(plain, line)


def clean_release_notes_section(section):
    section = re.sub(r'\A#[ \t]+[^\n]*(?:\n|$)', '', section.strip()).lstrip()
    first, _, remainder = section.partition('\n')
    metadata = plain_release_note_line(first)
    package_metadata = 'com.gentv.tv' in metadata and re.search(r'code\d+', metadata, re.IGNORECASE)
    if metadata.startswith('电视版') or package_metadata:
        section = remainder

    # Match the TV's plain-text release layout: headings sit directly above their bullet list.
    section = re.sub(r'^(#{2,3}[ \t]+[^\n]+)\n(?:[ \t]*\n)+(?=[ \t]*[-*][ \t]+)', r'\1\n', section, flags=re.MULTILINE)
    lines = []
    for line in section.split('\n'):
        line = line.strip()
        line = re.sub(r'^#{2,3}[ \t]+(.*?)(?:[ \t]+#+)?$', r'\1', line)
        line = re.sub(r'^[-*][ \t]+', '• ', line)
        lines.append(plain_release_note_line(line).strip())
    return re.sub(r'\n{3,}', '\n\n', '\n'.join(lines)).strip()


def load_markdown_release_notes(path):
    source = normalize_release_note_newlines(path.read_text(encoding='utf-8-sig'))
    sections = ENGLISH_SUMMARY_HEADING.split(source, maxsplit=1)
    if len(sections) == 2:
        notes = {language: clean_release_notes_section(section) for language, section in zip(('zh', 'en'), sections)}
    else:
        text = clean_release_notes_section(sections[0])
        language = 'zh' if re.search(r'[\u3400-\u4dbf\u4e00-\u9fff\U00020000-\U0002fa1f]', text) else 'en'
        notes = {language: text}
    notes = {language: text for language, text in notes.items() if text}
    validate_release_notes(notes)
    return notes


def matching_release_notes(previous, metadata):
    if not isinstance(previous, dict) or type(previous.get('versionCode')) is not int:
        return None
    digest = previous.get('sha256')
    if previous['versionCode'] != metadata['versionCode'] or not isinstance(digest, str) or digest.lower() != metadata['sha256']:
        return None
    notes = previous.get('releaseNotes')
    if notes is not None:
        validate_release_notes(notes)
    return notes


def recover_release_notes(root, metadata, host, ssh_options):
    read_error = None
    if host:
        path = '/var/lib/gentv-tv/update.json'
        read_manifest = 'sudo -n sh -c ' + shlex.quote(f'if [ -e {path} ]; then cat {path}; fi')
        try:
            current = subprocess.check_output(['ssh', *ssh_options, host, read_manifest], encoding='utf-8')
            previous = json.loads(current) if current.strip() else None
        except (OSError, subprocess.CalledProcessError, ValueError) as error:
            read_error = error
        else:
            notes = matching_release_notes(previous, metadata)
            if notes is not None:
                return notes

    folder = root / 'docs' / 'releases' / ('v' + metadata['versionName'])
    for name in ('config.json', 'github-config.json'):
        try:
            archived = (folder / name).read_text(encoding='utf-8')
        except FileNotFoundError:
            continue
        notes = matching_release_notes(json.loads(archived), metadata)
        if notes is not None:
            return notes
    if read_error is not None:
        raise ValueError('Cannot inspect the current update.json or find matching archived release notes') from read_error
    return None


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--host')
    p.add_argument('--ssh-option', action='append', default=[])
    p.add_argument('--api-base-url', default=os.environ.get('GENTV_API_BASE_URL', ''))
    p.add_argument(
        '--update-prompt',
        choices=UPDATE_PROMPTS,
        default=DEFAULT_UPDATE_PROMPT,
        help='How TVs offer this release: badge (red dot only), standard (default: dismissible, can skip this version), '
             'persistent (dismissible, no skip, again every boot) or force (cannot be dismissed)',
    )
    notes_input = p.add_mutually_exclusive_group()
    notes_input.add_argument('--release-notes-file', type=Path, help='Optional UTF-8 JSON file with zh and/or en release notes')
    notes_input.add_argument('--release-notes-md', type=Path, help='Optional UTF-8 GitHub Release Markdown with an English summary heading')
    p.add_argument('--prepare-only', action='store_true', help='Prepare all 3 channel APKs/manifests without publishing')
    p.add_argument('--github-only', action='store_true', help='Publish GitHub backup without changing the primary server')
    p.add_argument('--server-only', action='store_true', help='Explicit recovery option: publish primary server & channel directories only')
    p.add_argument('--skip-channel-builds', action='store_true', help='Leave out the homepage & emotnstore channels')
    a = p.parse_args()
    root = Path(__file__).resolve().parents[1]
    try:
        release_notes = (load_markdown_release_notes(a.release_notes_md) if a.release_notes_md is not None
                         else load_release_notes(a.release_notes_file))
    except (OSError, ValueError) as error:
        option = '--release-notes-md' if a.release_notes_md is not None else '--release-notes-file'
        p.error(f'{option}: {error}')

    if not a.prepare_only and not a.github_only and not a.host:
        p.error('--host is required for primary publication')
    if not a.prepare_only and not a.server_only and not shutil.which('gh'):
        p.error('GitHub CLI authentication is required; use --prepare-only to generate files')
    if a.api_base_url and not re.fullmatch(r'https://[A-Za-z0-9.-]+(?::[0-9]+)?/(?:[A-Za-z0-9._~-]+/)*', a.api_base_url):
        p.error('API base must be HTTPS and end in /')
    if not a.prepare_only and not a.github_only and not a.api_base_url:
        p.error('Configure --api-base-url or GENTV_API_BASE_URL')
    # The channel APKs live on the primary server only.
    with_channels = not a.skip_channel_builds and not a.github_only
    if with_channels and not a.api_base_url:
        p.error('Channel downloads need --api-base-url or GENTV_API_BASE_URL; use --skip-channel-builds to leave them out')
    if not a.prepare_only and subprocess.check_output(['git', 'status', '--porcelain'], cwd=root, text=True).strip():
        p.error('Commit release source changes before publishing; private keys and build output must remain ignored')

    options = ['-o', 'BatchMode=yes', '-o', 'ConnectTimeout=15']
    for option in a.ssh_option:
        options += ['-o', option]

    sdk = Path(os.environ['ANDROID_HOME'])
    gradlew = root / ('launcher/gradlew.bat' if os.name == 'nt' else 'launcher/gradlew')
    expected_out = subprocess.check_output(
        [str(gradlew), '-p', str(root / 'launcher'), '--offline', '--no-daemon', '-q',
         ':app:releaseCertificateSha256', ':app:releaseUmengAppKeySha256'],
        text=True,
    )
    cert_m = re.search(r'GENTV_RELEASE_CERT=([0-9a-f]{64})', expected_out)
    umeng_m = re.search(r'GENTV_UMENG_KEY_SHA256=([0-9a-f]{64})', expected_out)
    assert cert_m, 'Formal release certificate is not configured'
    assert umeng_m, 'Umeng AppKey is not configured'
    expected_cert, expected_umeng_sha = cert_m[1], umeng_m[1]

    api_base = a.api_base_url
    default_apk = _built_apk(root)
    if not default_apk.is_file():
        _build_channel_apk(root, 'GenTV_TV', api_base)
    primary_info = _verify_apk(default_apk, sdk, expected_cert, expected_umeng_sha, 'GenTV_TV')
    version = primary_info['versionName']
    code = primary_info['versionCode']

    channel_artifacts: list[dict] = []
    if with_channels:
        source = _source_id(root)
        stage = root / 'work/tv-release-channels' / f'{version}-{source}'
        apks = _channel_apks(root, stage, version, api_base, reuse=not source.endswith('-dirty'))
        for slug, channel_name in EXTRA_CHANNELS:
            info = _verify_apk(apks[slug], sdk, expected_cert, expected_umeng_sha, channel_name)
            assert (info['versionName'], info['versionCode']) == (version, code), f'Version mismatch across channels: {slug}'
            apk_name = apks[slug].name
            manifest = {
                **info,
                'url': f'{api_base}{slug}/{apk_name}',
                'latestUrl': f'{api_base}{slug}/latest.apk',
            }
            (apks[slug].parent / 'latest.json').write_text(json.dumps(manifest, indent=2) + '\n', encoding='utf-8')
            channel_artifacts.append({
                'slug': slug,
                'channel': channel_name,
                'apk': apks[slug],
                'apk_name': apk_name,
                'manifest': manifest,
            })

    name = f'gentv-tv-{version}.apk'
    metadata = dict(
        versionCode=code,
        versionName=version,
        packageName='com.gentv.tv',
        url=api_base + 'releases/' + name,
        sha256=primary_info['sha256'],
        signingCertificateSha256=primary_info['signingCertificateSha256'],
        minSdk=primary_info['minSdk'],
        sizeBytes=primary_info['sizeBytes'],
        **release_policy(a.update_prompt),
    )
    try:
        if a.server_only and release_notes is None:
            release_notes = recover_release_notes(root, metadata, None if a.prepare_only else a.host, options)
        if release_notes is not None:
            metadata['releaseNotes'] = release_notes
        primary_manifest = serialize_manifest(metadata)
        backup, assets = prepare(
            default_apk,
            metadata,
            root / 'work' / 'tv-release-github' / version,
            root / LICENSE_BUNDLE,
        )
    except (OSError, ValueError) as error:
        p.error(str(error))
    print('Update prompt level: ' + a.update_prompt)
    print('Prepared GitHub APK and config.json: ' + str(assets[1].parent))
    if channel_artifacts:
        print('Prepared channel APKs: ' + ', '.join(f"{x['slug']} -> {x['apk'].parent}" for x in channel_artifacts))
    if a.prepare_only:
        sys.exit(0)
    if not a.server_only:
        publish(backup, assets)
    if a.github_only:
        sys.exit(0)

    # Upload primary GitHub/in-app APK
    subprocess.run(['scp', *options, str(default_apk), a.host + ':/var/tmp/' + name], check=True)
    # Upload channel APKs (homepage, emotnstore)
    for item in channel_artifacts:
        remote_tmp = f"/var/tmp/gentv-tv-{item['slug']}-{version}.apk"
        subprocess.run(['scp', *options, str(item['apk']), a.host + ':' + remote_tmp], check=True)

    channel_blocks = []
    for item in channel_artifacts:
        slug = item['slug']
        apk_name = item['apk_name']
        c_sha = item['manifest']['sha256']
        c_manifest = json.dumps(item['manifest'], separators=(',', ':'))
        remote_tmp = f'/var/tmp/gentv-tv-{slug}-{version}.apk'
        channel_blocks.append(f'''
c_src={shlex.quote(remote_tmp)}
c_dir=/var/lib/gentv-tv/{slug}
c_dst="$c_dir/{apk_name}"
sudo -n install -d -m 755 "$c_dir"
printf '%s  %s\\n' {shlex.quote(c_sha)} "$c_src" | sha256sum -c -
if sudo -n test -f "$c_dst"; then
  printf '%s  %s\\n' {shlex.quote(c_sha)} "$c_dst" | sudo -n sha256sum -c -
else
  sudo -n install -m 644 "$c_src" "$c_dst"
fi
sudo -n install -m 644 "$c_src" "$c_dir/latest.apk.next"
sudo -n mv "$c_dir/latest.apk.next" "$c_dir/latest.apk"
printf %s {shlex.quote(c_manifest)} | sudo -n tee "$c_dir/latest.json.next" >/dev/null
sudo -n mv "$c_dir/latest.json.next" "$c_dir/latest.json"
rm -f "$c_src"
''')

    script = '''set -eu
src=/var/tmp/NAME
dst=/var/lib/gentv-tv/releases/NAME
sudo -n install -d -m 755 /var/lib/gentv-tv/releases
printf '%s  %s\\n' SHA "$src" | sha256sum -c -
if sudo -n test -f "$dst"; then
  printf '%s  %s\\n' SHA "$dst" | sudo -n sha256sum -c -
else sudo -n install -m 644 "$src" "$dst"; fi
if ! sudo -n test -e /var/lib/gentv-tv/update-legacy.json && sudo -n test -f /var/lib/gentv-tv/update.json; then
  sudo -n cp /var/lib/gentv-tv/update.json /var/lib/gentv-tv/update-legacy.json
fi
printf %s MANIFEST | sudo -n tee /var/lib/gentv-tv/update.json.next >/dev/null
sudo -n mv /var/lib/gentv-tv/update.json.next /var/lib/gentv-tv/update.json
rm -f "$src"
'''.replace('NAME', name).replace('SHA', shlex.quote(primary_info['sha256'])).replace(
        'MANIFEST', shlex.quote(primary_manifest)
    ) + '\n'.join(channel_blocks)

    subprocess.run(['ssh', *options, a.host, 'sh -s'], input=script, text=True, check=True)
    summary = {
        'primary': metadata,
        'channels': {item['slug']: item['manifest'] for item in channel_artifacts},
    }
    print(json.dumps(summary, indent=2))


if __name__ == '__main__':
    main()
