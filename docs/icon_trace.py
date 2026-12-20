# -*- coding: utf-8 -*-
"""
把吉祥物手绘线稿（透明底白色线条 PNG）自动描摹成 Android VectorDrawable（单色白线条）。
用于状态栏通知小图标 / 控制中心磁贴图标，替换旧的猫耳简化线稿。

流程：alpha 取线稿 → 裁到内容包围盒 → 缩到工作分辨率 → 膨胀加粗（24dp 下不掉成灰雾）
     → 网格边界( marching squares )取闭合轮廓 → RDP 简化 → 输出 viewport 48 的 pathData。
用法：python docs/icon_trace.py <输入PNG> <输出XML> [膨胀核尺寸 默认11] [显示预览PNG 可选]
"""
import os
import sys
from PIL import Image, ImageFilter
import numpy as np

SRC = sys.argv[1]
DST = sys.argv[2]
KERNEL = int(sys.argv[3]) if len(sys.argv) > 3 else 11
PREVIEW = sys.argv[4] if len(sys.argv) > 4 else None

WORK = int(os.environ.get("WORK", "440"))   # 工作分辨率（内容宽度 px）：越小细节越少、小尺寸越干净
VIEW = 48.0         # VectorDrawable viewport
MARGIN = 1.5        # viewport 内留白
ALPHA_TH = 96

rgba = np.array(Image.open(SRC).convert("RGBA"))
alpha = rgba[..., 3]
if len(sys.argv) > 5 and "," in sys.argv[5]:
    # 可选裁剪框 x0,y0,x1,y1（只保留线稿局部，比如只要头部）
    cx0, cy0, cx1, cy1 = [int(v) for v in sys.argv[5].split(",")]
    keep = np.zeros_like(alpha)
    keep[cy0:cy1, cx0:cx1] = alpha[cy0:cy1, cx0:cx1]
    alpha = keep
ys, xs = np.where(alpha > ALPHA_TH)
x0, x1, y0, y1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1
crop = alpha[y0:y1, x0:x1]
ah, aw = crop.shape
wh = round(WORK * ah / aw)
m = np.array(Image.fromarray(crop).resize((WORK, wh), Image.LANCZOS)) > 110

# 膨胀：线宽 1.5% -> ~4%，24dp 下线条约 0.8dp
if KERNEL > 1:
    m = np.array(
        Image.fromarray((m * 255).astype(np.uint8)).filter(ImageFilter.MaxFilter(KERNEL))
    ) > 127

H, W = m.shape
pad = np.zeros((H + 2, W + 2), dtype=bool)
pad[1:-1, 1:-1] = m
m = pad
H, W = m.shape

# ---- marching squares 边界：每个 ink 像素与其非 ink 邻居之间产生一条有向边 ----
edges = {}


def add_edge(a, b):
    edges.setdefault(a, []).append(b)


for y in range(1, H - 1):
    row = m[y]
    for x in range(1, W - 1):
        if not row[x]:
            continue
        if not m[y - 1, x]:
            add_edge((x, y), (x + 1, y))
        if not m[y + 1, x]:
            add_edge((x + 1, y + 1), (x, y + 1))
        if not m[y, x - 1]:
            add_edge((x, y + 1), (x, y))
        if not m[y, x + 1]:
            add_edge((x + 1, y), (x + 1, y + 1))


def rdp(pts, eps):
    if len(pts) < 3:
        return pts
    a, b = np.array(pts[0], float), np.array(pts[-1], float)
    ab = b - a
    lab = np.hypot(*ab)
    arr = np.array(pts[1:-1], float)
    if lab < 1e-9:
        d = np.hypot(arr[:, 0] - a[0], arr[:, 1] - a[1])
    else:
        d = np.abs(ab[0] * (arr[:, 1] - a[1]) - ab[1] * (arr[:, 0] - a[0])) / lab
    i = int(np.argmax(d))
    if d[i] <= eps:
        return [pts[0], pts[-1]]
    mid = i + 1
    return rdp(pts[: mid + 1], eps)[:-1] + rdp(pts[mid:], eps)


loops = []
while edges:
    start = next(iter(edges))
    loop = [start]
    cur = start
    while True:
        nxts = edges.get(cur)
        if not nxts:
            break
        nxt = nxts.pop()
        if not nxts:
            del edges[cur]
        if nxt == start:
            break
        loop.append(nxt)
        cur = nxt
    if len(loop) >= 8:
        # 找一个离起点最远的点拆环做 RDP（保留首尾点）
        arr = np.array(loop, float)
        far = int(np.argmax(np.hypot(arr[:, 0] - arr[0, 0], arr[:, 1] - arr[0, 1])))
        if far == 0:
            far = len(loop) // 2
        a = rdp(loop[: far + 1], 1.25)
        b = rdp(loop[far:] + [loop[0]], 1.25)
        simp = a[:-1] + b[:-1]
        loops.append(simp)

# 坐标映射：内容等比缩放进 (VIEW - 2*MARGIN)
cw, ch = W - 2, H - 2
scale = (VIEW - 2 * MARGIN) / max(cw, ch)
ox = (VIEW - cw * scale) / 2
oy = (VIEW - ch * scale) / 2


def fmt(p):
    x = ox + (p[0] - 1) * scale
    y = oy + (p[1] - 1) * scale
    return f"{x:.2f},{y:.2f}"


paths = []
for lp in loops:
    d = "M" + " L".join(fmt(p) for p in lp) + "Z"
    paths.append(d)

total_pts = sum(len(l) for l in loops)
print(f"loops={len(loops)} points={total_pts} work={W - 2}x{H - 2} kernel={KERNEL}")

# 注意：必须把所有轮廓合并进「同一条 path」再用 evenOdd，
# 分成多条 path 时 Android 是逐条 source-over 叠画，内部孔洞会被填实成一坨白块。
xml = [
    '<?xml version="1.0" encoding="utf-8"?>',
    "<!-- 吉祥物手绘线稿（与启动图标同源的 >< 猫耳少女）：由 docs/icon_trace.py 从线稿 PNG 自动描摹生成，单色白 -->",
    '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
    '    android:width="24dp"',
    '    android:height="24dp"',
    '    android:viewportWidth="48"',
    '    android:viewportHeight="48">',
    '    <path',
    '        android:fillColor="#FFFFFFFF"',
    '        android:fillType="evenOdd"',
    '        android:pathData="' + " ".join(paths) + '" />',
    "</vector>",
]
with open(DST, "w", encoding="utf-8", newline="\n") as f:
    f.write("\n".join(xml) + "\n")
print("wrote", DST)

# 预览：模拟 24dp / 48dp 在深底上的显示
if PREVIEW:
    canvas = 192
    img = Image.new("RGBA", (canvas * 3, canvas), (27, 26, 24, 255))
    # 重画填充（evenOdd 用异或模拟：逐 loop 用 polygon 绘制 XOR）
    from PIL import ImageDraw

    def render(size, bg=None):
        s = 4  # 超采样
        im = Image.new("L", (size * s, size * s), 0)
        for lp in loops:
            layer = Image.new("L", (size * s, size * s), 0)
            pts = [((ox + (p[0] - 1) * scale) / VIEW * size * s,
                    (oy + (p[1] - 1) * scale) / VIEW * size * s) for p in lp]
            ImageDraw.Draw(layer).polygon(pts, fill=255)
            im = Image.fromarray(np.bitwise_xor(np.array(im), np.array(layer)))
        return im.resize((size, size), Image.LANCZOS)

    for idx, sz in enumerate((172, 96, 48)):
        mask_img = render(sz)
        white = Image.new("RGBA", (sz, sz), (255, 255, 255, 255))
        bgc = Image.new("RGBA", (sz, sz), (60, 60, 60, 255))
        x = 10 + idx * (canvas)
        bgc.paste(white, (0, 0), mask_img)
        img.paste(bgc, (x, 10))
    img.save(PREVIEW)
    print("preview", PREVIEW)