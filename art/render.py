"""E2 TV logo from 3D scene.html to icon, TV menu tile and splash.
Run python art/render.py ["Title"]   (requires Chrome, Pillow and numpy)"""
import os, subprocess, sys, tempfile
import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, '..', 'app', 'src', 'main', 'res')
CHROME = r'C:\Program Files\Google\Chrome\Application\chrome.exe'
NAME = sys.argv[1] if len(sys.argv) > 1 else 'Enigma TV'
rng = np.random.default_rng(7)


def scene(w, h, z):
    """Render a frame with transparent background."""
    tmp = tempfile.mkdtemp()
    out = os.path.join(tmp, 's.png')
    url = 'file:///' + os.path.join(HERE, 'scene.html').replace('\\', '/') + f'?n={h}&w={w}&z={z}'
    subprocess.run([CHROME, '--headless=new', '--user-data-dir=' + tmp, '--no-first-run', '--hide-scrollbars', '--default-background-color=00000000',
                    '--use-angle=d3d11', '--virtual-time-budget=60000', f'--window-size={w},{h}', '--screenshot=' + out, url],
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=180, check=True)
    return Image.open(out).convert('RGBA')


def bloom(im, r=26, k=.55):
    """Add glow around highlights."""
    rgb = Image.composite(im.convert('RGB'), Image.new('RGB', im.size), im.getchannel('A'))
    hot = rgb.point(lambda v: max(0, int((v - 150) * 2.4)))
    g = Image.blend(hot.filter(ImageFilter.GaussianBlur(r)), hot.filter(ImageFilter.GaussianBlur(r * 3)), .5).point(lambda v: int(v * k))
    out = ImageChops.add(rgb, g)
    a = np.maximum(np.asarray(im.getchannel('A')), np.asarray(g).max(axis=2))
    return out, Image.fromarray(a.astype('uint8'))


def over(bg, im, at, r=26, k=.55):
    """Composite glowing object onto background."""
    layer = Image.new('RGBA', bg.size)
    layer.paste(im, at)
    rgb, _ = bloom(layer, r, k)
    base = bg.convert('RGB')
    base = Image.composite(layer.convert('RGB'), base, layer.getchannel('A'))
    hot = ImageChops.subtract(rgb, Image.composite(layer.convert('RGB'), Image.new('RGB', bg.size), layer.getchannel('A')))
    return ImageChops.add(base, hot)


def space(w, h, cx=.5, cy=.5):
    """Dark blue starry background."""
    y, x = np.mgrid[0:h, 0:w].astype('float32')
    d = np.hypot((x / w - cx) * w / h, y / h - cy)
    g = np.clip(1 - d / .95, 0, 1)[..., None] ** 1.6
    img = np.array([4, 6, 12]) * (1 - g) + np.array([18, 42, 96]) * g
    for _ in range(int(w * h / 5200)):
        px, py, b = rng.integers(w), rng.integers(h), rng.uniform(40, 190)
        img[py, px] = np.minimum(255, img[py, px] + b)
        if b > 150 and 0 < px < w - 1 and 0 < py < h - 1:
            img[py, px - 1:px + 2] += b * .3
            img[py - 1:py + 2, px] += b * .3
    return Image.fromarray(np.clip(img, 0, 255).astype('uint8'))


def text3d(s, size, depth):
    """Extrude text down and right with a blue-tinted chrome face."""
    f = ImageFont.truetype(r'C:\Windows\Fonts\ariblk.ttf', size)
    box = f.getbbox(s)
    pad = depth * 2 + size // 4
    w, h = box[2] - box[0] + pad * 2, box[3] - box[1] + pad * 2
    mask = Image.new('L', (w, h))
    ImageDraw.Draw(mask).text((pad - box[0], pad - box[1]), s, font=f, fill=255)
    out = Image.new('RGBA', (w, h))
    for i in range(depth, 0, -1):
        t = i / depth
        side = Image.new('RGBA', (w, h), (int(6 + 14 * (1 - t)), int(34 + 60 * (1 - t)), int(92 + 110 * (1 - t)), 255))
        out.paste(side, (int(i * .55), i), mask)
    y0, y1 = pad, h - pad
    ramp = np.zeros((h, w, 3), 'float32')
    stops = [(0, (255, 255, 255)), (.46, (196, 224, 250)), (.5, (70, 128, 196)), (.56, (104, 168, 236)), (1, (232, 246, 255))]
    for yy in range(h):
        t = min(1, max(0, (yy - y0) / (y1 - y0)))
        for (a, ca), (b, cb) in zip(stops, stops[1:]):
            if a <= t <= b:
                k = (t - a) / (b - a)
                ramp[yy] = [p + (q - p) * k for p, q in zip(ca, cb)]
                break
    face = Image.fromarray(ramp.astype('uint8')).convert('RGBA')
    out.paste(face, (0, 0), mask)
    # Light upper-left rim
    inner = ImageChops.offset(mask, 2, 2)
    rim = ImageChops.subtract(mask, inner)
    out.paste(Image.new('RGBA', (w, h), (255, 255, 255, 255)), (0, 0), rim)
    return out


def rounded(im, r):
    m = Image.new('L', (im.width * 4, im.height * 4))
    ImageDraw.Draw(m).rounded_rectangle((0, 0, im.width * 4 - 1, im.height * 4 - 1), r * 4, fill=255)
    out = im.convert('RGBA')
    out.putalpha(m.resize(im.size, Image.LANCZOS))
    return out


def save(im, *path):
    p = os.path.join(RES, *path)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    im.save(p, optimize=True) if p.endswith('.png') else im.save(p, quality=92, method=6)


def fit(im, w, h):
    k = min(w / im.width, h / im.height)
    return im.resize((int(im.width * k), int(im.height * k)), Image.LANCZOS)


raw = scene(2000, 2000, 1.2)
obj = raw.crop(raw.point(lambda v: v if v > 8 else 0).getbbox())

# Icon
N = 1024
bg = space(N, N, .52, .47)
o = fit(obj, int(N * .96), int(N * .84))
icon = over(bg, o, ((N - o.width) // 2, (N - o.height) // 2 + 10), 30, .20)
for d, px in (('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)):
    save(rounded(icon, 190).resize((px, px), Image.LANCZOS), f'mipmap-{d}', 'ic_launcher.png')
# Adaptive icon (Android 8+), central 72 of 108 visible
A = 432
fg = space(A, A, .52, .47)
o2 = fit(obj, int(A * .70), int(A * .60))
save(over(fg, o2, ((A - o2.width) // 2, (A - o2.height) // 2 + 4), 12, .20), 'drawable-nodpi', 'ic_fg.png')

# TV menu tile 320×180 dp
W, H = 1280, 720
b = space(W, H, .36, .5)
o = fit(obj, 720, 560)
b = over(b, o, (10, (H - o.height) // 2), 26, .20)
# Wrap long name over two lines
rows = [fit(text3d(x, 240, 26), 600, 300) for x in (NAME.split() if len(NAME) > 6 else [NAME])]
if len(rows) > 1:
    rows[1:] = [x.resize((int(x.width * rows[0].height / x.height), rows[0].height), Image.LANCZOS) for x in rows[1:]]
step = int(rows[0].height * .78)
t = Image.new('RGBA', (max(x.width for x in rows), step * (len(rows) - 1) + rows[0].height))
for i, x in enumerate(rows):
    t.alpha_composite(x, ((t.width - x.width) // 2, step * i))
b = over(b, t, (W - t.width + 24, (H - t.height) // 2), 14, .10)
save(b.resize((640, 360), Image.LANCZOS), 'drawable-xhdpi', 'banner.png')
b.save(os.path.join(HERE, 'banner.png'))

# Splash with glowing object on transparent background
pad = 120
c = Image.new('RGBA', (obj.width + pad * 2, obj.height + pad * 2))
c.paste(obj, (pad, pad))
rgb, a = bloom(c, 40, .20)
rgb.putalpha(a)
save(fit(rgb, 1000, 800), 'drawable-nodpi', 'logo.webp')
save(fit(text3d(NAME, 220, 22), 900, 260), 'drawable-nodpi', 'title.webp')
rounded(icon, 190).save(os.path.join(HERE, 'icon.png'))
print('готово')
