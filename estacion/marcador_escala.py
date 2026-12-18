#!/usr/bin/env python3
"""
a3Des · Hoja de marcadores de escala (AprilTag 36h11)

Genera un PDF tamaño Carta para imprimir al 100 % (sin "ajustar a la página").
Cada marcador mide exactamente LADO cm de borde negro a borde negro. Incluye una
regla de 10 cm para comprobar la impresión con una huincha antes de usarla.

Uso:  python marcador_escala.py            (2 marcadores de 10 cm, ID 0 y 1)
      python marcador_escala.py --lado 15 --ids 2   (1 marcador grande para exteriores)
Luego, en la estación:  --marcador-cm 10
"""
import argparse
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

DPI = 300
CARTA = (int(8.5 * DPI), int(11 * DPI))


def cm(v):
    return int(round(v / 2.54 * DPI))


def hoja(lado_cm: float, ids: list[int], salida: Path):
    dic = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_APRILTAG_36h11)
    W, H = CARTA
    img = Image.new("L", (W, H), 255)
    d = ImageDraw.Draw(img)
    try:
        f = ImageFont.truetype("DejaVuSans.ttf", 42); fs = ImageFont.truetype("DejaVuSans.ttf", 30)
    except Exception:
        f = fs = ImageFont.load_default()
    d.text((cm(1.5), cm(1.2)), "a3Des · Marcadores de escala (AprilTag 36h11)", font=f, fill=0)
    d.text((cm(1.5), cm(2.2)), f"Lado de cada marcador: {lado_cm:g} cm de borde negro a borde negro. Imprimir al 100 %.", font=fs, fill=0)
    s = cm(lado_cm)
    y = cm(3.5)
    x = cm(1.5)
    for i in ids:
        if x + s > W - cm(1.0):
            x = cm(1.5); y += s + cm(2.0)
        m = cv2.aruco.generateImageMarker(dic, i, s, borderBits=1)
        img.paste(Image.fromarray(m), (x, y))
        d.text((x, y + s + cm(0.3)), f"ID {i} · {lado_cm:g} cm", font=fs, fill=0)
        x += s + cm(1.5)
    # regla de verificación de 10 cm
    ry = H - cm(3.0); rx = cm(1.5)
    d.line((rx, ry, rx + cm(10), ry), fill=0, width=4)
    for k in range(11):
        h = cm(0.6) if k in (0, 5, 10) else cm(0.3)
        d.line((rx + cm(k), ry, rx + cm(k), ry - h), fill=0, width=3)
    d.text((rx, ry + cm(0.3)), "Regla de control: debe medir exactamente 10 cm con una huincha.", font=fs, fill=0)
    d.text((cm(1.5), H - cm(1.5)), "Ubícalo plano en el piso o un muro, sin doblar, y que aparezca en varias fotos del escaneo.", font=fs, fill=0)
    img.save(salida, "PDF", resolution=DPI)
    return salida


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--lado", type=float, default=10.0, help="lado del marcador en cm")
    ap.add_argument("--ids", type=int, nargs="+", default=[0, 1])
    ap.add_argument("--salida", type=Path, default=Path("a3des_marcadores.pdf"))
    a = ap.parse_args()
    print("Hoja generada:", hoja(a.lado, a.ids, a.salida))
