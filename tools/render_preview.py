"""Generate docs/preview.png.

同一个几何（24x17 设计盒、3.6 箭头列、3.4 柱宽、2.27 间距、12.5 双卡柱高、
4 颗点、4.4dp cap 高）用 Pillow 重画一遍，用来在装机前肉眼核对比例与对齐。
真机效果来自 app 里的 StackedSignalRenderer，两边常量保持一致。
"""

import os
from PIL import Image, ImageDraw, ImageFont

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "docs", "preview.png")

BG = (14, 15, 18)
PANEL = (22, 26, 33)
WHITE = (255, 255, 255)
GREY = (138, 144, 153)
TITLE = (232, 234, 237)
MAGENTA = (255, 79, 216)
CYAN = (57, 208, 255)

GUTTER = 4.35
EDGE = 0.7
BAR_W = 3.32
GAP = 1.98
PITCH = BAR_W + GAP
BARS_X = EDGE + GUTTER
DUAL_BARS_H = 12.5
DUAL_DOT_GAP = 1.1
BARS_SCALE = 16.0 / 17.0
RATIOS = [0.27, 0.55, 0.77, 1.0]
DIM = 0.24
RAT_CAP = 4.4
CAP_RATIO = 0.714

FONT_CN = "C:/Windows/Fonts/msyhbd.ttc"
FONT_EN = "C:/Windows/Fonts/msyhbd.ttc"
FONT_RAT = "C:/Windows/Fonts/arialbd.ttf"


def blend(bg, fg, alpha):
    return tuple(int(bg[i] + (fg[i] - bg[i]) * alpha) for i in range(3))


_IMG = None


def draw_wide_r(img, l, r, top, bottom, color):
    """把 R 横向拉伸到柱宽，模拟状态栏里的加宽字形。"""
    if img is None:
        return
    cap = max(1, int(round((bottom - top) * 0.92)))
    width = max(1, int(round(r - l)))
    size = max(8, cap * 6)
    font = ImageFont.truetype(FONT_RAT, size)
    tmp = Image.new("L", (size * 2, size * 2), 0)
    td = ImageDraw.Draw(tmp)
    bbox = td.textbbox((0, 0), "R", font=font)
    gw, gh = bbox[2] - bbox[0], bbox[3] - bbox[1]
    if gw <= 0 or gh <= 0:
        return
    glyph = Image.new("L", (gw, gh), 0)
    ImageDraw.Draw(glyph).text((-bbox[0], -bbox[1]), "R", font=font, fill=255, stroke_width=max(1, size // 34), stroke_fill=255)
    glyph = glyph.resize((width, cap), Image.LANCZOS)
    layer = Image.new("RGB", (width, cap), color)
    img.paste(layer, (int(round(l)), int(round(bottom - cap))), glyph)


def draw_icon(draw, x0, y0, u, state, bg):
    level = state["level"]
    secondary = state["secondary"]
    dots = state["dual"] and state.get("dots", True)
    wifi = state.get("wifi", False)

    if dots:
        bars_bottom = y0 + 17 * u - BAR_W * u - DUAL_DOT_GAP * u
        bars_h = DUAL_BARS_H * u
    else:
        bars_h = 17 * u
        bars_bottom = y0 + 17 * u

    # bars
    for i in range(4):
        h = RATIOS[i] * bars_h
        if i == 1 or i == 2:
            h = h - u
        elif i == 3:
            h = h - 1.2 * u
        l = x0 + (BARS_X + i * PITCH) * u
        r = l + BAR_W * u
        t = bars_bottom - h
        a = 1.0 if i < level else DIM
        color = blend(bg, WHITE, a)
        if i == 3 and state.get("roam"):
            if state.get("carve"):
                # 样式 A：整根保留，底部 1/3 用背景色雕出 R
                draw.rounded_rectangle([l, t, r, bars_bottom], radius=(r - l) / 2, fill=color)
                region = h / 3
                cap = min(region * 0.9, (r - l) * 0.95)
                if cap > 0.8:
                    font = ImageFont.truetype(FONT_RAT, int(round(cap / CAP_RATIO)))
                    baseline = bars_bottom - (region - cap) / 2
                    draw.text(((l + r) / 2, baseline), "R", font=font, fill=bg, anchor="ms")
            else:
                # 样式 B：下 1/3 平口断开，R 单独显示并横向拉到柱宽
                rad = (r - l) / 2
                region = h / 3
                cut = bars_bottom - region - 1.5 * u
                draw.rounded_rectangle([l, t, r, t + 2 * rad], radius=rad, fill=color)
                draw.rectangle([l, t + rad, r, cut], fill=color)
                draw_wide_r(_IMG, l, r, bars_bottom - region, bars_bottom, color)
        else:
            draw.rounded_rectangle([l, t, r, bars_bottom], radius=(r - l) / 2, fill=color)

    # dots
    if dots:
        for i in range(4):
            cx = x0 + (BARS_X + i * PITCH) * u + BAR_W * u / 2
            cy = y0 + 17 * u - BAR_W * u / 2
            a = 1.0 if i < secondary else DIM
            r = BAR_W * u / 2
            color = blend(bg, WHITE, a)
            if i == 3 and state.get("roam2"):
                # 外圈随格数变暗；非满格时中间镂空填亮
                draw.ellipse([cx - r, cy - r, cx + r, cy + r], fill=color)
                inner = r * 0.44
                if i < secondary:
                    draw.ellipse([cx - inner, cy - inner, cx + inner, cy + inner], fill=bg)
                else:
                    draw.ellipse([cx - inner, cy - inner, cx + inner, cy + inner],
                                 fill=blend(bg, WHITE, 1.0))
            else:
                draw.ellipse([cx - r, cy - r, cx + r, cy + r], fill=color)

    # arrows：顶边对齐第一根柱，底边压到格子底
    first_bar_top = bars_bottom - RATIOS[0] * bars_h
    if not wifi:
        total = max(5.2 * u, min(9.0 * u, (y0 + 17 * u) - first_bar_top))
        th = (total - 0.6 * u) / 2
        aw = min(total * 0.52, 3.55 * u)
        ax = x0 + EDGE * u
        bottom = y0 + 17 * u
        up_top = bottom - total
        up_base = up_top + th
        down_base = up_base + 0.6 * u
        draw.polygon([(ax, up_base), (ax + aw, up_base), (ax + aw / 2, up_top)],
                     fill=blend(bg, WHITE, 1.0 if state.get("tx") else 0.30))
        draw.polygon([(ax, down_base), (ax + aw, down_base), (ax + aw / 2, down_base + th)],
                     fill=blend(bg, WHITE, 1.0 if state.get("rx") else 0.30))

    # RAT：2.0 默认 125%，双卡 −2 / 单卡再低 2；数据关闭时不画
    if not wifi and state.get("data", True) and state.get("rat"):
        cap = RAT_CAP * u * 1.25
        size = int(round(cap / CAP_RATIO))
        font = ImageFont.truetype(FONT_RAT, size)
        off = -2 if state["dual"] else -4
        baseline = first_bar_top - 0.35 * u + off * u
        baseline = max(baseline, y0 + cap)
        draw.text((x0 + EDGE * u, baseline), state["rat"], font=font,
                  fill=WHITE, anchor="ls")

    return bars_bottom


def dashed(draw, a, b, color, dash=7, gap=6, width=2):
    x1, y1 = a
    x2, y2 = b
    if x1 == x2:
        y = min(y1, y2)
        end = max(y1, y2)
        while y < end:
            draw.line([(x1, y), (x1, min(y + dash, end))], fill=color, width=width)
            y += dash + gap
    else:
        x = min(x1, x2)
        end = max(x1, x2)
        while x < end:
            draw.line([(x, y1), (min(x + dash, end), y1)], fill=color, width=width)
            x += dash + gap


def main():
    global _IMG
    W, H = 1200, 1660
    img = Image.new("RGB", (W, H), BG)
    _IMG = img
    d = ImageDraw.Draw(img)

    title_font = ImageFont.truetype(FONT_CN, 34)
    sub_font = ImageFont.truetype(FONT_CN, 16)
    panel_font = ImageFont.truetype(FONT_CN, 20)
    state_font = ImageFont.truetype(FONT_EN, 14)
    note_font = ImageFont.truetype(FONT_CN, 15)

    d.text((44, 30), "PixelSig 2.5.4 · 状态总览", font=title_font, fill=TITLE)
    d.text((46, 78), "第 2/3 根 −1dp，最高根 −1.2dp · 漫游 R 在下 1/3 单独显示 · 副卡最后一点镂空 · 制式标 125%",
           font=sub_font, fill=GREY)

    states = [
        ("双卡 · 5G · 满格", "DUAL 4/4  5G  TX+RX",
         dict(dual=True, level=4, secondary=4, rat="5G", tx=True, rx=True)),
        ("双卡 · 4G · 副卡 2 格", "DUAL 4/2  4G  RX",
         dict(dual=True, level=4, secondary=2, rat="4G", tx=False, rx=True)),
        ("单卡 · 5A · 满高", "SINGLE 4/0  5A  (RAT −2)",
         dict(dual=False, level=4, secondary=0, rat="5A", tx=True, rx=False)),
        ("WiFi · 制式与箭头隐藏", "WIFI  hidden  dual dots",
         dict(dual=True, level=3, secondary=3, rat="5G", wifi=True)),
        ("移动数据关闭", "DATA OFF  no RAT",
         dict(dual=True, level=3, secondary=2, rat="5G", data=False)),
        ("双卡 · 双卡都漫游", "DUAL 4/3  roam + roam2",
         dict(dual=True, level=4, secondary=4, rat="5G", roam=True, roam2=True)),
        ("双卡 · 仅数据卡漫游", "DUAL 4/4  roam only",
         dict(dual=True, level=4, secondary=4, rat="4G", roam=True)),
        ("双卡 · 弱信号", "DUAL 1/0  no service",
         dict(dual=True, level=1, secondary=0, rat="4G", tx=False, rx=False)),
    ]

    panel_w, panel_h = 540, 330
    for i, (cn, en, st) in enumerate(states):
        col, row = i % 2, i // 2
        px = 36 + col * (panel_w + 48)
        py = 120 + row * (panel_h + 34)
        d.rounded_rectangle([px, py, px + panel_w, py + panel_h], radius=22, fill=PANEL)
        d.text((px + 24, py + 18), cn, font=panel_font, fill=TITLE)
        d.text((px + 24, py + 46), en, font=state_font, fill=GREY)

        # 2.0 的槽宽是 17dp：按 17/24 缩放设计盒，视觉上就是现在的大小
        u = 6.0 * 17.0 / 24.0
        icon_w = 24 * u
        x0 = px + (panel_w - icon_w) / 2
        y0 = py + 92
        bars_bottom = draw_icon(d, x0, y0, u, st, PANEL)

        if i == 0:
            mag_x = x0 + EDGE * u
            dashed(d, (mag_x, y0 - 16), (mag_x, y0 + 17 * u + 18), MAGENTA)
            dashed(d, (x0 - 18, bars_bottom), (x0 + icon_w + 18, bars_bottom), CYAN)
            dashed(d, (x0 - 18, y0 + 17 * u), (x0 + icon_w + 18, y0 + 17 * u), (90, 220, 140))

        # 小样：按 2.0 实际槽宽再缩一半
        u2 = 3.0 * 17.0 / 24.0
        sx = px + panel_w - 24 - 24 * u2
        sy = py + panel_h - 26 - 17 * u2
        draw_icon(d, sx, sy, u2, st, PANEL)
        d.text((px + 24, py + panel_h - 32), "2×  ·  17dp 槽宽 / 24×17dp 设计盒",
               font=note_font, fill=GREY)

    d.text((46, H - 82),
           "品红线 = 制式标与箭头的共同左缘    ·    青线 = 柱底    ·    绿线 = 格子底（副卡点与箭头共同底部）",
           font=note_font, fill=(150, 156, 165))
    d.text((46, H - 54),
           "第 2/3 根 −1dp、最高根 −1.2dp；漫游 R 在下 1/3 单独显示并拉到柱宽，副卡最后一点中间镂空；"
           "WiFi 下流量重现两个开关默认都关。",
           font=note_font, fill=(110, 116, 125))

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    img.save(OUT)
    print(OUT, img.size)


if __name__ == "__main__":
    main()
