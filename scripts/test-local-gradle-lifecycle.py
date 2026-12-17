#!/usr/bin/env python3
"""Check local Gradle lifecycle arguments without starting a JVM."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
FLAGS = ["--no-daemon", "-Pkotlin.compiler.execution.strategy=in-process"]


class GradleLifecycleTest(unittest.TestCase):
    def wrapper_args(self, platform="Darwin", args=(), **overrides):
        with tempfile.TemporaryDirectory() as directory:
            bin_dir = Path(directory) / "bin"
            bin_dir.mkdir()
            for name, script in {
                "uname": f"#!/bin/sh\nprintf '%s\\n' '{platform}'\n",
                "java": '#!/bin/sh\nprintf "%s\\n" "$@"\n',
            }.items():
                path = bin_dir / name
                path.write_text(script)
                path.chmod(0o755)
            env = os.environ.copy()
            for key in ("CI", "OPALDESK_KEEP_BUILD_DAEMONS", "JAVA_OPTS", "GRADLE_OPTS"):
                env.pop(key, None)
            env.update(JAVA_HOME=directory, PATH=f"{bin_dir}:{env['PATH']}", **overrides)
            result = subprocess.run(
                ["sh", str(ROOT / "gradlew"), *args], env=env,
                cwd=ROOT, capture_output=True, text=True, check=True,
            )
            argv = result.stdout.splitlines()
            return argv[argv.index("-jar") + 2:]

    def test_local_mac_defaults(self):
        args = [":helper:assembleRelease", "-PopalBuildBatch=r2"]
        self.assertEqual(self.wrapper_args(args=args), FLAGS + args)

    def test_ci_unchanged(self):
        self.assertEqual(self.wrapper_args(args=["help"], CI="true"), ["help"])

    def test_linux_unchanged(self):
        self.assertEqual(self.wrapper_args(platform="Linux", args=["help"]), ["help"])

    def test_warm_build_opt_out(self):
        self.assertEqual(self.wrapper_args(args=["help"], OPALDESK_KEEP_BUILD_DAEMONS="1"), ["help"])

    def test_explicit_daemon_and_admin_commands(self):
        for args in (["--daemon", "help"], ["--status"], ["--stop"]):
            with self.subTest(args=args):
                self.assertEqual(self.wrapper_args(args=args), args)


if __name__ == "__main__":
    unittest.main()
