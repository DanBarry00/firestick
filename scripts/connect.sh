#!/usr/bin/env bash
# Usage: scripts/connect.sh            -> use USB
#        scripts/connect.sh 192.168.0.X -> connect over Wi-Fi (port 5555)
source "$(dirname "$0")/env.sh"
if [ -n "$1" ]; then adb connect "$1:5555"; fi
adb wait-for-device & pid=$!
sleep 5; kill $pid 2>/dev/null
adb devices -l
echo "If it says 'unauthorized', accept the 'Allow USB debugging?' prompt on the TV (tick 'Always allow')."
