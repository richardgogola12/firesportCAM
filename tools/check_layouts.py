#!/usr/bin/env python3
"""
Kontrola pred zostavením: rozloženia s variantmi (layout/, layout-port/, layout-land/…)
musia mať rovnaké prvky (android:id). Inak by findViewById v jednej orientácii vrátil null
a aplikácia by pri štarte spadla.
"""
import pathlib, re, sys

res = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res"
by_name = {}
for d in res.glob("layout*"):
    for f in d.glob("*.xml"):
        ids = set(re.findall(r'android:id="@\+id/(\w+)"', f.read_text(encoding="utf-8")))
        by_name.setdefault(f.name, {})[d.name] = ids

bad = False
for name, variants in sorted(by_name.items()):
    if len(variants) < 2:
        continue
    allids = set().union(*variants.values())
    for v, ids in sorted(variants.items()):
        missing = sorted(allids - ids)
        if missing:
            bad = True
            print(f"CHYBA: {v}/{name} nemá prvky: {', '.join(missing)}")
if bad:
    sys.exit(1)
print("Rozloženia OK:", ", ".join(f"{n} ({len(v)} varianty)" for n, v in by_name.items() if len(v) > 1))
