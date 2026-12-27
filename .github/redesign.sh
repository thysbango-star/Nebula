#!/usr/bin/env bash
# Nebula 3.6 with the redesign on the emulator. Seeds sample tasks, a chat and files (titles in [brackets], so
# nobody mistakes them for real ones), skips the welcome tour, then walks Home, Chats, a chat with a task waiting
# for approval, Tasks and its filters, a task's steps, Files, Settings, the same screens in dark mode, and Talk.
# A screenshot at each step and a film of the whole walk. Taps go to text found on screen (uiautomator).
set -u
OUT=redesign
mkdir -p "$OUT"
PKG=com.nebula.assistant
adb install -r -g Nebula-debug.apk
{
  echo "Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"
  adb shell wm size | tr -d '\r'
  adb shell wm density | tr -d '\r'
} > "$OUT/device.txt"
cat "$OUT/device.txt"
SIZE=$(adb shell wm size | tr -d '\r' | awk '{print $3}')
W=${SIZE%x*}; H=${SIZE#*x}
adb shell input keyevent 82 || true
adb shell cmd uimode night no || true

# ---- sample data, written into the app's own storage (debug builds allow run-as)
NOW=$(( $(date +%s) * 1000 ))
python3 - "$NOW" <<'PY'
import json, sys
now = int(sys.argv[1]); base = '/data/user/0/com.nebula.assistant/files/nebula/demo/'
def step(i, label, status='DONE', verified=True): return {"id": f"s{i}", "label": label, "status": status, "detail": "", "verified": verified, "at": now}
tasks = [
  {"id": "t1", "title": "Message [Contact]", "conversationId": "c1", "status": "REQUIRES_INPUT", "plan": [],
   "steps": [step(1, "Found [Contact] in contacts"), step(2, "Wrote the message")], "summary": "", "fileIds": [],
   "input": {"kind": "confirm", "question": "Send this to [Contact]?\n“Hi, I’m running late. I’ll be there soon.”", "options": ["Send", "Change"],
             "multiple": False, "pendingAction": None, "toolCallId": None},
   "kind": "message", "createdAt": now - 7200_000, "updatedAt": now - 60_000, "dueAt": 0},
  {"id": "t2", "title": "[Report] as a PDF", "conversationId": "c2", "status": "COMPLETED", "plan": ["Read [Report]", "Write the summary", "Save it as a PDF"],
   "steps": [step(1, "Read [Report]"), step(2, "Wrote the summary"), step(3, "Saved [Report].pdf in Downloads/Nebula"), step(4, "Opened the file to check it")],
   "summary": "Saved [Report].pdf in Downloads/Nebula.", "fileIds": ["f4"], "input": None,
   "kind": "document", "createdAt": now - 9000_000, "updatedAt": now - 8000_000, "dueAt": 0},
  {"id": "t3", "title": "Call [Contact]", "conversationId": "c3", "status": "COMPLETED", "plan": [],
   "steps": [step(1, "Found [Contact] in contacts"), step(2, "Phone went off-hook")], "summary": "Called [Contact].", "fileIds": [], "input": None,
   "kind": "phone", "createdAt": now - 12000_000, "updatedAt": now - 11000_000, "dueAt": 0},
  {"id": "t4", "title": "Post on [App]", "conversationId": "c4", "status": "FAILED", "plan": [],
   "steps": [step(1, "Opened [App]"), step(2, "Looked for the Post button", "FAILED", False)], "summary": "[App] didn’t show a Post button.", "fileIds": [], "input": None,
   "kind": "screen", "createdAt": now - 15000_000, "updatedAt": now - 14000_000, "dueAt": 0},
]
convs = [{"id": "c1", "title": "Message [Contact]", "createdAt": now - 7200_000, "updatedAt": now - 300_000, "messages": [
  {"id": "m1", "role": "user", "text": "Tell [Contact] I’m running late", "taskId": None, "fileIds": [], "sources": [], "at": now - 7200_000},
  {"id": "m2", "role": "assistant", "text": "Here’s the message.", "taskId": "t1", "fileIds": [], "sources": [], "at": now - 7100_000}]}]
def f(i, title, ext, mime): return {"id": i, "title": title, "fileName": f"{title}.{ext}", "ext": ext, "mime": mime, "path": base + f"{i}.{ext}",
  "publicUri": None, "specPath": None, "size": 24576, "taskId": None, "createdAt": now - 3600_000, "updatedAt": now - 3600_000}
files = [f("f1", "[Document]", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
         f("f2", "[Budget]", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
         f("f3", "[Pitch]", "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
         f("f4", "[Report]", "pdf", "application/pdf"),
         f("f5", "[Guest list]", "csv", "text/csv"),
         f("f6", "[Notes]", "md", "text/markdown")]
for name, data in [("tasks.json", tasks), ("conversations.json", convs), ("files.json", files)]:
    open(f"/tmp/{name}", "w").write(json.dumps(data))
open("/tmp/nebula.xml", "w").write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
    "    <boolean name=\"onboarded\" value=\"true\" />\n    <boolean name=\"intro_seen\" value=\"true\" />\n    <boolean name=\"lighter_effects\" value=\"false\" />\n</map>\n")
open("/tmp/demo-files.txt", "w").write(" ".join(x["path"] for x in files))
PY
for n in tasks.json conversations.json files.json nebula.xml; do adb push "/tmp/$n" "/data/local/tmp/$n" >/dev/null; adb shell chmod 644 "/data/local/tmp/$n"; done
adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs files/nebula/demo && cp /data/local/tmp/nebula.xml shared_prefs/nebula.xml && cp /data/local/tmp/tasks.json /data/local/tmp/conversations.json /data/local/tmp/files.json files/nebula/'"
for p in $(cat /tmp/demo-files.txt); do adb shell "run-as $PKG sh -c 'echo demo > $p'"; done
adb shell "run-as $PKG ls -R files/nebula shared_prefs" | tr -d '\r' > "$OUT/seeded.txt"; cat "$OUT/seeded.txt"

shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }
# Taps the centre of the first view whose text or description is exactly $1 (or contains it, with a second argument "part").
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  local b
  b=$(python3 - "$1" "${2:-}" <<'PY'
import re, sys, html
want, part = sys.argv[1], sys.argv[2] == 'part'
xml = open('/tmp/ui.xml', encoding='utf-8', errors='replace').read()
for m in re.finditer(r'<node [^>]*>', xml):
    n = m.group(0)
    vals = [html.unescape(v) for v in re.findall(r' (?:text|content-desc)="([^"]*)"', n)]
    if any((want in v) if part else (v == want) for v in vals):
        x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
        print((x1 + x2) // 2, (y1 + y2) // 2); break
PY
)
  if [ -n "$b" ]; then adb shell input tap $b; echo "tap '$1' at $b"; return 0; else echo "no '$1' on screen"; return 1; fi
}

adb logcat -c
adb shell screenrecord --time-limit 179 /sdcard/redesign.mp4 &
REC=$!
sleep 1
adb shell am start -W -n "$PKG/.ui.MainActivity"
shot 01-chat 7
tap_text "New chat"
shot 02-home 4
tap_text "Menu"
shot 03-drawer 2
tap_text "Tasks"
shot 04-tasks 3
tap_text "[Report] as a PDF"
shot 05-task 3
# Back out of the task and the Tasks page, one step at a time, without leaving Nebula.
for n in 1 2 3; do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  grep -q 'Ask Nebula' /tmp/ui.xml && ! grep -q 'Assign a task' /tmp/ui.xml && break
  adb shell input keyevent 4; sleep 1.5
done
tap_text "N"
shot 06-settings 3
for n in 1 2 3 4 5 6 7 8 9 10 11 12; do
  tap_text "Dusk" >/dev/null 2>&1 && break
  adb shell input swipe $((W/2)) $((H*80/100)) $((W/2)) $((H*35/100)) 400; sleep 1
done
shot 07-theme-dusk 2
adb shell input keyevent 4
shot 08-home-dusk 3
adb shell cmd uimode night yes
shot 09-home-dusk-dark 5
adb shell cmd uimode night no
sleep 2
# The call-up pill (debug preview): opening, listening, thinking, speaking.
adb shell am start -S -n "$PKG/com.nebula.assistant.voice.CloudPreviewActivity" --es theme electric
shot 11-callup-open 1.4
shot 12-callup-listening 2.5
shot 13-callup-listening-2 2
shot 14-callup-thinking 3.2
shot 15-callup-speaking 3.5
adb shell am start -S -n "$PKG/com.nebula.assistant.voice.CloudPreviewActivity" --es theme dusk --ez dark true
shot 16-callup-dusk-dark 4
adb shell am start -S -n "$PKG/com.nebula.assistant.voice.CloudPreviewActivity" --es theme aurora
shot 17-callup-aurora 4
sleep 1
kill -INT $REC 2>/dev/null || true
sleep 3
adb pull /sdcard/redesign.mp4 "$OUT/redesign.mp4" >/dev/null 2>&1 || true
adb logcat -d -v brief '*:W' > "$OUT/logcat.txt" 2>/dev/null || true
adb logcat -d -s NebulaCloud:I > "$OUT/cloud.txt" 2>/dev/null || true
grep -E "FATAL|AndroidRuntime" "$OUT/logcat.txt" | head -20 || true
ls -la "$OUT"
exit 0
