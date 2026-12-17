#!/usr/bin/env python3
"""Shared local and CI source checks. Hooks inspect the exact Git tree."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from contextlib import contextmanager

ROOT = Path(__file__).resolve().parents[1]
QUICK = ("check-file-lines.py", "verify-architecture.py")
FULL = (
    "check-file-lines.py", "test-file-lines.py", "verify-architecture.py",
    "verify-opalcast-wire.py", "plugin-policy.py", "test-build-plugins.py",
    "test-release-isolation.py", "test-cast-soak.py", "test-clean-code-gate.py", "test-resource-language-keys.py",
)


def git(root, *args, env=None, capture=False):
    result = subprocess.run(
        ["git", *args], cwd=root, env=env, check=True, text=True,
        stdout=subprocess.PIPE if capture else None,
    )
    return result.stdout.strip() if capture else None


def clean_git_env(root):
    env = os.environ.copy()
    # Commit/push hooks can inherit GIT_DIR, GIT_INDEX_FILE, etc. Never let
    # those redirect the isolated checkout or nested regression-test repos.
    for name in git(root, "rev-parse", "--local-env-vars", capture=True).splitlines():
        env.pop(name, None)
    return env


@contextmanager
def snapshot(root, tree):
    env = clean_git_env(root)
    objects = Path(git(root, "rev-parse", "--git-path", "objects", capture=True))
    if not objects.is_absolute():
        objects = root / objects
    objects = objects.resolve()
    fmt = git(root, "rev-parse", "--show-object-format", capture=True)
    with tempfile.TemporaryDirectory(prefix="opaldesk-gate-") as tmp:
        target = Path(tmp)
        git(target, "init", "-q", "--template=", f"--object-format={fmt}", env=env)
        # Reuse the existing immutable object database, without copying history,
        # modifying the user's index, touching their working tree or running hooks.
        alternates = target / ".git" / "objects" / "info" / "alternates"
        alternates.write_text(objects.as_posix() + "\n", encoding="utf-8")
        git(target, "read-tree", tree, env=env)
        git(target, "-c", "core.autocrlf=false", "checkout-index", "--all", env=env)
        yield target, env


def run_checks(root, checks, env, warn=False):
    for name in checks:
        args = ["--warn-lines", "700"] if warn and name == "check-file-lines.py" else []
        print(f"==> {name}", flush=True)
        subprocess.run([sys.executable, str(root / "scripts" / name), *args],
                       cwd=root, env=env, check=True)


def pre_commit(root):
    git(root, "diff", "--cached", "--check")
    tree = git(root, "write-tree", capture=True)
    with snapshot(root, tree) as (target, env):
        run_checks(target, QUICK, env, warn=True)


def pre_push(root, lines):
    trees = set()
    for line in lines:
        fields = line.split()
        if not fields:
            continue
        if len(fields) != 4:
            raise ValueError("Invalid pre-push ref record")
        local_ref, local_oid, _remote_ref, _remote_oid = fields
        if set(local_oid) == {"0"}:  # deletion
            continue
        tree = git(root, "rev-parse", "--verify", local_oid + "^{tree}", capture=True)
        if tree in trees:
            continue
        trees.add(tree)
        print(f"Checking push snapshot: {local_ref} ({local_oid[:12]})", flush=True)
        with snapshot(root, tree) as (target, env):
            run_checks(target, FULL, env)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("quick", "full", "pre-commit", "pre-push"),
                        nargs="?", default="full")
    args = parser.parse_args()
    try:
        if args.mode == "pre-commit":
            pre_commit(ROOT)
        elif args.mode == "pre-push":
            pre_push(ROOT, sys.stdin)
        else:
            run_checks(ROOT, QUICK if args.mode == "quick" else FULL,
                       clean_git_env(ROOT), warn=args.mode == "quick")
    except (subprocess.CalledProcessError, OSError, ValueError) as exc:
        print(f"Clean Code Gate FAILED: {exc}", file=sys.stderr)
        return 1
    print("Clean Code Gate PASSED", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
