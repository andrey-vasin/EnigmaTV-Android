"""Convert Enigma2 skins to Enigma TV.

    python -I tools/skins.py <source> <destination> [--from <folder>]... [--name <Name>]

Use a skin folder containing skin.xml as source, skins as destination and --from for shared includes, images and fonts.

Conversion steps
 1. Merge skin.xml with all includes and keep only supported windows.
 2. Collect referenced images and fonts only (typically 5–10% of the skin).
 3. Scale 1280x720 skins to 1920x1080 by multiplying coordinates, fonts and images by 1.5.
"""
import io
import os
import re
import shutil
import sys
import xml.etree.ElementTree as ET

from PIL import Image, ImageFont

sys.stdout.reconfigure(encoding='utf-8')

# Same screens as Skin.USED in app
USED = ["InfoBar", "SecondInfoBar", "MoviePlayer", "ChannelSelection", "EPGSelection", "EventView",
        "Menu", "Setup", "SkinSelector", "ChoiceBox", "NumberZap"]
# Substitute similar screen when expected name is missing
ALIAS = {"Menu": ["menu_mainmenu", "mainmenu", "MainMenu"], "SkinSelector": ["SkinSelection"], "Setup": ["SetupSummary"]}
PAIRS = {"position", "size", "offset"}
INTS = {"itemHeight", "serviceItemHeight", "eventItemHeight", "fieldMargins", "progressBarWidth", "progressbarHeight", "progressBarHeight",
        "itemsDistances", "borderWidth", "height", "width", "xres", "yres"}


# Fonts with incorrect Cyrillic glyphs
BAD = {'setrixHD.ttf', 'HandelGotDBol.ttf', 'HandelGotD.ttf'}


def norm(p):
    p = (p or '').strip().replace('\\', '/')
    for pre in ('/usr/share/enigma2/', '/usr/share/', '~/'):
        if p.startswith(pre):
            p = p[len(pre):]
    return p.lstrip('/')


def russian(f):
    if os.path.basename(f) in BAD:
        return False
    try:
        t = ImageFont.truetype(f, 40)
        none = bytes(t.getmask('\uffff'))
        return all(bytes(t.getmask(c)) not in (none, b'') for c in 'ЖжШшЯяЫы')
    except Exception:
        return False


class Maker:
    def __init__(self, src, out, name, extra):
        self.src, self.name, self.out = src, name, os.path.join(out, name)
        # Search skin, sibling directory and extras
        self.dirs = [src, os.path.dirname(src)] + extra
        self.lost = set()
        self.k = 1.0

    def find(self, p):
        p = norm(p)
        tail = p.split('/', 1)[-1]
        for q in (p, tail, os.path.join('fonts', os.path.basename(p))):
            for d in self.dirs:
                f = os.path.normpath(os.path.join(d, q))
                if os.path.isfile(f):
                    return f
        return None

    def load(self, f, depth=0):
        text = open(f, 'rb').read()
        try:
            root = ET.fromstring(text)
        except ET.ParseError:
            # Unescaped & is common in older skins
            root = ET.fromstring(re.sub(rb'&(?!\w+;|#)', b'&amp;', text))
        for n in list(root):
            if n.tag == 'include':
                g = self.find(n.get('filename'))
                if g and depth < 5:
                    yield from self.load(g, depth + 1)
                elif not g:
                    self.lost.add('include ' + (n.get('filename') or ''))
            else:
                yield n

    def scale(self, n):
        k = self.k
        mul = lambda m: str(round(int(m.group()) * k))
        for a, v in list(n.attrib.items()):
            if a in PAIRS:
                n.set(a, ','.join(t if '%' in t else re.sub(r'\d+', mul, t) for t in v.split(',')))
            elif a.lower().endswith('font') and ';' in v:
                n.set(a, re.sub(r'(?<=[;/])\s*\d+', mul, v))
            elif a in INTS and re.fullmatch(r'\d+', v.strip()):
                n.set(a, str(round(int(v) * k)))
        if n.tag == 'alias' and (n.get('size') or '').isdigit():
            n.set('size', str(round(int(n.get('size')) * k)))
        if n.tag == 'convert' and n.get('type') == 'TemplatedMultiContent' and n.text:
            t = re.sub(r'((?:pos|size)\s*=\s*\()([^)]*)', lambda m: m.group(1) + re.sub(r'\d+', mul, m.group(2)), n.text)
            t = re.sub(r'(gFont\s*\(\s*"[^"]+"\s*,\s*)(\d+)', lambda m: m.group(1) + str(round(int(m.group(2)) * k)), t)
            n.text = re.sub(r'("itemHeight"\s*:\s*)(\d+)', lambda m: m.group(1) + str(round(int(m.group(2)) * k)), t)
        for c in n:
            self.scale(c)

    def image(self, p):
        p = norm(p)
        dst = os.path.normpath(os.path.join(self.out, p[len(self.name) + 1:] if p.startswith(self.name + '/') else p))
        if not dst.startswith(os.path.normpath(self.out)) or os.path.exists(dst):
            return
        f = self.find(p)
        if not f or f.lower().endswith('.svg'):
            self.lost.add(p)
            return
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        try:
            im = Image.open(f)
            im.load()
        except Exception:
            self.lost.add(p + ' (битая)')
            return
        if self.k != 1:
            im = im.convert('RGBA')
            im = im.resize((max(1, round(im.width * self.k)), max(1, round(im.height * self.k))), Image.LANCZOS)
        b = io.BytesIO()
        im.save(b, 'PNG', optimize=True)
        data = open(f, 'rb').read()
        open(dst, 'wb').write(data if self.k == 1 and len(data) <= len(b.getvalue()) and data[:4] == b'\x89PNG' else b.getvalue())

    def run(self):
        nodes = list(self.load(os.path.join(self.src, 'skin.xml')))
        out = ET.Element('skin')
        screens, head = {}, []
        for n in nodes:
            if n.tag == 'screen' and n.get('name'):
                screens[n.get('name')] = n
            elif n.tag in ('output', 'colors', 'fonts', 'windowstyle'):
                head.append(n)
        for to, names in ALIAS.items():
            for a in names:
                if to not in screens and a in screens:
                    screens[to] = screens[a]
                    screens[to].set('name', to)
        for n in head:
            if n.tag == 'output' and n.get('id', '0') == '0':
                r = n.find('resolution')
                if r is not None and r.get('xres') == '1280':
                    self.k = 1.5
                elif r is not None and r.get('xres') != '1920':
                    raise SystemExit(f'{self.name}: {r.get("xres")}x{r.get("yres")} — не HD')

        keep = set()

        def need(s):
            if s in keep or s not in screens:
                return
            keep.add(s)
            for p in screens[s].iter('panel'):
                if p.get('name'):
                    need(p.get('name'))
        for s in USED:
            need(s)
        head = [n for n in head if not (n.tag in ('output', 'windowstyle') and n.get('id', '0') != '0')]
        for n in head:
            out.append(n)
        for s, n in screens.items():
            if s in keep:
                out.append(n)
        for n in list(out.iter()):
            if n.tag == 'applet':
                n.text = ''           # Only need to know whether a Python fragment exists
        if self.k != 1:
            for n in out:
                if n.tag != 'colors':
                    self.scale(n)

        shutil.rmtree(self.out, ignore_errors=True)
        os.makedirs(self.out)
        for n in out.iter():
            for a, v in n.attrib.items():
                for p in v.split(','):
                    if p.strip().lower().endswith(('.png', '.jpg', '.svg')):
                        self.image(p)
        for n in out.iter('font'):
            f = self.find(n.get('filename')) or self.find('fonts/' + os.path.basename(n.get('filename') or ''))
            if f and f.lower().endswith(('.ttf', '.otf')) and not russian(f):
                # Substitute a similar font when Cyrillic glyphs are missing to avoid mixing fonts on one line
                g = self.find('fonts/LiberationSans-' + ('Bold' if re.search('bol|bd|hd|heavy', os.path.basename(f), re.I) else 'Regular') + '.ttf')
                if g:
                    f = g
                    n.set('filename', os.path.basename(g))
            if f and f.lower().endswith(('.ttf', '.otf')):
                used = n.get('name')
                if any(used in (v or '') for m in out.iter() for k, v in m.attrib.items() if k != 'name' or m.tag != 'font') or used == 'Regular':
                    # Share fonts in one folder since many skins use the same files
                    d = os.path.join(os.path.dirname(self.out), 'fonts')
                    os.makedirs(d, exist_ok=True)
                    base = os.path.basename(f)
                    if os.path.exists(os.path.join(d, base)) and open(os.path.join(d, base), 'rb').read() != open(f, 'rb').read():
                        base = self.name + '_' + base          # Same name, different font
                    shutil.copyfile(f, os.path.join(d, base))
                    n.set('filename', base)
            elif n.get('name') == 'Regular':
                self.lost.add('шрифт ' + (n.get('filename') or ''))
        ET.ElementTree(out).write(os.path.join(self.out, 'skin.xml'), encoding='utf-8', xml_declaration=True)
        size = sum(os.path.getsize(os.path.join(a, f)) for a, _, b in os.walk(self.out) for f in b)
        print(f'{self.name}: {size // 1024} КБ, окна без: {",".join(s for s in USED if s not in keep) or "—"}; нет картинок: {len(self.lost)} {sorted(self.lost)[:3]}')


if __name__ == '__main__':
    a = sys.argv[1:]
    extra, name = [], None
    while '--from' in a:
        i = a.index('--from'); extra.append(a[i + 1]); del a[i:i + 2]
    if '--name' in a:
        i = a.index('--name'); name = a[i + 1]; del a[i:i + 2]
    Maker(os.path.normpath(a[0]), a[1], name or os.path.basename(os.path.normpath(a[0])), extra).run()
