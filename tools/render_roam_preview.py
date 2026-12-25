"""Generate docs/roam_preview.png: 2.3 roaming close-up."""

import os
import sys

from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_preview as rp

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                   "docs", "roam_preview.png")

BG = (14, 15, 18)
PANEL = (24, 27, 34)
WHITE = (255, 255, 255)
GREY = (150, 156, 165)
TITLE = (232, 234, 237)
ACCENT = (138, 180, 248)

FONT = "C:/Windows/Fonts/msyhbd.ttc"


def main():
    W, H = 1200, 860
    img = Image.new("RGB", (W, H), BG)
    rp._IMG = img
    d = ImageDraw.Draw(img)

    f_title = ImageFont.truetype(FONT, 36)
    f_sub = ImageFont.truetype(FONT, 16)
    f_card = ImageFont.truetype(FONT, 22)
    f_note = ImageFont.truetype(FONT, 15)
    f_tag = ImageFont.truetype(FONT, 16)

    d.text((44, 28), "PixelSig 2.5.4 · 漫游效果", font=f_title, fill=TITLE)
    d.text((46, 76), "两种 R 样式可切换；副卡最后一点中间镂空",
           font=f_sub, fill=GREY)

    cards = [
        ("样式 A · 柱内雕刻", "整根保留，下 1/3 雕出 R",
         dict(dual=True, level=4, secondary=4, rat="5G", roam=True, carve=True)),
        ("样式 B · 独立加宽", "柱体断开，R 拉满柱宽",
         dict(dual=True, level=4, secondary=4, rat="5G", roam=True)),
        ("副卡漫游", "最后一点中间局部镂空",
         dict(dual=True, level=4, secondary=4, rat="5G", roam2=True)),
    ]

    panel_w, panel_h = 360, 470
    for i, (cn, note, st) in enumerate(cards):
        px = 40 + i * (panel_w + 30)
        py = 120
        d.rounded_rectangle([px, py, px + panel_w, py + panel_h], radius=22, fill=PANEL)
        d.text((px + 22, py + 18), cn, font=f_card, fill=TITLE)
        d.text((px + 22, py + 50), note, font=f_note, fill=GREY)

        u = 7.0
        icon_w = 24 * u
        x0 = px + (panel_w - icon_w) / 2
        y0 = py + 120
        rp.draw_icon(d, x0, y0, u, st, PANEL)

        # 底部说明
        d.text((px + 22, py + panel_h - 60), "柱区 12.5dp · 点行 3.4dp", font=f_tag, fill=GREY)

    # 图例：放大的 R 和镂空点
    ly = 690
    d.line([(44, ly - 18), (44, ly + 80)], fill=(60, 65, 75), width=2)
    d.text((60, ly - 22), "细节", font=f_card, fill=TITLE)

    u = 10.0
    st = dict(dual=True, level=4, secondary=4, rat="5G", roam=True, roam2=True)
    x0, y0 = 170, ly - 50
    rp.draw_icon(d, x0, y0, u, st, BG)

    d.text((470, ly + 10), "R：下 1/3 单独显示，横向拉满柱宽，不做打孔。",
           font=f_note, fill=GREY)
    d.text((470, ly + 36), "镂空点：最后一颗点画成厚壁圆环，中间透出背景。",
           font=f_note, fill=GREY)
    d.text((470, ly + 62), "关闭「显示漫游标识」后，两者都恢复成普通柱/实心点。",
           font=f_note, fill=ACCENT)

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    img.save(OUT)
    print(OUT, img.size)


if __name__ == "__main__":
    main()
