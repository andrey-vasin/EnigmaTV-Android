from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

root = Path(__file__).resolve().parents[2] / "audit-seek"
for font in (0, 3, 6):
    files = sorted(root.glob(f"*.{font}.seek.jpg"))
    assert len(files) == 40, (font, len(files))
    tw, th, label = 320, 180, 26
    sheet = Image.new("RGB", (tw * 4, (th + label) * 10), "#202020")
    draw = ImageDraw.Draw(sheet)
    for i, path in enumerate(files):
        image = Image.open(path).convert("RGB").resize((tw, th), Image.Resampling.LANCZOS)
        x, y = (i % 4) * tw, (i // 4) * (th + label)
        sheet.paste(image, (x, y))
        draw.text((x + 5, y + th + 5), path.name.split(f".{font}.")[0], fill="white")
    sheet.save(root / f"sheet-{font}.jpg", quality=90, optimize=True)
