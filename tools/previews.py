"""Skin picker previews via python tools/previews.py [comma-separated skins]

Capture each channel list and bar on the emulator (tools/audit.py). Store a single image with list above bar
in assets/skins/<skin>/prev.png (WebP content).
"""
import glob, os, subprocess, sys, tempfile
from PIL import Image, ImageChops

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
W, H = 1180, 870            # Image area in window (Osd.gallery)
GAP = 12


def strip(bar, back):
    """Screen strip containing the info bar."""
    low = bar.height * 45 // 100
    box = ImageChops.difference(bar, back).convert('L').point(lambda v: 255 if v > 24 else 0).crop((0, low, bar.width, bar.height)).getbbox()
    top = low + box[1] if box else bar.height * 2 // 3
    return bar.crop((0, max(0, top - 14), bar.width, bar.height))


with tempfile.TemporaryDirectory() as t:
    d = os.path.join(t, 'a')
    subprocess.run([sys.executable, os.path.join(ROOT, 'tools/audit.py'), d, sys.argv[1] if len(sys.argv) > 1 else '*', '3', 'none,bar,list', '2'], check=True)
    for f in glob.glob(d + '/*.list.jpg'):
        base = f[:-len('list.jpg')]
        lst, bar, back = (Image.open(base + n + '.jpg').convert('RGB') for n in ('list', 'bar', 'none'))
        s = strip(bar, back)
        w = min(W, int((H - GAP) / (9 / 16 + s.height / s.width)))      # Common width and enough height for both
        lst = lst.resize((w, w * 9 // 16), Image.LANCZOS)
        s = s.resize((w, round(s.height * w / s.width)), Image.LANCZOS)
        out = Image.new('RGB', (w, lst.height + GAP + s.height), (0, 0, 0))
        out.paste(lst, (0, 0))
        out.paste(s, (0, lst.height + GAP))
        out.save(os.path.join(ROOT, 'app/src/main/assets/skins', os.path.basename(base)[:-len('.3.')], 'prev.png'), 'WEBP', quality=84, method=6)
