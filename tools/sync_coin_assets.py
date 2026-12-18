#!/usr/bin/env python3
"""Fuente única de las monedas: art/coins.json + art/coins/coin_<id>.png.
Genera modelos/ítems y copia las texturas al resource pack del servidor y al mod de cliente, y reconstruye el zip.
Para AÑADIR una moneda: agrega su id a art/coins.json, pon art/coins/coin_<id>.png y ejecuta este script."""
import json, os, shutil, zipfile
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ids = json.load(open(os.path.join(ROOT, "art/coins.json")))
targets = [os.path.join(ROOT, "resourcepack/AETHERIUM-Monedas/assets/aetherium"),
           os.path.join(ROOT, "client-mod/src/main/resources/assets/aetherium")]
for t in targets:
    for sub in ("textures/item", "models/item", "items"):
        d = os.path.join(t, sub); shutil.rmtree(d, ignore_errors=True); os.makedirs(d)
    for i in ids:
        src = os.path.join(ROOT, f"art/coins/coin_{i}.png")
        if not os.path.exists(src): raise SystemExit(f"falta {src}")
        shutil.copy(src, os.path.join(t, f"textures/item/coin_{i}.png"))
        json.dump({"parent": "minecraft:item/generated", "textures": {"layer0": f"aetherium:item/coin_{i}"}},
                  open(os.path.join(t, f"models/item/coin_{i}.json"), "w"))
        json.dump({"model": {"type": "minecraft:model", "model": f"aetherium:item/coin_{i}"}},
                  open(os.path.join(t, f"items/coin_{i}.json"), "w"))
pack = os.path.join(ROOT, "resourcepack/AETHERIUM-Monedas")
zpath = os.path.join(ROOT, "resourcepack/AETHERIUM-Monedas.zip")
with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED) as z:
    for r, _, fs in os.walk(pack):
        for f in sorted(fs):
            full = os.path.join(r, f); z.write(full, os.path.relpath(full, pack))
print("OK:", ", ".join(ids))
