#!/usr/bin/env python3
"""Convierte el borrador COMPLETO de precios en un catálogo APROBADO que el plugin sí carga.
Uso (solo cuando el Arquitecto aprobó los precios):
  python3 tools/approve_price_catalog.py config/catalogs/vanilla-shop-prices.full-draft.yml src/main/resources/vanilla-shop-prices.yml
Cada proposed_unit_price_ac pasa a approved_unit_price_ac; activation queda enabled: true y mode: approved."""
import re, sys
src = open(sys.argv[1], encoding="utf-8").read()
src = src.replace("  enabled: false", "  enabled: true", 1).replace("  mode: draft", "  mode: approved", 1)
src = src.replace("proposed_unit_price_ac", "approved_unit_price_ac").replace("    status: proposed", "    status: approved")
src = src.replace("BORRADOR PARA REVISIÓN", "APROBADO")
open(sys.argv[2], "w", encoding="utf-8").write(src)
n = len(re.findall(r"approved_unit_price_ac", src))
print(f"Catálogo aprobado escrito en {sys.argv[2]} ({n} precios).")
