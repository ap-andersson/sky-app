#!/bin/sh
# Copies the shared rule-matching cases from sky-alert (the source of truth) into the app's
# tests (PLAN.md D36/D39). Run after changing the cases in sky-alert.
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
src=${SKY_ALERT_DIR:-$here/../sky-alert}/internal/rules/testdata/match_cases.json
dst=$here/app/src/test/resources/match_cases.json
mkdir -p "$(dirname "$dst")"
cp "$src" "$dst"
echo "copied $src -> $dst"
