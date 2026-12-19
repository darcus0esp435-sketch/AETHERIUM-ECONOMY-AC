#!/usr/bin/env python3
"""Recorta las 7 monedas de la lámina (fondo de ajedrez horneado) a PNG transparentes cuadrados.
Uso: python3 cutout_coins.py <lamina.png> <carpeta_salida> [tamaño]"""
import sys, os
import numpy as np
from PIL import Image
from scipy import ndimage as ndi

src, out = sys.argv[1], sys.argv[2]
size = int(sys.argv[3]) if len(sys.argv) > 3 else 256
names = ["copper", "iron", "silver", "gold", "platinum", "mithril", "aetherium"]
os.makedirs(out, exist_ok=True)
rgb = np.array(Image.open(src).convert("RGB")).astype(int)
mx, mn = rgb.max(2), rgb.min(2)
# píxel de fondo: gris neutro claro (cuadros blancos y grises del ajedrez)
neutral = ((mx - mn) <= 10) & (mn >= 195)
# solo el fondo conectado con el borde de la imagen (lo claro dentro de las monedas queda protegido por el contorno)
lab, _ = ndi.label(neutral)
edge = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))) - {0}
bg = np.isin(lab, list(edge))
fg = ~bg
fg = ndi.binary_opening(fg, iterations=2)
fg = ndi.binary_closing(fg, iterations=1)
fg = ndi.binary_fill_holes(fg)
# La lámina es 4 monedas arriba y 3 abajo; algunas se tocan en las puntas, así que se separa por celdas.
cells = [(0, 440, 0, 390), (0, 440, 390, 765), (0, 440, 765, 1148), (0, 440, 1148, 1536),
         (440, 1024, 0, 480), (440, 1024, 480, 952), (440, 1024, 952, 1536)]
masks = []
for (y0, y1, x0, x1) in cells:
    cell = np.zeros_like(fg); cell[y0:y1, x0:x1] = fg[y0:y1, x0:x1]
    l, c = ndi.label(cell)
    big = 1 + int(np.argmax(ndi.sum(cell, l, range(1, c + 1))))
    masks.append(l == big)
def peel_checker(m):
    """Quita restos del ajedrez pegados al borde: píxeles gris-claro neutros conectados con el fondo (hasta 5 pasadas)."""
    cand = ((mx - mn) <= 26) & (mn >= 165)
    for _ in range(5):
        edge = m & ~ndi.binary_erosion(m, iterations=1)
        rm = edge & cand
        if not rm.any(): break
        m = m & ~rm
    return ndi.binary_opening(m, iterations=1)

for name, mk in zip(names, masks):
    m = peel_checker(ndi.binary_erosion(mk, iterations=1))
    m = ndi.binary_fill_holes(m)
    lab2, c2 = ndi.label(m)
    if c2 > 1: m = lab2 == (1 + int(np.argmax(ndi.sum(m, lab2, range(1, c2 + 1)))))
    alpha = ndi.gaussian_filter(m.astype(float), 0.7)
    # descontaminación de color: el borde toma el color del interior más cercano (sin tinte gris del fondo)
    inner = ndi.binary_erosion(m, iterations=3)
    idx = ndi.distance_transform_edt(~inner, return_distances=False, return_indices=True)
    clean = rgb[idx[0], idx[1]]
    base = np.where(inner[..., None], rgb, clean)
    rgb_out = base
    ys, xs = np.where(m)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    rgba = np.dstack([rgb_out.clip(0, 255).astype(np.uint8), (alpha * 255).astype(np.uint8)])[y0:y1, x0:x1]
    im = Image.fromarray(rgba, "RGBA")
    side = max(im.size); sq = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    sq.paste(im, ((side - im.width) // 2, (side - im.height) // 2))
    sq = sq.resize((size, size), Image.LANCZOS)
    sq.save(os.path.join(out, f"coin_{name}.png"))
    print(name, (x0, y0, x1, y1))
