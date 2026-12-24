"""用图像处理库和数值计算库重绘启动图标和界面插画"""

from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter
import numpy as np
import random
import math

out = Path(__file__).resolve().parents[1] / "app/src/main/res/drawable-nodpi"
out.mkdir(exist_ok=True)
# 固定随机种子让每次重画的墨点和纸纹落在相同的位置
r = random.Random(471)
rng = np.random.default_rng(425)
noise = rng.normal
u = r.uniform


def wash(w, h, dx, dy):
    # 先在小图上撒点再放大让相邻的墨色自然过渡
    im = Image.fromarray(noise(0, 1, (dy, dx)).astype("float32"))
    return np.asarray(im.resize((w, h), Image.Resampling.BICUBIC))


def feather():
    S = 14
    w = 108 * S
    im = Image.new("RGBA", (w, w))
    d = ImageDraw.Draw(im)

    def dots(x, y, a, col):
        d.ellipse(((x - a) * S, (y - a) * S, (x + a) * S, (y + a) * S), fill=col)

    def ink(k):
        return (k, k + 4, k + 4, 255)

    def line(ps, col, width=0.1):
        d.line([(round(x * S), round(y * S)) for x, y in ps], col, max(1, int(S * width)), joint="curve")

    # 在笔尖下画一道弯月形的湿墨再向右挑出笔锋
    for j in range(460):
        k = u(-1, 1)
        t = np.linspace(max(0, u(-0.045, 0.03) + abs(k) * 0.035), u(0.79, 1.04) - max(0, k) * 0.08, 76)
        x = 32 - 15 * t + 68 * t**2 - k * 2.8 * (1 - t) ** 4
        y = 66.3 + 12 * (1 - (1 - t) ** 4) - 8.6 * t**2 + k * (3 - t * 2.6) + noise(0, 0.068, len(t))
        line(zip(x, y), ink(int(u(12, 41) + 27 * abs(k) ** 6 + 55 * (j % 16 == 0))), u(0.07, 0.22))
    for j in range(48):
        k = u(-1, 1)
        t = np.linspace(u(0.07, 0.29), u(0.7, 1), 52)
        line(
            zip(
                31 + 52 * t,
                76 - 6 * t + 1.45 * np.sin(6 * t) + 2.4 * k * np.minimum(1, 4 * t) + noise(0, 0.12, len(t)),
            ),
            ink(int(u(30, 136))),
            0.09,
        )
    for j in range(73):
        x, y = r.choice([(31, 68), (72, 76), (32, 72), (40, 65)])
        dots(x + r.gauss(0, 3.5), y + r.gauss(0, 2.8), u(0.14, 0.68) ** 2, ink(int(u(14, 110))))
    for x, y, a in [(30, 63, 1.5), (26, 65, 0.62), (35, 60, 0.53), (65, 78, 0.77), (74, 73, 0.45)]:
        dots(x, y, a, ink(25))

    def stem(t):
        return (43 + 12 * t + 13 * t * t, 73 - 51 * t)

    # 羽毛两侧分开画让边缘透出纸纹
    for side in (-1, 1):
        for f in np.linspace(0.20, 0.999, 880):
            f = float(f)
            g = (f - 0.20) / 0.8
            span = math.sin(math.pi * g) ** 0.66 * (12.8 + side * 1.0) * (1 - 0.22 * g)
            gap = 1
            for cut, amp in (
                [(0.32, 0.37), (0.50, 0.47), (0.67, 0.21), (0.72, 0.16)]
                if side < 0
                else [(0.26, 0.26), (0.415, 0.48), (0.57, 0.35), (0.777, 0.18)]
            ):
                if cut < f < cut + 0.025:
                    gap = min(gap, 1 - amp * (1 - (f - cut) / 0.025))
            span *= gap * u(0.963, 1.036)
            x, y = stem(f)
            q = np.linspace(0, 1, 36)
            lift = span * ((1.46 if side < 0 else 0.55) + u(-0.04, 0.04)) * min(1, (1 - f) * 3.6)
            # 羽丝顺势弯曲在外沿留出干笔的断痕
            xx = x + side * span * q + span * 0.19 * q**2
            yy = y - lift * (0.68 * q + 0.32 * q * q)
            k = int((34 if side < 0 else 20) + 21 * math.sin(f * 41) + 13 * g + u(0, 21))
            line(zip(xx, yy), ink(k), u(0.12, 0.38))
            if r.random() < 0.16:
                line(zip(xx[-13:], yy[-13:]), ink(int(u(64, 134))), 0.08)
    for i in range(60):
        f = u(0.14, 0.31)
        x, y = stem(f)
        s = r.choice([-1, 1])
        q = np.linspace(0, 1, 40)
        line(
            zip(x + s * q * u(2, 8) + np.sin(6 * q) * 0.6, y - u(3, 13) * q**1.7),
            ink(int(u(21, 95))),
            u(0.07, 0.22),
        )
    for f in np.linspace(0, 0.94, 750):
        x, y = stem(f)
        a = min(1.3, 0.08 + f * 9, 1.77 * (1 - f) ** 0.7)
        dots(x, y, a, ink(20))
        if f > 0.17:
            dots(x - 0.23, y, min((f - 0.17) * 4, 0.74, 1.12 * (0.95 - f)), (0, 0, 0, 0))
    d.polygon([(int(x * S), int(y * S)) for x, y in [(43, 73), (43, 66), (46, 62), (46.8, 66)]], ink(18))
    dots(44.65, 66.3, 0.56, (0, 0, 0, 0))
    line([(43, 73), (44.65, 66.3)], (0, 0, 0, 0), 0.18)

    # 画上朱红色印章
    d.rounded_rectangle((68 * S, 53 * S, 75 * S, 62 * S), radius=S, fill="#ac382a")
    for pts in [
        [(69.1, 60.6), (69.1, 54.2), (73.9, 54.2), (73.9, 60.6), (69.1, 60.6)],
        [(71.5, 54.2), (71.5, 60.5)],
        [(69, 56.3), (71, 56.3)],
        [(72, 58.2), (74, 58.2)],
    ]:
        line(pts, "#ffefda", 0.55)
    a = np.asarray(im).copy()
    a[:, :, :3] = np.clip(a[:, :, :3] + (noise(0, 9, (w, w)) + wash(w, w, 65, 65) * 9)[:, :, None], 0, 255)
    art = Image.fromarray(a).resize((760, 760), Image.Resampling.LANCZOS)
    im = Image.new("RGBA", (864, 864))
    im.alpha_composite(art, (52, 74))
    im.save(out / "quill.png")


def mountains():
    w, h = 1600, 680
    y, x = np.mgrid[:h, :w] / np.array([h, w])[:, None, None]
    grain = wash(w, h, 620, 240)
    a = np.zeros_like(y)
    # 从远到近叠画山脊再用雾气淡化山脚
    for i in range(5):
        ridge = np.array(
            [
                np.interp(np.arange(w) / w, [0, 0.11, 0.23, 0.38, 0.55, 0.64, 0.71, 0.82, 0.92, 1], row)
                for row in [
                    [0.39, 0.27, 0.37, 0.48, 0.41, 0.28, 0.35, 0.14, 0.25, 0.1],
                    [0.23, 0.44, 0.38, 0.53, 0.5, 0.42, 0.35, 0.46, 0.19, 0.3],
                    [0.51, 0.43, 0.54, 0.59, 0.58, 0.55, 0.40, 0.29, 0.40, 0.22],
                    [0.42, 0.55, 0.62, 0.66, 0.65, 0.60, 0.56, 0.48, 0.39, 0.51],
                    [0.56, 0.64, 0.72, 0.75, 0.74, 0.72, 0.68, 0.61, 0.55, 0.43],
                ]
            ]
        )[i]
        for scale in (12, 30, 88, 160, 370, 1000):
            ridge += np.interp(
                np.arange(w) / w, np.linspace(0, 1, scale), noise(0, 0.22 / scale**0.72, scale)
            )
        dy = y - ridge[None, :] + 0.002 * grain
        texture = (
            wash(w, h, 105, 13) * 0.08
            + wash(w, h, 320, 19) * 0.045
            + grain * 0.04
            + wash(w, h, 28, 10) * 0.16
        )
        mist = np.clip(1 - (dy + 0.035 * wash(w, h, 10, 9)) / 0.24, 0, 1)
        layer = np.clip((0.33 + i * 0.125 + texture) * mist, 0, 1)
        a = np.where(dy >= 0, layer, a)
    shade = Image.fromarray(np.uint8(a * 255))
    d = ImageDraw.Draw(shade)

    def pine(X, Y, H):
        d.line((X, Y, X - 1, Y - H), 190, max(1, H // 43))
        for _ in range(H * 2):
            t = u(0.04, 1)
            s = r.choice([-1, 1])
            length = (1 - t) ** 0.61 * H * u(0.02, 0.24)
            xx = X + s * length
            yy = Y - t * H
            d.line((X, yy + length * 0.25, xx, yy), r.randint(90, 200))
            d.ellipse((xx - 2, yy - 1, xx + 2, yy + 1), r.randint(125, 237))

    for xx in range(w):
        if (xx > 1230 or xx < 160) and r.random() < 0.22:
            pine(xx, int(ridge[xx] * h) + 12, r.randint(16, 42) + int(49 * (xx / w) ** 17))
    for j in range(70):
        xx = u(0, w)
        yy = u(0.73, 0.92) * h
        d.line((xx, yy, xx + u(16, 124), yy), r.randint(12, 63), r.randint(1, 3))
    d.polygon([(526, 502), (552, 509), (621, 508), (642, 502), (622, 515), (548, 515)], 210)
    d.line((604, 481, 636, 522), 218, 3)
    d.ellipse((589, 463, 599, 474), 240)
    d.polygon([(582, 509), (589, 476), (598, 474), (609, 508)], 225)
    d.line((593, 480, 610, 489), 240, 5)
    d.polygon([(582, 468), (594, 460), (605, 468)], 250)
    alpha = np.asarray(shade) * np.clip((1 - y) / 0.25, 0, 1) * np.clip(y / 0.17, 0, 1)
    im = Image.new("RGBA", (w, h), "black")
    im.putalpha(Image.fromarray(np.uint8(alpha)))
    im.save(out / "mist.png")


def paper():
    w = h = 480
    g = 128 + noise(0, 32, (w, h)) + wash(w, h, 120, 120) * 17 + wash(w, h, 32, 32) * 11
    tile = Image.fromarray(np.uint8(np.clip(g, 0, 255)))
    d = ImageDraw.Draw(tile)
    for _ in range(2400):
        x, y = u(0, w), u(0, h)
        d.line((x, y, x + u(-10, 10), y + u(-6, 6)), r.randint(34, 222))
    tile.save(out / "xuan.png")

    # 笔画边缘的起伏和内部的墨色浓淡分开处理
    w, h = 720, 160
    y, x = np.mgrid[:h, :w] / np.array([h, w])[:, None, None]
    edge = wash(w, h, 12, 106) * 0.017 + wash(w, h, 34, 132) * 0.007
    body = 1 + wash(w, h, 8, 13) * 0.035 + wash(w, h, 16, 128) * 0.044 + noise(0, 0.035, (h, w))
    a = np.clip((np.minimum(x, 1 - x) + edge - 0.017) * 53, 0, 1) * np.clip(
        (np.minimum(y, 1 - y) - 0.038 + wash(w, h, 28, 5) * 0.009) * 70, 0, 1
    )
    a *= np.clip(body - 0.19 * np.abs(y - 0.5) ** 2 - 0.12 * (x > 0.87), 0, 1)
    im = Image.new("RGBA", (w, h), "black")
    im.putalpha(Image.fromarray(np.uint8(a * 255)))
    im.save(out / "stroke.png")


if __name__ == "__main__":
    feather()
    mountains()
    paper()
