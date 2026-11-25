#!/usr/bin/env bash
# Build + install the custom home screen and turn on the Home-button redirect.
#   scripts/launcher.sh          build, install, enable
#   scripts/launcher.sh off      disable the redirect (Amazon's home screen comes back)
source "$(dirname "$0")/env.sh"
set -e
SVC=com.firestick.home/com.firestick.home.HomeRedirectService
if [ "${1:-}" = off ]; then
  adb shell settings put secure enabled_accessibility_services '""'
  adb shell settings put secure accessibility_enabled 0
  adb shell pkill -f fshome_daemon || true
  echo "Redirect off. Press Home to get Amazon's home screen."; exit 0
fi
cd "$FS_ROOT/launcher"
gradle -q --console=plain assembleRelease
APK=app/build/outputs/apk/release/app-release.apk
adb shell pkill -f fshome_daemon || true   # old helper keeps the old code loaded
adb install -r "$APK"
adb shell settings put secure enabled_accessibility_services "\"\""; sleep 1  # rebind so config changes apply
adb shell settings put secure enabled_accessibility_services "$SVC"
adb shell settings put secure accessibility_enabled 1
# lets the app switch its Home-button service back on if Fire OS turns it off (e.g. after a force-stop)
adb shell pm grant com.firestick.home android.permission.WRITE_SECURE_SETTINGS
adb shell am start -n com.firestick.home/.MainActivity >/dev/null
echo "Installed. Home button redirect: $(adb shell settings get secure enabled_accessibility_services)"
"$FS_ROOT/scripts/helper.sh"
