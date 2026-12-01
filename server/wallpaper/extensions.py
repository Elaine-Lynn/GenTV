"""Gen Extensions catalogue: the reviewed GHCP 1 apps the TV's Gen Extensions page lists.

``extensions/catalog.json`` is the source of truth and ships with each deployment, so every listed
app is reviewed in Git. Screenshots sit next to it and are real captures of the app on a GenTV home
screen; ``manifest()`` turns their names into content-versioned URLs. Entries whose screenshots are
missing are left out rather than shown with stand-in art.
"""
import hashlib
import json
import os
import re
from pathlib import Path
from urllib.parse import quote

ROOT = Path(os.environ.get('EXTENSIONS_DIR', Path(__file__).parent / 'extensions')).resolve()
MAX_CATALOG_BYTES = 256 * 1024
MAX_IMAGE_BYTES = 2 * 1024 * 1024
MAX_ENTRIES = 100
MAX_SCREENSHOTS = 6
IMAGE_TYPES = {'.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp'}
FILE_NAME = re.compile(r'[a-z0-9][a-z0-9._-]{0,94}\.(?:jpg|jpeg|png|webp)')
ID = re.compile(r'[a-z0-9][a-z0-9-]{0,63}')
PACKAGE = re.compile(r'[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+')
SOURCES = ('official', 'community')
TEXT_LIMITS = {'name': 40, 'summary': 120, 'description': 600, 'author': 60}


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


def _entry(raw, base, root):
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
    return result


def manifest(base, root=None):
    """The public catalogue; invalid entries are skipped so one bad edit never hides the rest."""
    root = Path(root or ROOT)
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
            entry = _entry(item, base.rstrip('/'), root)
        except (OSError, ValueError):
            continue
        if entry['id'] in seen or entry['package'] in seen:
            continue
        seen.update((entry['id'], entry['package']))
        result.append(entry)
    return {'extensions': result}
