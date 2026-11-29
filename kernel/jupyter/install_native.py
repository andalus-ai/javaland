#!/usr/bin/env python3
"""Install the experimental JavaLand-owned Jupyter protocol kernel.

This installer deliberately uses a separate kernelspec name and artifact so it
cannot overwrite the compatibility `javaland` installation.
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
from pathlib import Path

from install import (
    NATIVE_JAR_NAME,
    latest_source_mtime,
    render_kernel_spec,
    resolve_install_base,
    resolve_native_kernel_jar,
    validate_kernel_jar_freshness,
)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Install the experimental JavaLand native Jupyter kernel")
    target = parser.add_mutually_exclusive_group()
    target.add_argument("--user", action="store_true", help="Install for the current user.")
    target.add_argument("--sys-prefix", action="store_true", help="Install into the active Python environment.")
    target.add_argument("--prefix", help="Install under a Jupyter data prefix.")
    parser.add_argument("--kernel-name", default="javaland-native")
    parser.add_argument("--display-name", default="JavaLand Native (Experimental)")
    parser.add_argument("--jar", help="Use a specific native kernel jar.")
    parser.add_argument(
        "--allow-stale-jar",
        action="store_true",
        help="Use the jar even when kernel sources are newer than the built artifact.",
    )
    parser.add_argument("--dry-run", action="store_true", help="Print the plan without writing files.")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    base_dir = Path(__file__).resolve().parent

    try:
        jar_src = resolve_native_kernel_jar(base_dir, args.jar)
        validate_kernel_jar_freshness(base_dir, jar_src, args.allow_stale_jar)
        install_base = resolve_install_base(args)
    except (FileNotFoundError, RuntimeError, subprocess.CalledProcessError) as exc:
        print(f"❌ {exc}")
        return 1

    install_dir = install_base / args.kernel_name
    template = base_dir / "src" / "main" / "resources" / "kernel-native.json"
    kernel_spec = render_kernel_spec(template, install_dir, args.display_name)

    print("JavaLand native Jupyter kernel install")
    print(f"  kernel jar:     {jar_src}")
    print(f"  install dir:    {install_dir}")
    print(f"  kernel name:    {args.kernel_name}")
    print(f"  display name:   {args.display_name}")
    print(f"  jar name:       {NATIVE_JAR_NAME}")
    if args.dry_run:
        print("  dry run:        true")
        print("  argv:")
        for arg in kernel_spec["argv"]:
            print(f"    - {arg}")
        return 0

    install_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(jar_src, install_dir / NATIVE_JAR_NAME)
    (install_dir / "kernel.json").write_text(json.dumps(kernel_spec, indent=2) + "\\n")

    print(f"✅ Experimental native kernel installed: {install_dir}")
    print("   The compatibility 'javaland' kernelspec is unchanged.")
    print("   Verify with: jupyter kernelspec list")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
