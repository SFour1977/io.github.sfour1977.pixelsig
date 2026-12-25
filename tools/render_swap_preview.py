"""Generate docs/swap_preview.png: signal <-> WiFi order mockup."""

import os
import sys

from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_preview as rp

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                   "docs", "swap_preview.png")

BG = (14, 15, 18)
BAR = (27, 30, 36)
WHITE = (255, 255, 255)
GREY = (150, 156, 165)
TITLE = (232, 234, 237)
ACCENT = (138, 180, 248)

FONT = "C:/Windows/Fonts/msyhbd.ttc"


def draw_wifi(d, x, y, size, color=WHITE):
    # 三段弧 + 圆点，简单示意
    w = size
    h = size * 0.72
    cx = x + w / 2
    for i, r in enumerate((h * 0.95, h * 0.68, h * 0.42)):
        box = [cx - r, y + h - r, cx + r, y + h + r]
        d.arc(box, start=225, end=315, fill=color, width=max(3, int(size * 0.09)))
    dot = max(3, size * 0.10)
    d.ellipse([cx - dot, y + h - dot, cx + dot, y + h + dot], fill=color)


def draw_battery(d, x, y, w, h, pct=86):
    d.rounded_rectangle([x, y, x + w, y + h], radius=h * 0.28,
                        outline=WHITE, width=max(3, int(h * 0.06)))
    d.rounded_rectangle([x + w + 3, y + h * 0.30, x + w + 8, y + h * 0.70],
                        radius=3, fill=WHITE)
    inner_w = (w - h * 0.22) * pct / 100.0
    d.rounded_rectangle([x + h * 0.11, y + h * 0.16, x + h * 0.11 + inner_w, y + h * 0.84],
                        radius=h * 0.18, fill=WHITE)
    f = ImageFont.truetype(FONT, int(h * 0.52))
    d.text((x + w * 0.52, y + h * 0.50), str(pct), font=f, fill=(20, 22, 26), anchor="mm")


def row(img, d, y, title, swapped):
    panel_x, panel_w = 40, 1120
    d.rounded_rectangle([panel_x, y, panel_x + panel_w, y + 210], radius=20, fill=BAR)
    f_title = ImageFont.truetype(FONT, 24)
    f_note = ImageFont.truetype(FONT, 15)
    d.text((panel_x + 26, y + 16), title, font=f_title, fill=TITLE)
    d.text((panel_x + 26, y + 52),
           "对调的是同一父容器里两个子 View 的顺序，不是资源替换" if swapped
           else "系统默认顺序：移动信号在 WiFi 左侧",
           font=f_note, fill=GREY)

    # 时间
    f_time = ImageFont.truetype(FONT, 30)
    d.text((panel_x + 28, y + 120), "14:45", font=f_time, fill=WHITE)

    # 右侧图标组，4x 的 17dp 槽位
    px_per_dp = 4.0
    u = px_per_dp * 17.0 / 24.0
    sig_w = 24 * u
    wifi_w = 17 * px_per_dp * 0.95
    batt_w, batt_h = 78, 46
    gap = 18
    total = sig_w + gap + wifi_w + gap + batt_w + 8
    x = panel_x + panel_w - 30 - total
    cy = y + 120

    if swapped:
        draw_wifi(d, x, cy + 4, wifi_w)
        x += wifi_w + gap
        rp.draw_icon(d, x, cy - 4, u,
                     dict(dual=True, level=4, secondary=3, rat="5G",
                          tx=True, rx=False), BAR)
        x += sig_w + gap
    else:
        rp.draw_icon(d, x, cy - 4, u,
                     dict(dual=True, level=4, secondary=3, rat="5G",
                          tx=True, rx=False), BAR)
        x += sig_w + gap
        draw_wifi(d, x, cy + 4, wifi_w)
        x += wifi_w + gap
    draw_battery(d, x, cy - batt_h / 2, batt_w, batt_h)

    # 顺序标注
    f_tag = ImageFont.truetype(FONT, 14)
    labels = ["WiFi", "信号", "电池"] if swapped else ["信号", "WiFi", "电池"]
    tx = panel_x + 26
    for name in labels:
        tw = d.textlength(name, font=f_tag)
        d.rounded_rectangle([tx, y + 172, tx + tw + 18, y + 196], radius=10,
                            fill=(40, 45, 54))
        d.text((tx + 9, y + 178), name, font=f_tag, fill=ACCENT)
        tx += tw + 26


def main():
    W, H = 1200, 560
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)

    f_big = ImageFont.truetype(FONT, 36)
    f_sub = ImageFont.truetype(FONT, 16)
    d.text((44, 26), "PixelSig 2.0 · 信号与 WiFi 对调", font=f_big, fill=TITLE)
    d.text((46, 74), "同一父容器内交换 signal_icons 与 WiFi 子 View 的顺序；其余图标不动",
           font=f_sub, fill=GREY)

    row(img, d, 120, "当前顺序", swapped=False)
    row(img, d, 330, "开启对调后", swapped=True)

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    img.save(OUT)
    print(OUT, img.size)


if __name__ == "__main__":
    main()
