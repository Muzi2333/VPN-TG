#!/usr/bin/env python3
"""Check that the VPN TG patch layer survived an upstream rebase.

The upstream-sync workflow runs this on the checked-out tree before doing any work, and
again on the rebased tree before pushing. A clean `git rebase` only means git saw no
conflicts; a patch that was replaced by upstream's file during manual conflict resolution
still looks "clean". Comparing the tree against patches/patch-integrity.json catches that.

Usage:
    python3 scripts/verify-patches.py [--root REPO_ROOT] [--report FILE]

Exit codes: 0 = all checks passed, 1 = patch layer incomplete, 2 = manifest/script error.
"""
import argparse
import json
import sys
from pathlib import Path

MANIFEST = "patches/patch-integrity.json"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", default=str(Path(__file__).resolve().parent.parent))
    parser.add_argument("--report", default=None, help="write a Markdown failure report here")
    args = parser.parse_args()

    root = Path(args.root)
    manifest_path = root / MANIFEST
    if not manifest_path.is_file():
        print("::error::Missing %s — the patch-integrity manifest itself was lost" % MANIFEST)
        return 2
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    except Exception as exc:
        print("::error::Cannot read %s: %s" % (MANIFEST, exc))
        return 2

    required = manifest.get("required_files", [])
    markers = manifest.get("markers", {})
    forbidden = manifest.get("forbidden", {})

    missing_files, missing_markers, present_forbidden = [], [], []
    marker_count = 0
    forbidden_count = 0

    for path in required:
        if not (root / path).is_file():
            missing_files.append(path)

    cache = {}

    def read(path):
        if path not in cache:
            p = root / path
            cache[path] = p.read_text(encoding="utf-8", errors="replace") if p.is_file() else None
        return cache[path]

    for path, snippets in markers.items():
        text = read(path)
        for snippet in snippets:
            marker_count += 1
            if text is None or snippet not in text:
                missing_markers.append((path, snippet))

    for path, snippets in forbidden.items():
        text = read(path)
        for snippet in snippets:
            forbidden_count += 1
            if text is not None and snippet in text:
                present_forbidden.append((path, snippet))

    total = len(missing_files) + len(missing_markers) + len(present_forbidden)
    print("[verify-patches] files=%d markers=%d forbidden=%d failures=%d"
          % (len(required), marker_count, forbidden_count, total))

    if total:
        for path in missing_files:
            print("  missing file: %s" % path)
        for path, snippet in missing_markers:
            print("  missing marker: %s -> %r" % (path, snippet))
        for path, snippet in present_forbidden:
            print("  forbidden marker present: %s -> %r" % (path, snippet))
        if args.report:
            lines = [
                "# VPN TG patch-layer integrity check failed",
                "",
                "A VPN TG patch is missing from the tree, so **nothing was pushed**.",
                "",
                "- Required files checked: %d" % len(required),
                "- Patch markers checked: %d" % marker_count,
                "- Forbidden (old/broken) markers checked: %d" % forbidden_count,
                "- Failures: %d" % total,
                "",
            ]
            if missing_files:
                lines += ["## Missing files", ""] + ["- `%s`" % p for p in missing_files] + [""]
            if missing_markers:
                lines += ["## Missing patch markers", ""] + [
                    "- `%s`: `%s`" % (p, s) for p, s in missing_markers
                ] + [""]
            if present_forbidden:
                lines += ["## Old/broken code still present", ""] + [
                    "- `%s`: `%s`" % (p, s) for p, s in present_forbidden
                ] + [""]
            lines += [
                "## How to fix",
                "",
                "Re-apply the missing VPN TG lines to the files above (keep upstream's version",
                "values and new APIs), commit them onto the patch layer, then re-run",
                "`python3 scripts/verify-patches.py` locally and re-run the Upstream sync workflow.",
                "The expected markers live in `patches/patch-integrity.json`.",
                "",
            ]
            Path(args.report).write_text("\n".join(lines), encoding="utf-8")
        return 1
    print("[verify-patches] patch layer intact")
    return 0


if __name__ == "__main__":
    sys.exit(main())
