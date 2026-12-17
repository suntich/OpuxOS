#!/usr/bin/env python3
"""Regression tests for the repository source limit."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

CHECK = Path(__file__).with_name("check-file-lines.py")


class SourceLimitTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        subprocess.run(["git", "init", "-q"], cwd=self.root, check=True)
        self.file = self.root / "Tracked.kt"
        self.file.write_text("// test\n" * 799)
        subprocess.run(["git", "add", self.file.name], cwd=self.root, check=True)

    def check_gate(self, expected, *args):
        result = subprocess.run(
            [sys.executable, str(CHECK), "--root", str(self.root), *args],
            text=True, capture_output=True,
        )
        self.assertEqual(expected, result.returncode, result.stdout + result.stderr)
        return result.stdout

    def test_exact_boundary_including_unterminated_line(self):
        self.check_gate(0)
        self.file.write_text("// test\n" * 799 + "// last")
        self.assertIn("Tracked.kt: 800", self.check_gate(1))
        self.check_gate(2, "--max-lines", "800")

    def test_new_sources_and_ignored_output(self):
        (self.root / ".gitignore").write_text("generated/\n")
        for directory in ("generated", "vendor"):
            target = self.root / directory
            target.mkdir()
            (target / "library.js").write_text("// test\n" * 800)
        self.check_gate(0)
        (self.root / "New page.html").write_text("<br>\n" * 800)
        self.assertIn("New page.html: 800", self.check_gate(1))


if __name__ == "__main__":
    unittest.main()
