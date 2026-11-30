#!/bin/sh
# Build and run sky-alert on this machine with ./sky-alert.env. Extra args go to the binary,
# e.g. scripts/run-local.sh -test-notify
set -e
cd "$(dirname "$0")/.."
go build -o bin/sky-alert ./cmd/sky-alert
set -a; . ./sky-alert.env; set +a
exec ./bin/sky-alert "$@"
