#!/bin/bash
# Exercises Nebula on the API 26 emulator. Any FATAL EXCEPTION from our process fails the run.
set -u
OUT=api26-out; mkdir -p $OUT
PKG=com.nebula.assistant
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
log() { echo "== $*" | tee -a $OUT/steps.txt; }
adb logcat -c
log "device: $(adb shell getprop ro.build.version.release) / API $(adb shell getprop ro.build.version.sdk)"
log "install"; adb install -r "$APK" 2>&1 | tee -a $OUT/steps.txt
log "first launch"; adb shell am start -W -n $PKG/.ui.MainActivity | tee -a $OUT/steps.txt; sleep 8; shot 01-launch
adb shell input tap 540 1600; sleep 3; shot 02-after-tap
log "overlay permission denied: app must keep working"; adb shell appops set $PKG SYSTEM_ALERT_WINDOW deny; adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.ui.MainActivity >/dev/null; sleep 6; shot 03-overlay-denied
log "overlay permission granted"; adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
log "rotation"; adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 5; shot 04-landscape
adb shell settings put system user_rotation 0; sleep 4; shot 05-portrait
log "home and back (background / foreground)"; adb shell input keyevent KEYCODE_HOME; sleep 3; shot 06-home
adb shell am start -W -n $PKG/.ui.MainActivity >/dev/null; sleep 4; shot 07-foreground
log "killed and restarted"; adb shell am kill $PKG; adb shell am force-stop $PKG; sleep 2
adb shell am start -W -n $PKG/.ui.MainActivity | tee -a $OUT/steps.txt; sleep 6; shot 08-restart
log "notch: accessibility service on, then volume (Volume state) and an app switch"
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.device.NebulaAccessibility
adb shell settings put secure accessibility_enabled 1; sleep 6
adb shell input keyevent KEYCODE_HOME; sleep 2; shot 10-notch-rest
adb shell input keyevent KEYCODE_VOLUME_UP; sleep 0.7; shot 11-notch-volume
adb shell input keyevent KEYCODE_VOLUME_DOWN; sleep 0.4; shot 12-notch-volume-b; sleep 4; shot 13-notch-settled
adb shell dumpsys window windows | grep -E "Window #|mOwnerUid|Nebula" | grep -B1 -i nebula | head -20 >> $OUT/steps.txt
log "extended run (60 s, memory before/after)"
adb shell dumpsys meminfo $PKG | grep -E "TOTAL|Graphics" | head -3 | tee -a $OUT/steps.txt
for i in $(seq 1 12); do adb shell input swipe 540 1400 540 700 200; sleep 5; done
adb shell dumpsys meminfo $PKG | grep -E "TOTAL|Graphics" | head -3 | tee -a $OUT/steps.txt
shot 09-after-minute
log "Liquid Engine (debug preview: which path draws it, and how it looks)"
adb shell am start -W -n $PKG/.voice.LiquidPreviewActivity | tee -a $OUT/steps.txt; sleep 3; shot 14-liquid; sleep 2; shot 15-liquid-later
adb shell dumpsys gfxinfo $PKG | grep -E "Total frames|Janky|percentile" | head -6 | tee -a $OUT/steps.txt
adb logcat -d -s NebulaLiquid | tee -a $OUT/steps.txt | tail -5
adb shell am force-stop $PKG
adb logcat -d > $OUT/logcat.txt
grep -n "FATAL EXCEPTION" -A25 $OUT/logcat.txt | grep -B2 -A25 "Process: $PKG" > $OUT/crashes.txt || true
if [ -s $OUT/crashes.txt ]; then log "CRASHES FOUND"; cat $OUT/crashes.txt; exit 1; fi
log "no crashes"
exit 0
