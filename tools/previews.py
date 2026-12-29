"""Skin picker previews via python tools/previews.py [--studio | comma-separated skins]

Capture each channel list and bar on the emulator (tools/audit.py). Store a single image with list above bar
in assets/skins/<skin>/prev.png. --studio uses the offline demo for the five new designs.
"""
import glob, os, subprocess, sys, tempfile
from PIL import Image, ImageChops

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
W, H = 1180, 870            # Image area in window (Osd.gallery)
GAP = 12
STUDIO = {'Crystal', 'Premiere', 'Mosaic', 'Deck', 'OttPlay Classic'}


def strip(bar, back):
    """Screen strip containing the info bar."""
    low = bar.height * 45 // 100
    box = ImageChops.difference(bar, back).convert('L').point(lambda v: 255 if v > 24 else 0).crop((0, low, bar.width, bar.height)).getbbox()
    if not box:
        raise ValueError('No info bar in capture')
    top = low + box[1]
    return bar.crop((0, max(0, top - 14), bar.width, bar.height))


with tempfile.TemporaryDirectory() as t:
    d = os.path.join(t, 'a')
    spec = sys.argv[1] if len(sys.argv) > 1 else '*'
    offline = spec == '--studio'
    subprocess.run([sys.executable, os.path.join(ROOT, 'tools/audit.py'), d, 'previews' if offline else spec, '3', 'none,bar,list', '2'], check=True)
    ext = '.png' if offline else '.jpg'
    suffix = '.3.list' + ext
    names = {os.path.basename(f)[:-len(suffix)] for f in glob.glob(os.path.join(d, '*' + suffix))}
    if not names or (offline and names != STUDIO):
        raise ValueError(f'Incomplete skin capture: {sorted(names)}')
    for name in sorted(names):
        base = os.path.join(d, name + '.3.')
        lst, bar, back = (Image.open(base + n + ext).convert('RGB') for n in ('list', 'bar', 'none'))
        s = strip(bar, back)
        w = min(W, int((H - GAP) / (9 / 16 + s.height / s.width)))      # Common width and enough height for both
        lst = lst.resize((w, w * 9 // 16), Image.LANCZOS)
        s = s.resize((w, round(s.height * w / s.width)), Image.LANCZOS)
        out = Image.new('RGB', (w, lst.height + GAP + s.height), (0, 0, 0))
        out.paste(lst, (0, 0))
        out.paste(s, (0, lst.height + GAP))
        path = os.path.join(ROOT, 'app/src/main/assets/skins', name, 'prev.png')
        out.save(path, 'WEBP', quality=84, method=6)
