#!/bin/zsh
# Builds the app, puts it on an emulator and takes pictures of places in the demo, for a look at a page:
#   scripts/look.sh <folder> <name>=<address>[@show] …
#   scripts/look.sh /tmp/shots map=/projects/storefront logs='/projects/storefront?service=api&tab=logs' add=/projects/storefront@add
# LOOK=dark for the dark appearance, WIDE=1 for a tablet's width, TEXT=1.6 for larger words, SKIP=1 to not build,
# TAP="x y" (in the picture's own pixels) presses there before each picture. DO="input swipe 1 2 3 4 500" runs a command there instead, for a
# drag or a hold; it knows the picture as $name.
# DEVICE names the emulator.
cd "${0:h}/.." || exit 1
A=${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb; D=${DEVICE:-emulator-5580}
[ -z "$LOCKED" ] && command -v lockf >/dev/null && { [ -n "$SKIP" ] || scripts/check.sh :app:assembleDebug || exit 1; LOCKED=1 exec lockf -k "${TMPDIR:-/tmp}/servera-android.$D.lock" "$0" "$@"; }
out=$1; shift; mkdir -p "$out"
$A -s $D install -r app/build/outputs/apk/debug/app-debug.apk | tail -1
if [ -n "$WIDE" ]; then $A -s $D shell "wm size 2560x1600; wm density 320"; fi
$A -s $D shell "settings put system font_scale ${TEXT:-1.0}; am force-stop build.servera.app; logcat -b crash -c; am start -W -n build.servera.app/.MainActivity --ez demo true --es look ${LOOK:-light}" >/dev/null
sleep 5
for one in "$@"; do
  name=${one%%=*}; rest=${one#*=}; at=${rest%%@*}; show=${rest#*@}; [ "$show" = "$rest" ] && show=
  $A -s $D shell "am start -n build.servera.app/.MainActivity --ez demo true --es at '$at' ${show:+--es show $show}" >/dev/null 2>&1
  sleep ${WAIT:-3}
  if [ -n "$TAP" ]; then $A -s $D shell input tap ${=TAP}; sleep 1.5; fi
  if [ -n "$DO" ]; then $A -s $D shell "name=$name; $DO"; sleep 1.5; fi
  $A -s $D exec-out screencap -p > "$out/$name.png"; sips -Z ${SIZE:-1300} "$out/$name.png" >/dev/null
done
$A -s $D logcat -d -b crash | grep -E "FATAL|Exception|Error|at build.servera" | head -20
if [ -n "$WIDE" ]; then $A -s $D shell "wm size reset; wm density reset"; fi
$A -s $D shell "settings put system font_scale 1.0"
