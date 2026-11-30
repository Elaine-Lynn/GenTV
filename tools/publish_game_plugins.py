#!/usr/bin/env python3
"""Publish verified game plugins from a trusted GitHub Actions push or manual run.

Run without --publish to prepare and validate files locally. APKs stay outside Git.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from urllib.request import urlopen


REPO = 'Elaine-Lynn/GenTV'
CERTIFICATE = '8d5b5378f9056880f3036d44bc2f4a48322141fbb8d8bc91951d61a4652d997f'
ROOT = Path(__file__).resolve().parents[1]


def run(*args, cwd=None):
    return subprocess.check_output(args, cwd=cwd, text=True).strip()


def check_asset(manifest, apk, tag):
    plugin = manifest['plugin']
    expected = f'https://github.com/{REPO}/releases/download/{tag}/{apk.name}'
    if (manifest['signingCertificateSha256'] != CERTIFICATE or plugin['url'] != expected
            or plugin['name'] != apk.name or plugin['sizeBytes'] != apk.stat().st_size
            or plugin['sha256'] != hashlib.sha256(apk.read_bytes()).hexdigest()):
        raise ValueError(f'Invalid release manifest for {apk.name}')


def prepare(folder):
    output = folder / 'github'
    releases = {}
    for abi in ('armeabi-v7a', 'arm64-v8a'):
        source = folder / 'latest' / abi / 'manifest.json'
        manifest = json.loads(source.read_text(encoding='utf-8'))
        if not re.fullmatch(r'\d+\.\d+\.\d+', manifest['versionName']):
            raise ValueError('Invalid foundation version')
        tag = 'game-runtime-v' + manifest['versionName']
        apk = folder / str(manifest['versionCode']) / abi / manifest['plugin']['name']
        check_asset(manifest, apk, tag)
        target = output / tag
        target.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(apk, target / apk.name)
        shutil.copyfile(source, target / f'manifest-{abi}.json')
        releases.setdefault(tag, []).append(apk.name)
    if len(releases) != 1:
        raise ValueError('Foundation ABIs have different versions')
    runtime_tag = next(iter(releases))
    source = folder / 'games/kart/latest/manifest.json'
    manifest = json.loads(source.read_text(encoding='utf-8'))
    if not re.fullmatch(r'\d+\.\d+\.\d+', manifest['versionName']):
        raise ValueError('Invalid kart version')
    tag = 'game-kart-v' + manifest['versionName']
    apk = folder / 'games/kart' / str(manifest['versionCode']) / manifest['plugin']['name']
    check_asset(manifest, apk, tag)
    target = output / tag
    target.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(apk, target / apk.name)
    shutil.copyfile(source, target / 'manifest.json')
    releases[tag] = [apk.name]
    for tag in releases:
        target = output / tag
        shutil.copyfile(ROOT / 'THIRD_PARTY_NOTICES.md', target / 'THIRD_PARTY_NOTICES.md')
        if tag == runtime_tag:
            shutil.copyfile(ROOT / 'licenses/Mozilla-MPL-2.0.txt', target / 'Mozilla-MPL-2.0.txt')
        files = sorted(p for p in target.iterdir() if p.name != 'SHA256SUMS.txt' and p.is_file())
        (target / 'SHA256SUMS.txt').write_text(''.join(
            f'{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}\n' for p in files), encoding='utf-8')
    return [output / tag for tag in releases]


def publish_release(folder, target):
    tag = folder.name
    # Distinguish a missing release from authentication/network failures.
    releases = json.loads(run('gh', 'api', '--paginate', '--slurp', f'repos/{REPO}/releases?per_page=100'))
    existing = next((item for page in releases for item in page if item['tag_name'] == tag), None)
    if existing is None:
        run('gh', 'release', 'create', tag, '--repo', REPO, '--target', target,
            '--draft', '--latest=false', '--title', tag,
            '--notes', '免系统安装的游戏插件；下载后由 GenTV 校验并动态加载。基础组件与赛车插件分别更新。')
    with tempfile.TemporaryDirectory() as temporary:
        for file in sorted(folder.iterdir()):
            if not file.is_file():
                continue
            assets = json.loads(run('gh', 'release', 'view', tag, '--repo', REPO, '--json', 'assets'))['assets']
            if not any(item['name'] == file.name for item in assets):
                if existing is not None and not existing['draft']:
                    raise ValueError(f'Refusing to modify public release {tag}')
                run('gh', 'release', 'upload', tag, str(file), '--repo', REPO)
            run('gh', 'release', 'download', tag, '--repo', REPO, '--pattern', file.name, '--dir', temporary)
            if (Path(temporary) / file.name).read_bytes() != file.read_bytes():
                raise ValueError(f'Immutable release differs: {tag}/{file.name}; increase the plugin version')
    if existing is None or existing['draft']:
        run('gh', 'release', 'edit', tag, '--repo', REPO, '--draft=false', '--latest=false')
    # Check the actual public APK URL before publishing any update JSON.
    for file in folder.glob('*.apk'):
        with urlopen(f'https://github.com/{REPO}/releases/download/{tag}/{file.name}', timeout=120) as response:
            digest = hashlib.sha256()
            for chunk in iter(lambda: response.read(1024 * 1024), b''):
                digest.update(chunk)
        if digest.hexdigest() != hashlib.sha256(file.read_bytes()).hexdigest():
            raise ValueError(f'Public download verification failed: {file.name}')
    print(f'Published and verified: https://github.com/{REPO}/releases/tag/{tag}', flush=True)


def update_backup(folder):
    # A separate clone leaves the build checkout untouched and preserves config.json.
    with tempfile.TemporaryDirectory() as temporary:
        checkout = Path(temporary) / 'manifests'
        run('git', 'clone', '--depth', '1', '--branch', 'update-manifest',
            f'https://github.com/{REPO}.git', str(checkout))
        destination = checkout / 'game-runtime'
        for relative in ('latest/armeabi-v7a/manifest.json', 'latest/arm64-v8a/manifest.json',
                         'games/kart/latest/manifest.json'):
            previous = destination / relative
            if previous.is_file():
                old = json.loads(previous.read_text(encoding='utf-8'))
                new = json.loads((folder / relative).read_text(encoding='utf-8'))
                if (old['versionCode'] > new['versionCode']
                        or old['versionCode'] == new['versionCode']
                        and old.get('plugin', {}).get('sha256') != new['plugin']['sha256']):
                    raise ValueError(f'Refusing to downgrade or replace an existing version: {relative}')
        shutil.copytree(folder / 'latest', destination / 'latest', dirs_exist_ok=True)
        shutil.copytree(folder / 'games/kart/latest', destination / 'games/kart/latest', dirs_exist_ok=True)
        shutil.copyfile(ROOT / 'server/wallpaper/game-catalog.json', destination / 'catalog.json')
        run('git', 'add', 'game-runtime', cwd=checkout)
        if not run('git', 'diff', '--cached', '--name-only', cwd=checkout):
            print('Backup manifests are already current.')
            return
        run('git', 'config', 'user.name', 'github-actions[bot]', cwd=checkout)
        run('git', 'config', 'user.email', '41898282+github-actions[bot]@users.noreply.github.com', cwd=checkout)
        run('git', 'commit', '-m', 'Launcher: Publish independently updated game plugins', cwd=checkout)
        # No force-push: concurrent updates cannot silently overwrite app update metadata.
        run('git', 'push', 'origin', 'HEAD:update-manifest', cwd=checkout)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--package-dir', type=Path, required=True)
    parser.add_argument('--publish', action='store_true')
    parser.add_argument('--target')
    args = parser.parse_args()
    folders = prepare(args.package_dir.resolve())
    if args.publish:
        if not args.target or not re.fullmatch(r'[0-9a-f]{40}', args.target):
            parser.error('--publish requires an exact --target commit SHA')
        for release in folders:
            publish_release(release, args.target)
        run('gh', 'auth', 'setup-git')
        update_backup(args.package_dir.resolve())
    else:
        print('\n'.join(str(folder) for folder in folders))
