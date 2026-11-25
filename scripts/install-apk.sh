#!/usr/bin/env bash
# Usage: scripts/install-apk.sh apks/something.apk
source "$(dirname "$0")/env.sh"
adb install -r "$@"
