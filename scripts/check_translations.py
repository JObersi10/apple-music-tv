#!/usr/bin/env python3
"""Check that every res/values-<lang>/strings.xml has the same keys as the English base.

Run from the repo root (or anywhere — path is resolved relative to this file):

    python3 scripts/check_translations.py

Missing keys are fine at runtime (Android falls back to English per key), so this is a
heads-up for translators/reviewers, not a build gate — exits 0 always; pass --strict to
exit 1 when any locale has missing keys, for a CI job that wants to flag it.
"""
from __future__ import annotations
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

RES_DIR = Path(__file__).resolve().parent.parent / "android" / "app" / "src" / "main" / "res"
BASE = RES_DIR / "values" / "strings.xml"


def keys_in(path: Path) -> set[str]:
    if not path.exists():
        return set()
    root = ET.parse(path).getroot()
    return {el.get("name") for el in root.findall("string") if el.get("name")}


def main() -> int:
    strict = "--strict" in sys.argv
    base_keys = keys_in(BASE)
    if not base_keys:
        print(f"error: couldn't read base strings at {BASE}")
        return 1

    locale_dirs = sorted(
        d for d in RES_DIR.iterdir()
        if d.is_dir() and d.name.startswith("values-") and (d / "strings.xml").exists()
    )
    if not locale_dirs:
        print(f"{len(base_keys)} base keys in values/strings.xml; no values-<lang>/ translations yet.")
        return 0

    any_missing = False
    print(f"Base (values/strings.xml): {len(base_keys)} keys\n")
    for d in locale_dirs:
        lang = d.name.removeprefix("values-")
        lkeys = keys_in(d / "strings.xml")
        missing = sorted(base_keys - lkeys)
        extra = sorted(lkeys - base_keys)
        status = "OK" if not missing and not extra else f"{len(missing)} missing, {len(extra)} extra"
        print(f"[{lang}] {len(lkeys)}/{len(base_keys)} keys — {status}")
        if missing:
            any_missing = True
            print(f"  missing (falls back to English, fine to leave for now):")
            for k in missing:
                print(f"    - {k}")
        if extra:
            print(f"  extra (not in the English base — likely a typo'd name=\"...\"):")
            for k in extra:
                print(f"    - {k}")

    return 1 if (strict and any_missing) else 0


if __name__ == "__main__":
    raise SystemExit(main())
