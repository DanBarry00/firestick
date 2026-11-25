#!/usr/bin/env bash
# Connect a Google Photos *shared album* link to the home-screen slideshow.
#   scripts/set-album.sh https://photos.app.goo.gl/XXXXXXXX
#   scripts/set-album.sh ""          (disconnect)
source "$(dirname "$0")/env.sh"
adb shell am broadcast -a com.firestick.home.SET_ALBUM -n com.firestick.home/.AdbControlReceiver --es url "'$1'"
adb shell am start -n com.firestick.home/.MainActivity >/dev/null
