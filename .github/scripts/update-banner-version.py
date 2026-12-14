#!/usr/bin/env python3

import re
import sys
from pathlib import Path


APK_PATTERN = re.compile(r"JODX_(\d+)\.(\d+)\.apk")


def update_banner(root: Path) -> bool:
    versions = []
    for apk in root.glob("JODX_*.apk"):
        match = APK_PATTERN.fullmatch(apk.name)
        if match:
            versions.append((int(match.group(1)), int(match.group(2))))

    if not versions:
        raise SystemExit("No root-level APK matching JODX_<major>.<minor>.apk was found")

    version = max(versions)
    banner = root / "assets" / "banner.svg"
    content = banner.read_text(encoding="utf-8")
    updated, count = re.subn(
        r"(<text\b[^>]*>)v\d+\.\d+ Latest(</text>)",
        rf"\g<1>v{version[0]}.{version[1]} Latest\g<2>",
        content,
    )
    if count != 1:
        raise SystemExit(f"Expected one latest-version label in {banner}, found {count}")

    if updated == content:
        print(f"Banner already shows v{version[0]}.{version[1]}")
        return False

    banner.write_text(updated, encoding="utf-8")
    print(f"Updated banner to v{version[0]}.{version[1]}")
    return True


if __name__ == "__main__":
    repository = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[2]
    update_banner(repository)
