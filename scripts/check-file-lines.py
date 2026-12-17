#!/usr/bin/env python3
"""Check that all source files in the repository stay within a maximum line count."""

from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

MAX_LINES = 799
SOURCE_EXTENSIONS = frozenset({
    ".java", ".kt", ".kts", ".swift", ".rs", ".js", ".mjs", ".ts", ".jsx", ".tsx",
    ".c", ".cpp", ".cc", ".h", ".hpp", ".m", ".mm", ".go", ".py", ".sh", ".ps1",
    ".html", ".css", ".xml", ".strings", ".yml", ".yaml", ".toml", ".json",
})
THIRD_PARTY = ("bridge/native/enet/", "bridge/native/opus-1.6.1/")
EXCLUDED_DIRS = frozenset(
    {".git", "build", ".gradle", ".build", "node_modules", "target", "out", "dist"}
)


def count_lines(file_path: Path) -> int:
    with file_path.open("r", encoding="utf-8", errors="replace") as handle:
        return sum(1 for _ in handle)


def scan_repository(root: Path) -> list[tuple[int, str]]:
    results: list[tuple[int, str]] = []
    paths = subprocess.check_output(["git", "ls-files", "-co", "--exclude-standard", "-z"], cwd=root).decode().split("\0")
    for path in paths:
        source = root / path
        if source.suffix.lower() not in SOURCE_EXTENSIONS or not source.is_file() or source.is_symlink():
            continue
        if path.startswith(THIRD_PARTY) or set(Path(path).parts) & (EXCLUDED_DIRS | {"vendor"}):
            continue
        results.append((count_lines(source), path))
    return results


def parse_args(argv: list[str]) -> argparse.Namespace:
    default_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(
        description="Verify that source files do not exceed the maximum allowed line count."
    )
    parser.add_argument(
        "--max-lines",
        type=int,
        default=MAX_LINES,
        help="Maximum allowed number of lines per source file (default: 799).",
    )
    parser.add_argument(
        "--root",
        type=Path,
        default=default_root,
        help="Repository root directory to scan (default: parent of scripts/).",
    )
    parser.add_argument("--warn-lines", type=int, help="Optional non-blocking early warning threshold.")
    args = parser.parse_args(argv)
    if not 1 <= args.max_lines <= MAX_LINES:
        parser.error("--max-lines must be between 1 and 799")
    if args.warn_lines is not None and not 1 <= args.warn_lines <= args.max_lines:
        parser.error("--warn-lines must be between 1 and --max-lines")
    return args


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    root = args.root.resolve()
    max_lines = args.max_lines

    files = scan_repository(root)
    if not files:
        raise SystemExit("No sources found")
    oversized = {path: count for count, path in files if count > max_lines}
    if args.warn_lines is not None:
        for count, path in sorted(files, key=lambda item: item[1]):
            if args.warn_lines <= count <= max_lines:
                print(f"WARNING: {path}: {count} lines (approaching {max_lines})")
    for path, count in sorted(oversized.items()):
        print(f"{path}: {count} exceeds {max_lines}")
    print(f"{len(files)} source files, {len(oversized)} violations, limit {max_lines}")
    return int(bool(oversized))


if __name__ == "__main__":
    raise SystemExit(main())
