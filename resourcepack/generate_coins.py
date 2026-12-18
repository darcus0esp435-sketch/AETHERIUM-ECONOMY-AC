#!/usr/bin/env python3
"""Genera las texturas de monedas (32x32, transparentes) del resource pack. Uso: python3 generate_coins.py"""
import math, os
from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "AETHERIUM-Monedas/assets/aetherium/textures/item")
# (rim_light, rim_dark, face_light, face_dark, emblem, emblem_shadow, outline, glow, gem, spiky)
PALETTE = {
 "copper":    dict(rim=(222,120,64), rimd=(140,64,34), face=(190,96,52), faced=(150,72,40), em=(255,206,150), ems=(110,50,28), line=(70,32,20), glow=None, gem=None, spiky=False),
 "iron":      dict(rim=(176,180,190), rimd=(96,100,112), face=(122,126,138), faced=(92,96,108), em=(236,240,248), ems=(58,60,72), line=(36,38,48), glow=None, gem=None, spiky=False),
 "silver":    dict(rim=(214,222,246), rimd=(120,128,170), face=(168,176,214), faced=(130,138,184), em=(255,255,255), ems=(80,86,130), line=(46,50,86), glow=(180,200,255), gem=None, spiky=False),
 "gold":      dict(rim=(255,222,90), rimd=(176,120,20), face=(240,184,48), faced=(204,144,28), em=(255,246,190), ems=(130,84,10), line=(92,56,8), glow=(255,210,80), gem=None, spiky=False),
 "platinum":  dict(rim=(226,214,250), rimd=(120,98,170), face=(168,146,214), faced=(132,108,184), em=(255,250,255), ems=(78,56,124), line=(48,32,86), glow=(190,120,255), gem=(200,90,255), spiky=False),
 "mithril":   dict(rim=(130,200,255), rimd=(40,90,170), face=(70,130,220), faced=(46,98,184), em=(226,246,255), ems=(20,52,120), line=(14,32,84), glow=(90,190,255), gem=(120,230,255), spiky=False),
 "aetherium": dict(rim=(255,214,80), rimd=(168,104,16), face=(112,52,190), faced=(80,34,150), em=(255,236,150), ems=(52,18,100), line=(40,14,70), glow=(200,100,255), gem=(230,110,255), spiky=True),
}
N = 32; CX, CY = 15.5, 16.5

def mix(a, b, t): return tuple(int(a[i]*(1-t)+b[i]*t) for i in range(3))

def draw(name, p):
    img = Image.new("RGBA", (N, N), (0, 0, 0, 0)); px = img.load()
    R = 13.5
    # resplandor exterior
    if p["glow"]:
        for y in range(N):
            for x in range(N):
                d = math.hypot(x-CX, y-CY)
                if R < d < R+2.6:
                    a = int(90*(1-(d-R)/2.6)); px[x, y] = p["glow"] + (a,)
    for y in range(N):
        for x in range(N):
            dx, dy = x-CX, y-CY; d = math.hypot(dx, dy)
            ang = math.atan2(dy, dx)
            r = R + (1.4 if p["spiky"] and int((ang+math.pi)/(2*math.pi)*16) % 2 == 0 and d > R-1 else 0)
            if d > r: continue
            light = (-dx - dy) / (2*R)        # luz arriba-izquierda
            if d > r-1.2: c = p["line"]                          # contorno
            elif d > r-4.0: c = mix(p["rimd"], p["rim"], 0.5+light*0.7)   # borde
            elif d > r-5.0: c = p["line"] if (x+y) % 2 == 0 else mix(p["rimd"], p["line"], .5)  # anillo interior
            else: c = mix(p["faced"], p["face"], 0.5+light*0.6)   # cara
            px[x, y] = tuple(max(0, min(255, v)) for v in c) + (255,)
    em, ems = p["em"], p["ems"]
    def put(x, y, c):
        if 0 <= x < N and 0 <= y < N: px[x, y] = c + (255,)
    # corona
    for x in range(12, 20): put(x, 11, em)
    for x in (12, 15, 16, 19): put(x, 10, em)
    put(12, 9, em); put(15, 9, em); put(16, 9, em); put(19, 9, em)
    for x in range(12, 20): put(x, 12, ems)
    # letra A (con sombra desplazada 1px)
    A = [(15,14),(16,14),(14,15),(17,15),(14,16),(17,16),(13,17),(18,17),(13,18),(14,18),(15,18),(16,18),(17,18),(18,18),
         (12,19),(19,19),(12,20),(19,20),(11,21),(12,21),(19,21),(20,21)]
    for x, y in A: put(x+1, y+1, ems)
    for x, y in A: put(x, y, em)
    # laureles
    for i, y in enumerate(range(15, 23)):
        put(8 + (1 if i in (0,7) else 0), y, em); put(23 - (1 if i in (0,7) else 0), y, em)
    # gemas
    if p["gem"]:
        g = p["gem"]; hi = mix(g, (255,255,255), .6)
        for (gx, gy) in ((15, 2), (15, 29)) if p["spiky"] else ((15, 3), (15, 28)):
            for dx, dy in ((0,-1),(-1,0),(0,0),(1,0),(0,1)): put(gx+dx, gy+dy, g)
            put(gx, gy, hi)
        for gx in (3, 28):
            for dx, dy in ((0,-1),(-1,0),(0,0),(1,0),(0,1)): put(gx+dx, 16+dy, g)
            put(gx, 16, hi)
    # brillo
    for x, y in ((9, 9), (10, 8), (8, 10)): put(x, y, (255, 255, 255))
    img.save(os.path.join(OUT, f"coin_{name}.png"))
    return img

os.makedirs(OUT, exist_ok=True)
imgs = [draw(n, p) for n, p in PALETTE.items()]
# vista previa ampliada (no es parte del pack)
sheet = Image.new("RGBA", (N*8*len(imgs), N*8), (36, 30, 54, 255))
for i, im in enumerate(imgs): sheet.alpha_composite(im.resize((N*8, N*8), Image.NEAREST), (i*N*8, 0))
sheet.save(os.path.join(os.path.dirname(__file__), "preview.png"))
