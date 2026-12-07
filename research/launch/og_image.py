"""Draws web/public/og.png (1200x630), the link-preview image: python research/launch/og_image.py web/public/og.png. Windows fonts; numbers from lp_5786f7df2c0b (2026-11-19)."""
import sys
from PIL import Image, ImageDraw, ImageFont

out = sys.argv[1]
W, H = 1200, 630
BG, CARD, TEXT, MUTED, LINE, ACCENT, NUM = "#f6f7f5", "#ffffff", "#1c2321", "#5d6763", "#dde2df", "#1f6f5c", "#2f5d9e"
F = "C:/Windows/Fonts/"
bold = lambda s: ImageFont.truetype(F + "segoeuib.ttf", s)
reg = lambda s: ImageFont.truetype(F + "segoeui.ttf", s)
mono = lambda s: ImageFont.truetype(F + "consola.ttf", s)

img = Image.new("RGB", (W, H), BG)
d = ImageDraw.Draw(img)

# Logo mark (the favicon's three bars) and name.
x0, y0, s = 72, 64, 72
d.rounded_rectangle([x0, y0, x0 + s, y0 + s], radius=14, fill=ACCENT)
k = s / 32
for pts in ([(8, 22), (8, 10), (12, 10)], [(16, 22), (16, 16), (20, 16)], [(24, 22), (24, 8)]):
    d.line([(x0 + px * k, y0 + py * k) for px, py in pts], fill="#ffffff", width=int(3 * k), joint="curve")
d.text((x0 + s + 24, y0 - 8), "CS2QL", font=bold(68), fill=TEXT)
d.text((72, 168), "Questions about pro CS2 series, answered with", font=reg(36), fill=MUTED)
d.text((72, 212), "sample size, interval, baseline and the matches behind them.", font=reg(36), fill=MUTED)

# Query card.
cx, cy, cw, ch = 72, 300, 1056, 260
d.rounded_rectangle([cx, cy, cx + cw, cy + ch], radius=18, fill=CARD, outline=LINE, width=2)
d.text((cx + 36, cy + 30), "series", font=mono(34), fill=ACCENT)
d.text((cx + 36 + mono(34).getlength("series "), cy + 30), "bo3", font=mono(34), fill=TEXT)
d.text((cx + 36, cy + 76), "measure", font=mono(34), fill=ACCENT)
d.text((cx + 36 + mono(34).getlength("measure "), cy + 76), "winner = map[", font=mono(34), fill=TEXT)
x = cx + 36 + mono(34).getlength("measure winner = map[")
d.text((x, cy + 76), "1", font=mono(34), fill=NUM)
d.text((x + mono(34).getlength("1"), cy + 76), "].winner", font=mono(34), fill=TEXT)
d.line([(cx + 36, cy + 140), (cx + cw - 36, cy + 140)], fill=LINE, width=2)
d.text((cx + 36, cy + 160), "80.2%", font=bold(64), fill=ACCENT)
tx = cx + 36 + bold(64).getlength("80.2%") + 32
d.text((tx, cy + 166), "of 43,778 BO3s  ·  95% CI 79.9% to 80.6%", font=reg(30), fill=TEXT)
d.text((tx, cy + 206), "coin-flip baseline 75%, not 50%", font=reg(30), fill=MUTED)

img.save(out, optimize=True)
print(out, img.size)
