#!/bin/sh
set -eu
root=$(git rev-parse --show-toplevel)
cd "$root"
current=$(git config --get core.hooksPath || true)
if [ -n "$current" ] && [ "$current" != ".githooks" ]; then
    echo "Existing core.hooksPath=$current; merge existing hooks manually before enabling OpalDesk hooks." >&2
    exit 1
fi
if [ -z "$current" ]; then
    for name in pre-commit pre-push; do
        old=$(git rev-parse --git-path "hooks/$name")
        if [ -f "$old" ]; then
            echo "Existing hook $old; merge it manually before enabling OpalDesk hooks." >&2
            exit 1
        fi
    done
fi
for name in pre-commit pre-push; do
    test -f ".githooks/$name"
    chmod +x ".githooks/$name"
done
git config --local core.hooksPath .githooks
echo "OpalDesk Git hooks enabled: pre-commit (quick), pre-push (full)."
