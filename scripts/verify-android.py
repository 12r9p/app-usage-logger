#!/usr/bin/env python3
"""Android静的検証: ページ初期化漏れ・未定義参照を検出する"""
import pathlib, re, sys
base = pathlib.Path(__file__).parent.parent / "android/app/src/main/java/work/st/appusagelogger"
main = (base / "MainActivity.java").read_text()
errors = []
for field in re.findall(r"private LinearLayout ((?:page\w+)(?:, page\w+)*);", main):
    for name in [n.strip() for n in field.split(",")]:
        if name.startswith("page") and f"{name} = page()" not in main:
            errors.append(f"ページ初期化漏れ: {name}")
        if name.startswith("page") and f"scrollOf({name})" not in main \
                and f"pullScrollOf({name}" not in main:
            errors.append(f"ページが画面に追加されていない: {name}")
if errors:
    print("\n".join(errors))
    sys.exit(1)
print("verify-android: OK")
