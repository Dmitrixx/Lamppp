#!/usr/bin/env python3
"""Make PRoot execute its packaged Android loader, not a copy in app cache."""

from __future__ import annotations

import sys
from pathlib import Path


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("usage: patch-proot-android-loader.py <oonid-pr-root>")

    root = Path(sys.argv[1])
    launcher = root / "android/proot-engine/src/main/java/id/or/oo/pr/engine/ProotLauncher.kt"
    if not launcher.is_file():
        raise SystemExit(f"ProotLauncher.kt not found: {launcher}")

    source = launcher.read_text(encoding="utf-8")
    old = '            "PROOT_TMP_DIR", host.cacheDir.absolutePath,\n'
    new = old + '            "PROOT_LOADER", File(binDir, "proot-loader").absolutePath,\n'

    if new not in source:
        if source.count(old) != 1:
            raise SystemExit(
                f"{launcher}: expected exactly one PROOT_TMP_DIR environment entry; "
                f"found {source.count(old)}"
            )
        source = source.replace(old, new, 1)
        launcher.write_text(source, encoding="utf-8")

    print("PRoot Android loader path patched: PROOT_LOADER=prefix/bin/proot-loader")


if __name__ == "__main__":
    main()
