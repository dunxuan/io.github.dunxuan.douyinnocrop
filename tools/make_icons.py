"""生成模块图标（mipmap 各密度 + 自适应图标前景）。

设计意图与模块语义一致：抖音原生是「cover 放大填满、左右被裁」，
本模块把画面收成按内容比例的完整框。图标用一个被裁切的外部方框
（虚线缺口，表示被切掉的边缘）+ 一个完整的内接矩形（实线，表示适配后）
以及中间的播放三角。

运行：python tools/make_icons.py
"""
import os
from PIL import Image, ImageDraw

BG = (18, 18, 20, 255)          # 近似抖音深色底
FG_MAIN = (255, 255, 255, 255)  # 主图形
FG_CROP = (255, 255, 255, 70)   # 被裁掉的部分（半透明，示意"消失的边缘"）
ACCENT = (37, 244, 238, 255)    # 抖音青

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.normpath(os.path.join(HERE, "..", "app", "src", "main", "res"))

DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}


def draw_glyph(size):
    """按目标像素尺寸绘制前景（透明底），便于两边共用。"""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    u = size / 100.0  # 以 100 为设计网格

    def rect(x0, y0, x1, y1, colour, width):
        d.rectangle([x0 * u, y0 * u, x1 * u, y1 * u], outline=colour, width=max(1, int(width * u)))

    # 外层：被裁切的原生画面（左右两侧留缺口 = 被裁掉）
    gap = 10 * u
    rect(6, 22, 94, 78, FG_CROP, 4)
    # 用底色擦掉左右两条边的中段，造成"断了"的视觉
    for cy in (50,):
        h = 9 * u
        d.rectangle([6 * u - 1, (cy - 9) * u, 6 * u + 5 * u + 1, (cy + 9) * u], fill=(0, 0, 0, 0))
        d.rectangle([94 * u - 5 * u - 1, (cy - 9) * u, 94 * u + 1, (cy + 9) * u], fill=(0, 0, 0, 0))

    # 内层：适配后的完整内接矩形（16:9 放在 4:3 容器里）
    rect(20, 30, 80, 70, FG_MAIN, 5)

    # 中间播放三角
    tri = [(44 * u, 40 * u), (44 * u, 60 * u), (62 * u, 50 * u)]
    d.polygon(tri, fill=ACCENT)
    return img


def main():
    for dens, px in DENSITIES.items():
        out_dir = os.path.join(RES, "mipmap-" + dens)
        os.makedirs(out_dir, exist_ok=True)

        # 传统图标：圆角矩形底 + 图形
        base = Image.new("RGBA", (px, px), BG)
        mask = Image.new("L", (px, px), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, px - 1, px - 1], radius=int(px * 0.22), fill=255)
        icon = Image.new("RGBA", (px, px), (0, 0, 0, 0))
        icon.paste(base, (0, 0), mask)
        icon.alpha_composite(draw_glyph(px))
        icon.save(os.path.join(out_dir, "ic_launcher.png"))

        # 圆形图标（android:roundIcon）：真正的圆形底，避免 lint IconLauncherShape
        circle_mask = Image.new("L", (px, px), 0)
        ImageDraw.Draw(circle_mask).ellipse([0, 0, px - 1, px - 1], fill=255)
        round_icon = Image.new("RGBA", (px, px), (0, 0, 0, 0))
        round_icon.paste(base, (0, 0), circle_mask)
        round_icon.alpha_composite(draw_glyph(px))
        round_icon.save(os.path.join(out_dir, "ic_launcher_round.png"))

        # 自适应图标前景：Android 要求 108dp，图形只占中间 72dp 安全区
        fg_px = int(px * 108 / 48)
        fg = Image.new("RGBA", (fg_px, fg_px), (0, 0, 0, 0))
        inset = int(fg_px * 0.18)
        glyph = draw_glyph(fg_px - 2 * inset)
        fg.alpha_composite(glyph, (inset, inset))
        fg.save(os.path.join(out_dir, "ic_launcher_foreground.png"))

    # 自适应图标背景色
    vals = os.path.join(RES, "values")
    os.makedirs(vals, exist_ok=True)
    with open(os.path.join(vals, "colors.xml"), "w", encoding="utf-8", newline="\n") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n')
        f.write('    <color name="ic_launcher_background">#121214</color>\n')
        f.write("</resources>\n")

    # 自适应图标（minSdk 28 > 26，因此直接放 mipmap-anydpi，不要 -v26 后缀）
    # monochrome 供 Android 13+ 主题图标使用，必须是单色、透明底。
    mipmap_any = os.path.join(RES, "mipmap-anydpi")
    os.makedirs(mipmap_any, exist_ok=True)
    with open(os.path.join(mipmap_any, "ic_launcher.xml"), "w", encoding="utf-8", newline="\n") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n')
        f.write('<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n')
        f.write('    <background android:drawable="@color/ic_launcher_background" />\n')
        f.write('    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n')
        f.write('    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n')
        f.write("</adaptive-icon>\n")

    # 旧版（API < 12 的 dataExtractionRules 之前）用的备份规则目录
    xml_dir = os.path.join(RES, "xml")
    os.makedirs(xml_dir, exist_ok=True)

    print("icons written to", RES)


if __name__ == "__main__":
    main()
