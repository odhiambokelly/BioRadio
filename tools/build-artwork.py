"""Builds the station artwork used by the Android app (Android Auto, lock screen, Bluetooth screens).

For every station in index.html it writes android/app/src/main/assets/art/<name>.webp: a bright,
opaque 512 x 512 picture. Car screens darken artwork behind the text and stretch small images, so a
tiny 96 px logo looks dim and blurry; a large logo on a light, solid background stays clear.

Sources, best first:
  logos-hd/<name>.png   high-resolution logo (optional)
  logos/<name>.webp     the website's 96 x 96 logo
  none                  a coloured tile with the station's initials and name

Run after adding stations or logos (needs Python 3 with Pillow: pip install pillow):
  python tools/build-artwork.py
then run tools/export-android-stations.ps1.
"""
import json, os, re, sys, zlib
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SIZE = 512
OUT = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'assets', 'art')
TILE_COLOURS = ['#0b7f7c', '#c2410c', '#1d4ed8', '#7c3aed', '#be123c', '#047857', '#b45309', '#0e7490', '#9333ea', '#15803d']


def long_path(p):
    """Windows needs the \\\\?\\ prefix for paths longer than 260 characters."""
    p = os.path.abspath(p)
    if os.name == 'nt' and not p.startswith('\\\\?\\'):
        return '\\\\?\\' + p
    return p


def slug(text):
    return re.sub(r'[^a-z0-9]+', '-', text.lower()).strip('-')


def art_name(cc, station):
    """Same rule as tools/export-android-stations.ps1."""
    if station[4]:
        return re.sub(r'\.[a-z]+$', '', station[4])
    return cc.lower() + '-' + slug(station[0])


def load_stations():
    html = open(os.path.join(ROOT, 'index.html'), encoding='utf8').read()
    raw = re.search(r'<script id="stationData" type="application/json">(.*?)</script>', html, re.S).group(1)
    return json.loads(raw.replace('<\\/', '</'))


def font(size, bold=True):
    names = ['arialbd.ttf', 'DejaVuSans-Bold.ttf', 'LiberationSans-Bold.ttf'] if bold else ['arial.ttf', 'DejaVuSans.ttf']
    dirs = [os.path.join(os.environ.get('WINDIR', 'C:\\Windows'), 'Fonts'), '/usr/share/fonts/truetype/dejavu', '/usr/share/fonts/truetype/liberation', '/Library/Fonts']
    for d in dirs:
        for n in names:
            p = os.path.join(d, n)
            if os.path.exists(p):
                return ImageFont.truetype(p, size)
    return ImageFont.load_default()


def wrap(d, words, f, width):
    lines, cur = [], ''
    for w in words:
        t = (cur + ' ' + w).strip()
        if cur and d.textlength(t, font=f) > width:
            lines.append(cur)
            cur = w
        else:
            cur = t
    if cur:
        lines.append(cur)
    return lines


def tile(name, freq):
    """No logo: the station name in large white letters on a strong colour, readable at a glance in a car."""
    colour = TILE_COLOURS[zlib.crc32(name.encode()) % len(TILE_COLOURS)]
    im = Image.new('RGB', (SIZE, SIZE), colour)
    d = ImageDraw.Draw(im)
    words = name.split()
    box_w, box_h = SIZE - 64, SIZE * 0.62
    for fs in range(150, 30, -4):
        f = font(fs)
        lines = wrap(d, words, f, box_w)
        line_h = fs * 1.08
        if len(lines) <= 3 and all(d.textlength(l, font=f) <= box_w for l in lines) and line_h * len(lines) <= box_h:
            break
    top = SIZE * 0.44 - line_h * len(lines) / 2
    for i, l in enumerate(lines):
        d.text((SIZE / 2, top + line_h * (i + 0.5)), l, font=f, fill='white', anchor='mm')
    if freq:
        d.text((SIZE / 2, SIZE * 0.86), freq, font=font(40, bold=False), fill='white', anchor='mm')
    return im


def border_colour(im):
    """Median colour of the outer 3 % of an opaque image, or None if the border is not one colour."""
    w, h = im.size
    m = max(1, round(min(w, h) * 0.03))
    rgb = im.convert('RGB')
    strips = [rgb.crop((0, 0, w, m)), rgb.crop((0, h - m, w, h)), rgb.crop((0, 0, m, h)), rgb.crop((w - m, 0, w, h))]
    px = [p for s in strips for p in (s.get_flattened_data() if hasattr(s, "get_flattened_data") else s.getdata())]
    med = tuple(sorted(c[i] for c in px)[len(px) // 2] for i in range(3))
    close = sum(1 for c in px if max(abs(c[i] - med[i]) for i in range(3)) < 28)
    return med if close / len(px) > 0.9 else None


def from_logo(src):
    im = Image.open(src)
    im.load()
    im = im.convert('RGBA')
    alpha = im.getchannel('A')
    transparent = alpha.getextrema()[0] < 250
    if transparent:
        bbox = alpha.point(lambda a: 255 if a > 16 else 0).getbbox()
        if bbox:
            im = im.crop(bbox)
        opaque = [p[:3] for p in (im.get_flattened_data() if hasattr(im, "get_flattened_data") else im.getdata()) if p[3] > 128]
        lum = sum(0.2126 * r + 0.7152 * g + 0.0722 * b for r, g, b in opaque) / max(1, len(opaque))
        bg = (24, 40, 64) if lum > 215 else (255, 255, 255)  # white logos need a dark tile to be seen
        fill = 0.82
    else:
        bg = border_colour(im)
        if bg is None:
            bg = (255, 255, 255)
            fill = 1.0 if abs(im.width - im.height) <= 2 else 0.86  # square logos fill the whole picture
        else:
            # Cut away the plain margin around the logo so the logo itself fills the picture.
            rgb = im.convert('RGB')
            mask = Image.eval(ImageChops.difference(rgb, Image.new('RGB', rgb.size, bg)).convert('L'), lambda v: 255 if v > 30 else 0)
            box = mask.getbbox()
            if box:
                im = im.crop(box)
            inner = border_colour(im) if min(im.size) >= 8 else None
            if inner is not None and abs(im.width - im.height) <= max(2, im.width // 20):
                bg, fill = inner, 1.0  # the logo is a coloured square or circle tile: let it fill everything
            else:
                fill = 0.84
    w, h = im.size
    k = SIZE * fill / max(w, h)
    nw, nh = max(1, round(w * k)), max(1, round(h * k))
    big = im.resize((nw, nh), Image.LANCZOS)
    if k > 2:  # upscaled small logo: restore edge crispness
        big = big.filter(ImageFilter.UnsharpMask(radius=2, percent=80, threshold=2))
    canvas = Image.new('RGB', (SIZE, SIZE), bg)
    canvas.paste(big, ((SIZE - nw) // 2, (SIZE - nh) // 2), big)
    return canvas


def main():
    os.makedirs(long_path(OUT), exist_ok=True)
    data = load_stations()
    made, tiles, names = 0, 0, set()
    for g in data:
        for s in g['s']:
            name = art_name(g['cc'], s)
            if name in names:
                print('duplicate artwork name', name, file=sys.stderr)
            names.add(name)
            hd = os.path.join(ROOT, 'logos-hd', name + '.png')
            web = os.path.join(ROOT, 'logos', s[4]) if s[4] else None
            if os.path.exists(hd):
                art = from_logo(hd)
            elif web and os.path.exists(web):
                art = from_logo(web)
            else:
                art = tile(s[0], s[2])
                tiles += 1
            art.save(long_path(os.path.join(OUT, name + '.webp')), 'WEBP', quality=88, method=6)
            made += 1
    # Remove artwork for stations that no longer exist.
    for f in os.listdir(long_path(OUT)):
        if f.endswith('.webp') and f[:-5] not in names:
            os.remove(long_path(os.path.join(OUT, f)))
    print(f'{made} artworks written to android/app/src/main/assets/art ({tiles} name tiles, {made - tiles} logos)')


if __name__ == '__main__':
    main()
