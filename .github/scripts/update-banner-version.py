#!/usr/bin/env python3

import re
import sys
from pathlib import Path


APK_PATTERN = re.compile(r"JODX_(\d+)\.(\d+)\.apk")


def update_banner(root: Path) -> None:
    versions = []
    for apk in root.glob("JODX_*.apk"):
        match = APK_PATTERN.fullmatch(apk.name)
        if match:
            versions.append((int(match.group(1)), int(match.group(2))))

    if not versions:
        raise SystemExit("No root-level APK matching JODX_<major>.<minor>.apk was found")

    version = max(versions)
    version_text = f"{version[0]}.{version[1]}"
    assets = root / "assets"
    source = assets / "banner.svg"
    content = source.read_text(encoding="utf-8")
    updated, count = re.subn(
        r"(<text\b[^>]*>)v\d+\.\d+ Latest(</text>)",
        rf"\g<1>v{version_text} Latest\g<2>",
        content,
    )
    if count != 1:
        raise SystemExit(f"Expected one latest-version label in {source}, found {count}")

    source.write_text(updated, encoding="utf-8")
    target = assets / f"banner-v{version_text}.svg"
    cache_busted_content = "\n".join(line.rstrip() for line in updated.splitlines()) + "\n"
    target.write_text(cache_busted_content, encoding="utf-8")

    readme = root / "README.md"
    readme_text = readme.read_text(encoding="utf-8")
    updated_readme, count = re.subn(
        r'<img src="assets/banner(?:-v\d+\.\d+)?\.svg"',
        f'<img src="assets/banner-v{version_text}.svg"',
        readme_text,
        count=1,
    )
    if count != 1:
        raise SystemExit(f"Expected one banner image reference in {readme}, found {count}")
    readme.write_text(updated_readme, encoding="utf-8")

    for old_banner in assets.glob("banner-v*.svg"):
        if old_banner != target:
            old_banner.unlink()

    print(f"Updated banner and README to v{version_text}")


if __name__ == "__main__":
    repository = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[2]
    update_banner(repository)
