#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Run :bridge:testClasses first.
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -Xbatch -cp bridge/build/classes/java/main:bridge/build/classes/java/test \
    io.github.lengsukq.opaldesk.daemon.stream.CastBenchmark "$work/config"
