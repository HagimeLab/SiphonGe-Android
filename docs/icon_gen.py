# -*- coding: utf-8 -*-
"""Generate launcher / notification / in-app mascot assets from the app icon illustration.

Source: docs/app_icon_source.png (1536x1536, chibi cat-girl sticker illustration)
Output:
  res/mipmap-*/ic_launcher.png, ic_launcher_round.png, ic_launcher_foreground.png
  res/drawable-nodpi/mascot_cat.png
"""
import os
import shutil
import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "docs", "app_icon_source.png")
RES = os.path.join(ROOT, "app", "src", "main", "res")

MASTER = 432  # 108dp @ xxxhdpi

def build_master(src_img: Image.Image) -> Image.Image:
    arr = np.asarray(src_img.convert("RGB")).astype(np.float32)
    h, w, _ = arr.shape
    # top / bottom background colours sampled from the illustration edges
    top = arr[4:10, :, :].reshape(-1, 3).mean(axis=0)
    bottom = arr[-10:-4, :, :].reshape(-1, 3).mean(axis=0)
    t = np.linspace(0.0, 1.0, MASTER, dtype=np.float32)[:, None]
    grad = top[None, :] * (1 - t) + bottom[None, :] * t  # (MASTER,3)
    canvas = np.repeat(grad[:, None, :], MASTER, axis=1).astype(np.uint8)

    # dark-outline bounding box of the character
    lum = arr.sum(axis=2) / 3.0
    ys, xs = np.where(lum < 90)
    bx0, bx1, by0, by1 = xs.min(), xs.max(), ys.min(), ys.max()
    bcx, bcy = (bx0 + bx1) / 2.0, (by0 + by1) / 2.0
    bw = bx1 - bx0

    # character width = 56% of the 108dp canvas -> stays inside the 66dp safe circle
    scale = (0.56 * MASTER) / bw
    nw, nh = int(round(w * scale)), int(round(h * scale))
    scaled = src_img.convert("RGBA").resize((nw, nh), Image.LANCZOS)
    paste_x = int(round(MASTER / 2 - bcx * scale))
    paste_y = int(round(MASTER / 2 - bcy * scale))

    # feather the pasted illustration edges into the gradient background
    feather = 28
    mask = Image.new("L", (nw, nh), 0)
    md = ImageDraw.Draw(mask)
    md.rectangle([feather, feather, nw - feather - 1, nh - feather - 1], fill=255)
    mask = mask.filter(ImageFilter.GaussianBlur(feather / 2.2))

    scaled.putalpha(mask)
    base = Image.fromarray(canvas, "RGB").convert("RGBA")
    base.alpha_composite(scaled, (paste_x, paste_y))
    return base.convert("RGB")

def circular(img: Image.Image) -> Image.Image:
    img = img.convert("RGBA")
    w, h = img.size
    mask = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(mask)
    d.ellipse([0, 0, w - 1, h - 1], fill=255)
    # supersample mask for smoother edge
    mask = mask.resize((w * 4, h * 4), Image.LANCZOS).resize((w, h), Image.LANCZOS)
    img.putalpha(mask)
    return img

def main():
    if not os.path.exists(SRC):
        raise SystemExit("missing " + SRC)
    src = Image.open(SRC)
    master = build_master(src)
    master.save(os.path.join(ROOT, "docs", "app_icon_master.png"))

    densities = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}
    for name, f in densities.items():
        d = os.path.join(RES, "mipmap-" + name)
        os.makedirs(d, exist_ok=True)
        legacy = int(round(48 * f))
        fg = int(round(108 * f))
        icon = master.resize((legacy, legacy), Image.LANCZOS)
        icon.save(os.path.join(d, "ic_launcher.png"))
        circular(icon).save(os.path.join(d, "ic_launcher_round.png"))
        master.resize((fg, fg), Image.LANCZOS).save(os.path.join(d, "ic_launcher_foreground.png"))

    nodpi = os.path.join(RES, "drawable-nodpi")
    os.makedirs(nodpi, exist_ok=True)
    master.resize((512, 512), Image.LANCZOS).save(os.path.join(nodpi, "mascot_cat.png"))

    old_fg = os.path.join(RES, "drawable", "ic_launcher_foreground.xml")
    if os.path.exists(old_fg):
        os.remove(old_fg)
    print("done. master saved.")

if __name__ == "__main__":
    from PIL import ImageFilter
    main()