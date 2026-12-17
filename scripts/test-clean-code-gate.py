#!/usr/bin/env python3
"""Exercise real Git hooks against isolated repositories, without network access."""

import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SOURCE = Path(__file__).resolve().parents[1]
FULL_STUBS = (
    "test-file-lines.py", "verify-architecture.py", "verify-opalcast-wire.py",
    "plugin-policy.py", "test-build-plugins.py", "test-release-isolation.py",
    "test-cast-soak.py", "test-clean-code-gate.py", "test-resource-language-keys.py",
)


class LocalGateTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name) / "work"
        self.root.mkdir()
        self.remote = Path(temporary.name) / "remote.git"
        self.git("init", "-q", "--template=", "-b", "main")
        self.git("config", "user.name", "Gate Test")
        self.git("config", "user.email", "gate@example.invalid")
        self.git("config", "core.autocrlf", "false")
        (self.root / "scripts").mkdir()
        for name in ("clean-code-gate.py", "check-file-lines.py", "install-git-hooks.sh"):
            shutil.copyfile(SOURCE / "scripts" / name, self.root / "scripts" / name)
        shutil.copytree(SOURCE / ".githooks", self.root / ".githooks")
        for name in FULL_STUBS:
            (self.root / "scripts" / name).write_text("pass\n", encoding="utf-8")
        (self.root / "scripts" / "verify-opalcast-wire.py").write_text(
            "from pathlib import Path\n"
            "assert not Path('bad-wire').exists(), 'wire check failed'\n", encoding="utf-8")
        self.file = self.root / "Source.kt"
        self.file.write_text("// test\n" * 799, encoding="utf-8")
        self.git("add", ".")
        self.git("commit", "-qm", "fixture")
        self.install()

    def run_command(self, *args, expected=0, cwd=None):
        result = subprocess.run(args, cwd=cwd or self.root, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.assertEqual(result.returncode, expected, result.stdout)
        return result.stdout

    def git(self, *args, expected=0):
        return self.run_command("git", *args, expected=expected)

    def install(self, expected=0):
        return self.run_command("sh", "scripts/install-git-hooks.sh", expected=expected)

    def test_staged_tree_passes_despite_unstaged_violation(self):
        self.file.write_text("// staged\n" * 799, encoding="utf-8")
        self.git("add", "Source.kt")
        self.file.write_text("// unstaged\n" * 800, encoding="utf-8")
        output = self.git("commit", "-m", "valid staged change")
        self.assertIn("WARNING: Source.kt: 799", output)
        self.assertIn("Clean Code Gate PASSED", output)
        self.assertEqual(self.file.read_text().count("\n"), 800)
        self.assertIn("Source.kt", self.git("status", "--porcelain"))

    def test_staged_violation_rejected_despite_worktree_fix(self):
        self.file.write_text("// staged\n" * 800, encoding="utf-8")
        self.git("add", "Source.kt")
        self.file.write_text("// fixed only in worktree\n", encoding="utf-8")
        before = self.git("rev-parse", "HEAD").strip()
        output = self.git("commit", "-m", "invalid staged change", expected=1)
        self.assertIn("Source.kt: 800 exceeds 799", output)
        self.assertEqual(before, self.git("rev-parse", "HEAD").strip())

    def test_push_checks_commit_not_dirty_worktree(self):
        self.run_command("git", "init", "-q", "--bare", str(self.remote))
        self.file.write_text("// dirty\n" * 800, encoding="utf-8")
        self.assertIn("Clean Code Gate PASSED", self.git("push", str(self.remote), "main"))
        (self.root / "bad-wire").write_text("bad\n", encoding="utf-8")
        self.git("add", "bad-wire")
        self.git("commit", "-qm", "quick check passes")
        (self.root / "bad-wire").unlink()
        result = self.git("push", str(self.remote), "main", expected=1)
        self.assertIn("wire check failed", result)
        self.assertIn("Clean Code Gate FAILED", result)

    def test_install_is_idempotent_and_preserves_custom_hooks(self):
        self.install()
        self.git("config", "core.hooksPath", "custom-hooks")
        self.assertIn("Existing core.hooksPath", self.install(expected=1))
        self.assertEqual("custom-hooks", self.git("config", "--get", "core.hooksPath").strip())


if __name__ == "__main__":
    unittest.main()
