#!/usr/bin/env bash
# Dumps everything useful about the Fire Stick into scan/<timestamp>/
source "$(dirname "$0")/env.sh"
set -u
out="$FS_ROOT/scan/$(date +%Y%m%d-%H%M%S)"; mkdir -p "$out"
s() { adb shell "$@" 2>&1; }
echo "Writing to $out"
s getprop                                   > "$out/getprop.txt"
s pm list packages -f                       > "$out/packages-all.txt"
s pm list packages -3                       > "$out/packages-3rdparty.txt"
s pm list packages -d                       > "$out/packages-disabled.txt"
s cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME > "$out/home-launcher.txt"
s cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME > "$out/home-candidates.txt"
s settings list secure                      > "$out/settings-secure.txt"
s settings list global                      > "$out/settings-global.txt"
s settings list system                      > "$out/settings-system.txt"
s dumpsys input                             > "$out/input.txt"
s dumpsys bluetooth_manager                 > "$out/bluetooth.txt"
s dumpsys display                           > "$out/display.txt"
s dumpsys meminfo                           > "$out/meminfo.txt"
s dumpsys accessibility                     > "$out/accessibility.txt"
s dumpsys activity activities               > "$out/activities.txt"
s df -h                                     > "$out/storage.txt"
s cat /proc/cpuinfo                         > "$out/cpuinfo.txt"
s id                                        > "$out/shell-id.txt"
s which su                                  > "$out/su-check.txt"
{
  echo "== Summary =="
  for p in ro.product.model ro.product.name ro.build.version.name ro.build.version.fireos ro.build.version.number \
           ro.build.version.release ro.build.version.sdk ro.build.display.id ro.build.date ro.hardware ro.board.platform \
           ro.boot.verifiedbootstate ro.secure ro.debuggable; do
    printf '%-32s %s\n' "$p" "$(adb shell getprop $p | tr -d '\r')"
  done
  echo; echo "Home launcher:"; cat "$out/home-launcher.txt"
  echo; echo "3rd-party apps: $(wc -l < "$out/packages-3rdparty.txt")   total packages: $(wc -l < "$out/packages-all.txt")"
  echo; echo "Input devices:"; grep -E "^\s+[0-9]+: " "$out/input.txt" | head -30
  echo; echo "Bonded BT devices:"; grep -A20 -i "Bonded devices" "$out/bluetooth.txt" | head -20
  echo; echo "Enabled accessibility services:"; grep enabled_accessibility "$out/settings-secure.txt"
  echo; echo "Root (su):"; cat "$out/su-check.txt"
} | tee "$out/SUMMARY.txt"
