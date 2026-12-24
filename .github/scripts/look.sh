#!/usr/bin/env bash
# Opens the app on the emulator that runs: the release build as a person does, then the debug build at places
# in the demo. Fails when the app ends by itself.
set -euo pipefail
app=build.servera.app
mkdir -p pictures
picture() { adb exec-out screencap -p >"pictures/$1.png"; }
crashes() {
  adb logcat -d -b crash >"pictures/$1-crashes.txt"
  if grep -q "Process: $app" "pictures/$1-crashes.txt"; then
    cat "pictures/$1-crashes.txt"
    return 1
  fi
}
# Presses what has this text on the screen.
press() {
  local at
  adb shell uiautomator dump /sdcard/screen.xml >/dev/null
  at=$(adb shell cat /sdcard/screen.xml | tr '>' '\n' | grep -F "text=\"$1\"" | head -n 1 |
    sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
  [ -n "$at" ] || { echo "nothing says $1"; return 1; }
  read -r left top right bottom <<<"$at"
  adb shell input tap $(((left + right) / 2)) $(((top + bottom) / 2))
}

adb shell settings put global window_animation_scale 0
adb logcat -b crash -c
adb install apk/release/*.apk
adb shell am start -W -n "$app/.MainActivity"
sleep 6
picture release-1-welcome
press 'Try the Demo'
sleep 5
picture release-2-demo
press Servers || true
sleep 3
picture release-3-servers
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell am start -W -n "$app/.MainActivity"
sleep 2
picture release-4-back
crashes release
adb shell pidof "$app"

adb uninstall "$app"
adb install apk/debug/*.apk
look() {
  adb shell "am start -n $app/.MainActivity --ez demo true --es look ${3:-light} --es at '$2' ${4:+--es show $4}" >/dev/null
  sleep 4
  picture "$1"
}
look warm-up /projects
sleep 4
look projects /projects
look projects-dark /projects dark
look map /projects/storefront
look service '/projects/storefront?service=api'
look deployments '/projects/storefront?service=api&tab=deployments'
look logs '/projects/storefront?service=api&tab=logs'
look variables '/projects/storefront?service=api&tab=variables'
look service-settings '/projects/storefront?service=api&tab=settings'
look database '/projects/storefront?service=postgres'
look data '/projects/storefront?service=postgres&tab=data'
look database-backups '/projects/storefront?service=postgres&tab=backups'
look health '/projects/storefront?view=health'
look add /projects/storefront light add
look search /projects light search
# The sheet under a finger, with the keyboard open: how high it stands, and that it does not tremble.
adb shell settings put secure show_ime_with_hard_keyboard 1
look search-keyboard /projects light search
adb shell screenrecord --time-limit 9 /sdcard/search.mp4 &
sleep 2
adb shell input swipe 540 700 540 1000 2500
sleep 1
adb shell input swipe 540 1200 540 700 1500
wait
adb pull /sdcard/search.mp4 pictures/search.mp4
adb shell settings put secure show_ime_with_hard_keyboard 0
look state /projects light state
look servers /servers
look settings /settings
crashes debug
