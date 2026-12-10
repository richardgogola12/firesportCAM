#!/usr/bin/env python3
"""
Pre GitHub Release: z app/build.gradle.kts a README.md vytvorí
  out/version.json  – čo číta automatická aktualizácia v aplikácii
  out/notes.md      – popis verzie (sekcia „Novinky vo verzii X“ z README)
Použitie: release_info.py <priečinok out> <názov APK súboru>
"""
import hashlib, json, os, pathlib, re, sys

root = pathlib.Path(__file__).resolve().parent.parent
out = pathlib.Path(sys.argv[1])
apk_name = sys.argv[2]
gradle = (root / "app/build.gradle.kts").read_text(encoding="utf-8")
code = int(re.search(r"versionCode = (\d+)", gradle).group(1))
name = re.search(r'versionName = "([^"]+)"', gradle).group(1)
repo = os.environ.get("GITHUB_REPOSITORY", "richardgogola12/firesportCAM")

readme = (root / "README.md").read_text(encoding="utf-8")
m = re.search(r"## Novinky vo verzii " + re.escape(name) + r"\s*\n(.*?)(?=\n## |\Z)", readme, re.S)
notes = m.group(1).strip() if m else f"Firesport Cam {name}"

apk = out / apk_name
data = apk.read_bytes()
info = {
    "versionCode": code,
    "versionName": name,
    "apkUrl": f"https://github.com/{repo}/releases/download/v{name}/{apk_name}",
    "sha256": hashlib.sha256(data).hexdigest(),
    "size": len(data),
    "notes": notes,
}
(out / "version.json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
(out / "notes.md").write_text(notes + f"\n\nAPK: `{apk_name}` (versionCode {code})\n", encoding="utf-8")
print(json.dumps({k: v for k, v in info.items() if k != "notes"}, indent=2))
