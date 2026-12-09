#!/usr/bin/env python3
"""Convert the approved GenTV SVGs to native Android vectors and their PNG fallbacks.

Sources: launcher/app/src/main/artwork/ic_gentv.svg (the TV app icon: a rounded background rect, then the mark),
banner.svg (the mark beside the "GenTV" wordmark) and phone/app/src/main/artwork/ic_gentv.svg (the phone
companion's icon, same structure). Text is turned into outlines with fontTools; the
wordmark uses Roboto Bold (Apache License 2.0), so pass its file with --font. The PNG fallbacks
(mipmap-nodpi/ic_launcher.png for Android 4.x, drawable-nodpi/banner.png) are rendered with headless
Chrome; --no-png skips them.
"""
from pathlib import Path
import argparse, copy, os, re, subprocess, tempfile, xml.etree.ElementTree as E
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

root = Path(__file__).resolve().parents[1]
res = root / 'launcher/app/src/main/res'
art = root / 'launcher/app/src/main/artwork'
phone_res = root / 'phone/app/src/main/res'
phone_art = root / 'phone/app/src/main/artwork'
A = 'http://schemas.android.com/apk/res/android'
AA = 'http://schemas.android.com/aapt'
S = 'http://www.w3.org/2000/svg'
E.register_namespace('android', A)
E.register_namespace('aapt', AA)
E.register_namespace('', S)
p = argparse.ArgumentParser()
p.add_argument('--font', required=True, help='Roboto-Bold.ttf, for the banner wordmark')
p.add_argument('--font-index', type=int, default=0)
p.add_argument('--chrome', default='/Applications/Google Chrome.app/Contents/MacOS/Google Chrome')
p.add_argument('--no-png', action='store_true')
args = p.parse_args()
font = TTFont(args.font, fontNumber=args.font_index)
glyphs = font.getGlyphSet()
cmap = font.getBestCmap()
upem = font['head'].unitsPerEm


def tag(n): return n.tag.split('}')[-1]
def attrs(**values): return {f'{{{A}}}{k}': str(v) for k, v in values.items()}


def vector(w=108, h=108, dw=None, dh=None):
    return E.Element('vector', attrs(width=f'{dw or w}dp', height=f'{dh or h}dp', viewportWidth=w, viewportHeight=h))


def write(path, node):
    E.indent(node, space='    ')
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated from the approved GenTV artwork by '
                    'tools/generate_tv_branding.py. -->\n' + E.tostring(node, encoding='unicode') + '\n')


def rect_path(n):
    x, y, w, h, r = [float(n.get(k, '0')) for k in ('x', 'y', 'width', 'height', 'rx')]
    if not r: return f'M{x},{y}h{w}v{h}h{-w}Z'
    return (f'M{x+r},{y} H{x+w-r} Q{x+w},{y} {x+w},{y+r} V{y+h-r} Q{x+w},{y+h} {x+w-r},{y+h} '
            f'H{x+r} Q{x},{y+h} {x},{y+h-r} V{y+r} Q{x},{y} {x+r},{y} Z')


def outline_text(n):
    """Replaces an SVG <text> (one run, one fill) with a <g> of glyph-outline paths, in place."""
    x, y = float(n.get('x')), float(n.get('y'))
    size = float(n.get('font-size'))
    spacing = float(n.get('letter-spacing', '0'))
    scale = size / upem
    g = E.Element(f'{{{S}}}g')
    for char in n.text or '':
        name = cmap[ord(char)]
        pen = SVGPathPen(glyphs)
        glyphs[name].draw(TransformPen(pen, (scale, 0, 0, -scale, x, y)))
        if pen.getCommands():
            E.SubElement(g, f'{{{S}}}path', {'d': pen.getCommands(), 'fill': n.get('fill')})
        x += glyphs[name].width * scale + spacing
    return g


def flatten(svg):
    """The artwork with every <text> turned into outlines: what the vectors and PNGs are both made from."""
    svg = copy.deepcopy(svg)
    for parent in list(svg.iter()):
        for i, child in enumerate(list(parent)):
            if tag(child) == 'text':
                parent.remove(child)
                parent.insert(i, outline_text(child))
    return svg


def wrap(parent, transform):
    """Nested <group>s, outermost first, that apply an SVG transform list."""
    for op, raw in re.findall(r'(translate|scale|rotate)\(([^)]+)\)', transform or ''):
        v = [float(s) for s in re.split(r'[ ,]+', raw.strip())]
        if op == 'translate':
            parent = E.SubElement(parent, 'group', attrs(translateX=v[0], translateY=v[1] if len(v) > 1 else 0))
        elif op == 'scale':
            parent = E.SubElement(parent, 'group', attrs(scaleX=v[0], scaleY=v[1] if len(v) > 1 else v[0]))
        else:
            parent = E.SubElement(parent, 'group', attrs(rotation=v[0], pivotX=v[1] if len(v) > 1 else 0,
                                                         pivotY=v[2] if len(v) > 2 else 0))
    return parent


def append(parent, n, gradients, mono=False):
    kind = tag(n)
    if kind in ('defs', 'title'): return
    if kind == 'g':
        g = wrap(parent, n.get('transform'))
        for child in n: append(g, child, gradients, mono)
        return
    if kind not in ('path', 'rect'): raise ValueError(kind)
    parent = wrap(parent, n.get('transform'))
    path = E.SubElement(parent, 'path', attrs(pathData=n.get('d') if kind == 'path' else rect_path(n)))
    value = n.get('fill', 'black')
    if mono:
        path.set(f'{{{A}}}fillColor', '#FFFFFF')
        return
    if value.startswith('url('):
        g = gradients[value[5:-1]]
        x1, y1, x2, y2 = (float(g.get(k, d)) for k, d in (('x1', '0'), ('y1', '0'), ('x2', '1'), ('y2', '0')))
        if g.get('gradientUnits') != 'userSpaceOnUse':
            if kind != 'rect': raise ValueError('objectBoundingBox gradients are only supported on rects')
            x, y, w, h = (float(n.get(k, '0')) for k in ('x', 'y', 'width', 'height'))
            x1, y1, x2, y2 = x + w * x1, y + h * y1, x + w * x2, y + h * y2
        fill = E.SubElement(path, f'{{{AA}}}attr', {'name': 'android:fillColor'})
        gradient = E.SubElement(fill, 'gradient', attrs(startX=round(x1, 4), startY=round(y1, 4), endX=round(x2, 4),
                                                         endY=round(y2, 4), type='linear'))
        for stop in g:
            E.SubElement(gradient, 'item', attrs(offset=stop.get('offset', '0'), color=stop.get('stop-color')))
    else:
        path.set(f'{{{A}}}fillColor', {'white': '#FFFFFF', 'black': '#000000', 'none': '#00000000'}.get(value, value))
    if n.get('opacity'): path.set(f'{{{A}}}fillAlpha', n.get('opacity'))


def gradients_of(svg): return {e.get('id'): e for e in svg.iter() if tag(e) == 'linearGradient'}


def drawn(svg): return [n for n in svg if tag(n) not in ('defs', 'title')]


def render_png(svg, out, width, height):
    """Rasterises a flattened SVG at width x height with headless Chrome, keeping transparency."""
    svg = copy.deepcopy(svg)
    svg.set('width', str(width))
    svg.set('height', str(height))
    with tempfile.TemporaryDirectory() as tmp:
        page = Path(tmp) / 'page.html'
        page.write_text('<!doctype html><style>html,body{margin:0;background:transparent;overflow:hidden}'
                        'svg{display:block}</style>' + E.tostring(svg, encoding='unicode'))
        shot = Path(tmp) / 'shot.png'
        subprocess.run([args.chrome, '--headless=new', '--disable-gpu', '--hide-scrollbars',
                        '--force-device-scale-factor=1', '--default-background-color=00000000',
                        f'--window-size={width},{height}', f'--screenshot={shot}', page.as_uri()],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, env=dict(os.environ))
        from PIL import Image
        Image.open(shot).convert('RGBA').crop((0, 0, width, height)).save(out, optimize=True)


def app_icon(artwork, res_dir, adaptive_name, legacy_paths):
    """The full icon (legacy_paths), its adaptive layers and the adaptive icons, from one icon artwork."""
    icon = flatten(E.parse(artwork).getroot())
    grads = gradients_of(icon)
    background_rect, *mark = drawn(icon)
    legacy = vector()
    for n in drawn(icon): append(legacy, n, grads)
    for path in legacy_paths: write(res_dir / path, legacy)
    background = vector()
    full = E.Element(f'{{{S}}}rect', {'width': '108', 'height': '108', 'fill': background_rect.get('fill')})
    append(background, full, grads)
    write(res_dir / 'drawable/ic_gentv_background.xml', background)
    foreground = vector()
    for n in mark: append(foreground, n, grads)
    write(res_dir / 'drawable/ic_gentv_foreground.xml', foreground)
    mono = vector()
    for n in mark: append(mono, n, grads, mono=True)
    write(res_dir / 'drawable/ic_gentv_monochrome.xml', mono)
    for version in (26, 33):
        node = E.Element('adaptive-icon')
        E.SubElement(node, 'background', attrs(drawable='@drawable/ic_gentv_background'))
        E.SubElement(node, 'foreground', attrs(drawable='@drawable/ic_gentv_foreground'))
        if version == 33: E.SubElement(node, 'monochrome', attrs(drawable='@drawable/ic_gentv_monochrome'))
        write(res_dir / f'mipmap-anydpi-v{version}/{adaptive_name}.xml', node)
    return icon


icon = app_icon(art / 'ic_gentv.svg', res, 'ic_launcher', ['drawable/ic_gentv.xml', 'mipmap-anydpi-v24/ic_launcher.xml'])
# Frame the same mark closely for the inline home header, without the adaptive icon's padding.
header_mark = vector(48, 50, 23, 24)
header_mark_group = E.SubElement(header_mark, 'group', attrs(translateX=-30, translateY=-29))
for node in drawn(icon)[1:]:
    append(header_mark_group, node, {}, mono=True)
write(res / 'drawable/ic_home_brand_mark.xml', header_mark)
# The phone companion (Android 8+) shares the mark: vectors only, no PNG fallback.
app_icon(phone_art / 'ic_gentv.svg', phone_res, 'ic_gentv', ['drawable/ic_gentv.xml'])

banner = flatten(E.parse(art / 'banner.svg').getroot())
out = vector(640, 360, 320, 180)
for n in drawn(banner): append(out, n, gradients_of(banner))
write(res / 'drawable/banner.xml', out)

if not args.no_png:
    render_png(icon, res / 'mipmap-nodpi/ic_launcher.png', 256, 256)
    render_png(banner, res / 'drawable-nodpi/banner.png', 640, 360)
