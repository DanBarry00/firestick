#!/usr/bin/env bash
# Start the instant-Home helper on the Fire TV (it runs until the stick reboots).
#   scripts/helper.sh               over USB (or whatever adb is already connected to)
#   scripts/helper.sh 192.168.0.159 over Wi-Fi
# Fire OS 7.7 doesn't let apps start it themselves, so after a reboot run this once from the PC.
# Without it, Home still lands on the custom screen, just a few seconds later (a snapshot covers the wait).
source "$(dirname "$0")/env.sh"
set -e
if [ -n "${1:-}" ]; then adb connect "$1:5555" >/dev/null; export ANDROID_SERIAL="$1:5555"; fi
APK=$(adb shell pm path com.firestick.home | head -1 | cut -d: -f2 | tr -d '\r')
adb shell pkill -f fshome_daemon || true
adb shell "CLASSPATH=$APK setsid app_process /system/bin --nice-name=fshome_daemon com.firestick.home.ShellDaemon </dev/null >/dev/null 2>&1 &"
sleep 1
echo "Home-key helper: $(adb shell 'pidof fshome_daemon || echo NOT running')"
