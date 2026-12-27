# -*- coding: utf-8 -*-
"""
Генератор иконки 512x512 для карточки RuStore.
Требуется: pip install Pillow
Запуск: python make_icon.py [выходной_файл.png]
"""
from PIL import Image, ImageDraw
import os
import sys

# Рисуем в увеличенном масштабе, потом уменьшаем — это даёт сглаживание
RENDER = 2048
OUTPUT = 512
SCALE = RENDER / 108.0   # 108 — viewport из vector drawables


def s(x, y):
    return (x * SCALE, y * SCALE)


def pts(points_):
    return [s(x, y) for x, y in points_]


def bezier(p0, p1, p2, p3, n=30):
    """Кубическая кривая Безье: n точек (не включая p0, включая p3)."""
    out = []
    for i in range(1, n + 1):
        t = i / n
        mt = 1 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        out.append((x, y))
    return out


def shield_outer():
    # M 54,24 L 82,36 L 82,58 C 82,74 70,84 54,88 C 38,84 26,74 26,58 Z
    p = [(54, 24), (82, 36), (82, 58)]
    p += bezier((82, 58), (82, 74), (70, 84), (54, 88), 24)
    p += bezier((54, 88), (38, 84), (26, 74), (26, 58), 24)
    return p


def shield_inner():
    # M 54,29 L 77,39 L 77,57 C 77,70 67,79 54,83 C 41,79 31,70 31,57 Z
    p = [(54, 29), (77, 39), (77, 57)]
    p += bezier((77, 57), (77, 70), (67, 79), (54, 83), 24)
    p += bezier((54, 83), (41, 79), (31, 70), (31, 57), 24)
    return p


def build():
    img = Image.new("RGB", (RENDER, RENDER), "#1E3A8A")
    d = ImageDraw.Draw(img)

    # Красная диагональная полоса внизу
    d.polygon(pts([(0, 78), (108, 58), (108, 108), (0, 108)]), fill="#DC2626")

    # Белый внешний щит
    d.polygon(pts(shield_outer()), fill="#FFFFFF")

    # Синий внутренний щит
    d.polygon(pts(shield_inner()), fill="#1E3A8A")

    # Белые буквы «ХТ»
    x_path = [(37, 46), (42, 46), (45, 51), (48, 46), (53, 46), (48, 54),
              (53, 63), (48, 63), (45, 57), (42, 63), (37, 63), (42, 54)]
    t_path = [(55, 46), (71, 46), (71, 50), (65, 50), (65, 63), (61, 63),
              (61, 50), (55, 50)]
    d.polygon(pts(x_path), fill="#FFFFFF")
    d.polygon(pts(t_path), fill="#FFFFFF")

    return img.resize((OUTPUT, OUTPUT), Image.LANCZOS)


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "icon_512.png"
    img = build()
    img.save(out, "PNG", optimize=True)
    size_kb = os.path.getsize(out) / 1024
    print(f"Сохранено: {os.path.abspath(out)}  ({size_kb:.1f} КБ)")