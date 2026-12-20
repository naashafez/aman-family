#!/usr/bin/env bash
# End-to-end check on an emulator: install the debug APK, pair as a child device using a code
# created through the real API, enable protection, lock the phone from the "parent" side and
# verify that opening another app shows AMAN's block screen.
# Needs: adb with one emulator, the API on host port 8765 (10.0.2.2 from the emulator).
set -euo pipefail
OUT=emulator-out
mkdir -p "$OUT"
API=http://127.0.0.1:8765
PKG=com.amanfamily.app.dev
APK=android/app/build/outputs/apk/debug/app-debug.apk

shot() { adb exec-out screencap -p > "$OUT/$1.png" || true; }
fail() {
  echo "FAIL: $*"; shot failure; adb logcat -d > "$OUT/logcat.txt" || true
  echo "--- focused window"; adb shell dumpsys window | grep -E "mCurrentFocus|mFocusedApp" || true
  echo "--- texts on screen"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1 || true
  python3 - "$OUT/ui.xml" <<'PY' || true
import sys, xml.etree.ElementTree as ET
try:
    for n in ET.parse(sys.argv[1]).getroot().iter("node"):
        t = n.get("text") or n.get("content-desc")
        if t:
            print(" ", repr(t), n.get("bounds"), "enabled=" + n.get("enabled", "?"))
except Exception as e:
    print("no ui dump:", e)
PY
  echo "--- app and activity log"
  grep -E "AmanGuard|AmanSync|AmanPush|FATAL|Background activity|BAL_|Abort background|START u0|amanfamily" "$OUT/logcat.txt" \
    | grep -v "uiautomator" | tail -50 || true
  exit 1
}

hide_keyboard() { # BACK closes the keyboard; only send it when one is showing, or it would leave the screen
  if adb shell dumpsys input_method | grep -qE "mInputShown=true|isInputViewShown=true"; then
    adb shell input keyevent 4; sleep 1
  fi
}

scroll_down() {
  local wh w h
  wh=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
  w=${wh%x*}; h=${wh#*x}
  # stay above the area a keyboard may cover so the gesture reaches the app
  adb shell input swipe $((w / 2)) $((h * 11 / 20)) $((w / 2)) $((h / 5)) 300
  sleep 1
}

scroll_up() {
  local wh w h
  wh=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
  w=${wh%x*}; h=${wh#*x}
  adb shell input swipe $((w / 2)) $((h * 2 / 5)) $((w / 2)) $((h * 4 / 5)) 300
  sleep 1
}

# True when an element with this exact text or description is on screen now.
on_screen() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb pull /sdcard/ui.xml "$OUT/ui-check.xml" >/dev/null 2>&1 || return 1
  python3 - "$OUT/ui-check.xml" "$1" <<'PY'
import sys, xml.etree.ElementTree as ET
try:
    nodes = list(ET.parse(sys.argv[1]).getroot().iter("node"))
except Exception:
    sys.exit(1)
sys.exit(0 if any(sys.argv[2] in (n.get("text"), n.get("content-desc")) for n in nodes) else 1)
PY
}

# Tap $1 until $2 shows (a tap can miss while a screen is still settling, as a person's can).
tap_until() { # label next
  for _ in 1 2 3; do
    tap_text "$1"; sleep 2
    on_screen "$2" && return 0
  done
  return 0  # the caller's own check reports what is missing
}

# Tap the centre of the first on-screen element whose text or description equals $1.
tap_text() { # label [exact]  - "exact" never falls back to a substring match
  local label="$1" mode="${2:-}" tries=0
  while [ $tries -lt 20 ]; do
    adb shell uiautomator dump /sdcard/ui.xml > "$OUT/dump.log" 2>&1 || true
    adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1 || true
    local xy
    xy=$(python3 - "$OUT/ui.xml" "$label" "$mode" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
label = sys.argv[2]
nodes = list(root.iter("node"))
def texts(n):
    return [t for t in (n.get("text"), n.get("content-desc")) if t]
# exact match first, then a merged node (Compose cards merge their children's text)
hit = next((n for n in nodes if label in texts(n)), None)
if hit is None and sys.argv[3] != "exact":
    hit = next((n for n in nodes if any(label in t for t in texts(n))), None)
if hit is not None:
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", hit.get("bounds")))
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY
)
    if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1.5; return 0; fi
    tries=$((tries + 1))
    # the target may be below the fold of a scrolling screen: scroll down after a few misses
    if [ $tries -ge 3 ] && [ $((tries % 2)) -eq 1 ]; then scroll_down; else sleep 1; fi
  done
  fail "could not find '$label' on screen"
}

api() { # method path [json] [token]
  python3 - "$@" <<'PY'
import json, sys, urllib.request
m, p = sys.argv[1], sys.argv[2]
body = sys.argv[3].encode() if len(sys.argv) > 3 and sys.argv[3] else None
req = urllib.request.Request("http://127.0.0.1:8765" + p, data=body, method=m,
                             headers={"Content-Type": "application/json"})
if len(sys.argv) > 4:
    req.add_header("Authorization", "Bearer " + sys.argv[4])
with urllib.request.urlopen(req) as r:
    print(r.read().decode())
PY
}
jq_() { python3 -c "import json,sys; d=json.load(sys.stdin); print(eval(sys.argv[1]))" "$1"; }

echo "== install & launch"
adb install -r "$APK" >/dev/null
adb logcat -c
adb shell am start -W -n $PKG/com.amanfamily.app.MainActivity >/dev/null
sleep 3
shot 01-welcome

echo "== parent account and child through the API"
TOKEN=$(api POST /v1/auth/register '{"email":"emu@example.com","password":"emulator-pass","name":"Parent"}' | jq_ "d['token']")
CHILD=$(api POST /v1/children '{"name":"Sara"}' "$TOKEN" | jq_ "d['id']")
# turn the default schedules (bedtime 21:30-07:00) off so the result does not depend on the time of day
POLICY=$(api GET /v1/children/$CHILD/policy '' "$TOKEN" | python3 -c "
import json,sys
p=json.load(sys.stdin)['policy']
for s in p['schedules']: s['enabled']=False
print(json.dumps(p))")
api PUT /v1/children/$CHILD/policy "$POLICY" "$TOKEN" >/dev/null
api PUT /v1/family/pin '{"pin":"2468"}' "$TOKEN" >/dev/null || true
CODE=$(api POST /v1/children/$CHILD/pairing-code '' "$TOKEN" | jq_ "d['code']")
echo "pairing code issued"

echo "== pair from the child UI"
tap_text "Child's phone"
shot 02-pair
tap_text "Code"
adb shell input text "$CODE"
hide_keyboard
tap_text "Link" exact
for i in $(seq 1 15); do
  N=$(api GET /v1/children/$CHILD '' "$TOKEN" | jq_ "len(d['devices'])")
  [ "$N" != "0" ] && break
  sleep 2
done
[ "$N" != "0" ] || fail "pairing did not reach the server"
echo "device paired"
sleep 2
shot 03-setup

echo "== grant permissions (what the parent does in Settings during setup)"
adb shell appops set $PKG GET_USAGE_STATS allow
adb shell settings put secure enabled_accessibility_services $PKG/com.amanfamily.app.guard.GuardAccessibilityService
adb shell settings put secure accessibility_enabled 1
sleep 4
tap_text "Finish setup"
sleep 3
shot 04-child-home

echo "== wait for the phone to report to the server"
for i in $(seq 1 45); do
  N=$(api GET /v1/children/$CHILD '' "$TOKEN" | jq_ "d['devices'][0]['health']['accessibility'] if d['devices'] and d['devices'][0].get('health') else False")
  [ "$N" = "True" ] && break
  sleep 2
done
[ "$N" = "True" ] || fail "device never reported accessibility=on"
APPS=$(api GET /v1/children/$CHILD '' "$TOKEN" | jq_ "len(d['apps'])")
echo "inventory: $APPS apps"
[ "$APPS" -gt 0 ] || fail "no app inventory uploaded"

echo "== parent locks the phone"
api POST /v1/children/$CHILD/lock '{"minutes":30}' "$TOKEN" >/dev/null
# bring the child app to the front so it syncs immediately, then wait until the phone holds the lock
adb shell am start -n $PKG/com.amanfamily.app.MainActivity >/dev/null
LOCKED=no
for i in $(seq 1 45); do
  if adb shell run-as $PKG cat shared_prefs/aman.xml 2>/dev/null | grep -qE 'lock_until&quot;:[0-9]'; then LOCKED=yes; break; fi
  sleep 2
done
echo "lock reached the phone: $LOCKED"
[ "$LOCKED" = yes ] || fail "the lock never reached the phone"
adb shell input keyevent 3
sleep 2

echo "== open another app and expect the block screen"
TARGET=$(api GET /v1/children/$CHILD '' "$TOKEN" | python3 -c "
import json,sys
apps=[a['package'] for a in json.load(sys.stdin)['apps']]
pref=['com.android.chrome','com.google.android.youtube','com.google.android.apps.maps','com.android.settings']
skip=('dialer','messaging','mms','contacts','launcher','settings','phone','inputmethod')
ok=[a for a in apps if not any(k in a for k in skip)]
print(next((p for p in pref if p in ok), ok[0] if ok else apps[0]))")
echo "launching $TARGET"
adb shell monkey -p "$TARGET" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 5
shot 05-blocked
TOP=$(adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2)
echo "$TOP"
echo "$TOP" | grep -q "BlockActivity" || fail "block screen not shown for $TARGET"

echo "== unlock, app opens normally"
api POST /v1/children/$CHILD/lock '{"minutes":0}' "$TOKEN" >/dev/null
adb shell am start -n $PKG/com.amanfamily.app.MainActivity >/dev/null
sleep 6
adb shell monkey -p "$TARGET" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 5
shot 06-unlocked
adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q "BlockActivity" \
  && fail "still blocked after unlock"

echo "== full lock covers the home screen; the child opens it with a code the parent creates on request"
api POST /v1/children/$CHILD/lock '{"minutes":30,"full":true}' "$TOKEN" >/dev/null
adb shell am start -n $PKG/com.amanfamily.app.MainActivity >/dev/null
FULL=no
for i in $(seq 1 45); do
  if adb shell run-as $PKG cat shared_prefs/aman.xml 2>/dev/null | grep -q 'lock_full&quot;:true'; then FULL=yes; break; fi
  sleep 2
done
[ "$FULL" = yes ] || fail "the full lock never reached the phone"
adb shell input keyevent 3
sleep 4
shot 07-full-lock
TOP=$(adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2)
echo "$TOP"
echo "$TOP" | grep -q "BlockActivity" || fail "full lock did not cover the home screen"
tap_text "Ask my parent for an unlock code" exact
RID=""
for i in $(seq 1 15); do
  RID=$(api GET /v1/requests '' "$TOKEN" | jq_ "next((r['id'] for r in d['requests'] if r['kind']=='unlock_code'), '')")
  [ -n "$RID" ] && break
  sleep 2
done
[ -n "$RID" ] || fail "unlock-code request never reached the parent"
UCODE=$(api POST /v1/requests/$RID/decide '{"approve":true}' "$TOKEN" | jq_ "d['unlock_code']")
echo "parent created unlock code"
sleep 2
tap_text "Unlock code" exact
adb shell input text "$UCODE"
hide_keyboard
sleep 1
tap_text "Unlock" exact
UNLOCKED=no
for i in $(seq 1 20); do
  if [ "$(api GET /v1/children/$CHILD '' "$TOKEN" | jq_ "d['locked']")" = "False" ]; then UNLOCKED=yes; break; fi
  sleep 2
done
shot 08-unlocked-by-code
[ "$UNLOCKED" = yes ] || fail "entering the code did not unlock the phone"
sleep 4
adb shell input keyevent 3
sleep 3
adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q "BlockActivity" \
  && fail "home screen still covered after unlocking with the code"

echo "== phones that refuse the block screen get the cover window instead (Xiaomi and similar)"
adb shell run-as $PKG touch files/force-overlay
api POST /v1/children/$CHILD/lock '{"minutes":30,"full":true}' "$TOKEN" >/dev/null
COVER=no
for i in $(seq 1 30); do
  adb shell input keyevent 3
  sleep 2
  if adb shell dumpsys window windows | grep -q "AmanLockOverlay"; then COVER=yes; break; fi
done
shot 08b-cover
[ "$COVER" = yes ] || fail "the lock cover never appeared over the home screen"
adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q "BlockActivity" \
  && fail "the block screen opened although the cover was forced"
api POST /v1/children/$CHILD/lock '{"minutes":0}' "$TOKEN" >/dev/null
GONE=no
for i in $(seq 1 45); do
  if ! adb shell dumpsys window windows | grep -q "AmanLockOverlay"; then GONE=yes; break; fi
  sleep 2
done
adb shell run-as $PKG rm -f files/force-overlay
[ "$GONE" = yes ] || fail "the lock cover stayed after the parent unlocked"

echo "== calls: the parent rings the phone, the child answers on the call screen"
for perm in RECORD_AUDIO CAMERA POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$perm 2>/dev/null || true; done
WS=${API/http/ws}/v1/calls/ws
# With Playwright available (CI) the parent calls from a real browser, so audio really connects.
if [ -n "${AMAN_PW_NODE_PATH:-}" ]; then
  NODE_PATH="$AMAN_PW_NODE_PATH" node "$(dirname "$0")/web_caller.js" "$API" "$TOKEN" "$CHILD" > "$OUT/call1.log" 2>&1 &
else
  python3 "$(dirname "$0")/call_peer.py" "$WS" "$TOKEN" call "$CHILD" > "$OUT/call1.log" 2>&1 &
fi
PEER=$!
RANG=no
for i in $(seq 1 45); do
  if adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q "CallActivity"; then RANG=yes; break; fi
  sleep 2
done
shot 09-incoming-call
cat "$OUT/call1.log"
[ "$RANG" = yes ] || fail "the incoming call screen never opened"
tap_text "Answer" exact
for i in $(seq 1 60); do grep -qE "ACTIVE|DONE|FAIL" "$OUT/call1.log" && break; sleep 1; done
if [ -n "${AMAN_PW_NODE_PATH:-}" ]; then
  grep -q ACTIVE "$OUT/call1.log" || { cat "$OUT/call1.log"; adb logcat -d | grep -E "AmanCall|org.webrtc" | tail -40; fail "the call never connected (WebRTC)"; }
  SHOWN=no
  for i in $(seq 1 10); do  # the screen catches up with the connection a moment later
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/call-ui.xml" >/dev/null 2>&1
    if grep -q "call-status-active" "$OUT/call-ui.xml"; then SHOWN=yes; break; fi
    sleep 1
  done
  shot 09b-call-active
  [ "$SHOWN" = yes ] || fail "the phone does not show the call as connected"
  echo "audio call connected between the browser and the phone"
fi
for i in $(seq 1 30); do grep -qE "DONE|FAIL" "$OUT/call1.log" && break; sleep 1; done
cat "$OUT/call1.log"
grep -q ACCEPTED "$OUT/call1.log" || fail "answering on the phone did not reach the caller"
wait $PEER || true
sleep 4
adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q "CallActivity" \
  && fail "call screen still open after the parent hung up"

echo "== calls: the child calls the parents from the home screen, the parent declines"
python3 "$(dirname "$0")/call_peer.py" "$WS" "$TOKEN" decline > "$OUT/call2.log" 2>&1 &
PEER=$!
sleep 2
adb shell am start -n $PKG/com.amanfamily.app.MainActivity >/dev/null
sleep 3
tap_text "Call" exact
cp "$OUT/ui.xml" "$OUT/call-tap-ui.xml" 2>/dev/null || true
for i in $(seq 1 30); do
  grep -q DONE "$OUT/call2.log" && break
  # no call screen after a few seconds: the tap landed while the home screen was still moving, tap again
  if [ $i = 8 ] && ! adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q CallActivity; then
    echo "(tap again) - the screen when the first tap was made:"
    python3 - "$OUT/call-tap-ui.xml" <<'PY' || true
import sys, xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).getroot().iter("node"):
    t = n.get("text") or n.get("content-desc")
    if t: print("  ", repr(t), n.get("bounds"), "clickable=" + n.get("clickable", "?"))
PY
    adb logcat -d -t 400 | grep -E "START u0|AmanCall|amanfamily.*Call|ActivityTaskManager" | tail -15 || true
    tap_text "Call" exact
  fi
  sleep 1
done
shot 10-outgoing-call
cat "$OUT/call2.log"
grep -q "RING child" "$OUT/call2.log" || fail "the child's call never rang the parent"
wait $PEER || true
EVENTS=$(api GET "/v1/notifications?limit=50" '' "$TOKEN" | jq_ "[e['kind'] for e in d['events'] if e['kind'].startswith('call_')]")
echo "call events: $EVENTS"
echo "$EVENTS" | grep -q call_answered || fail "answered call not logged"
echo "$EVENTS" | grep -q call_declined || fail "declined call not logged"

echo "== hear around the child: the phone asks the child first and shows that it is shared"
python3 "$(dirname "$0")/call_peer.py" "$WS" "$TOKEN" listen "$CHILD" > "$OUT/listen.log" 2>&1 &
PEER=$!
ASKED=no
for i in $(seq 1 30); do
  if adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q "CallActivity"; then ASKED=yes; break; fi
  sleep 2
done
shot 10b-listen-consent
[ "$ASKED" = yes ] || fail "the listen request never reached the phone"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/listen-ui.xml" >/dev/null 2>&1
grep -q "share-notice" "$OUT/listen-ui.xml" || fail "the phone did not explain the request to the child"
tap_text "Allow" exact
for i in $(seq 1 30); do grep -qE "DONE|unexpected" "$OUT/listen.log" && break; sleep 1; done
cat "$OUT/listen.log"
grep -q ACCEPTED "$OUT/listen.log" || fail "allowing did not start the listening"
wait $PEER || true
sleep 3

echo "== encrypted chat: a parent and the phone exchange messages and a photo"
CHATPEER="$(dirname "$0")/../../server/tools/chat_peer.py"
PARENTKEY="$OUT/parent-chat.pem"
adb shell am start -n $PKG/com.amanfamily.app.MainActivity >/dev/null
sleep 3
tap_until "Messages" "My parents"
tap_text "My parents" exact
sleep 3
python3 - "$OUT/dot.png" <<'PY'
import struct, sys, zlib
w = h = 64
raw = b"".join(b"\0" + bytes([200, 60, 60]) * w for _ in range(h))
def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
open(sys.argv[1], "wb").write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                              + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))
PY
SENT=$(python3 "$CHATPEER" "$API" "$TOKEN" "$PARENTKEY" send "child:$CHILD" "Hello from Mom" "$OUT/dot.png") || fail "parent could not send"
echo "$SENT"
echo "$SENT" | grep -q '"recipients": 2' || fail "the phone did not publish its chat key"
SEEN=no
for i in $(seq 1 30); do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/chat-ui.xml" >/dev/null 2>&1
  if grep -q "Hello from Mom" "$OUT/chat-ui.xml" && grep -q "chat-image" "$OUT/chat-ui.xml"; then SEEN=yes; break; fi
  sleep 1
done
shot 11-chat
[ "$SEEN" = yes ] || fail "the phone did not show the decrypted message and photo"
grep -q "chat-msg-broken\|chat-msg-unreadable" "$OUT/chat-ui.xml" && fail "a message could not be decrypted on the phone"
tap_text "chat-input" exact
adb shell input text "Hi%sMom%sfrom%sphone"
sleep 1
tap_text "chat-send" exact
python3 "$CHATPEER" "$API" "$TOKEN" "$PARENTKEY" wait "child:$CHILD" "Hi Mom from phone" 30 > "$OUT/chat-reply.json" || fail "the parent could not read the phone's reply"
cat "$OUT/chat-reply.json"
echo "encrypted chat works both ways"

echo "== live location: the parent asks where the phone is; it answers with an encrypted position"
for perm in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION; do adb shell pm grant $PKG android.permission.$perm 2>/dev/null || true; done
adb shell cmd location set-location-enabled true 2>/dev/null || adb shell settings put secure location_mode 3 || true
( for i in $(seq 1 60); do adb emu geo fix 28.9784 41.0082 >/dev/null 2>&1 || true; sleep 2; done ) &
GEO=$!
api POST /v1/location/locate "{\"child_id\": \"$CHILD\"}" "$TOKEN" > "$OUT/locate.json" || fail "locate request refused"
cat "$OUT/locate.json"; echo
FOUND=no
for i in $(seq 1 45); do
  python3 "$CHATPEER" "$API" "$TOKEN" "$PARENTKEY" where "$CHILD" - > "$OUT/where.json" 2>/dev/null || true
  if grep -q '"lat": 41.00' "$OUT/where.json"; then FOUND=yes; break; fi
  sleep 2
done
kill $GEO 2>/dev/null || true
cat "$OUT/where.json"; echo
[ "$FOUND" = yes ] || fail "the phone did not send a readable position"
# back from the chat to the child's home screen
for i in 1 2 3 4; do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/loc-ui.xml" >/dev/null 2>&1
  grep -q "chat-input\|chat-list\|chat-conv-" "$OUT/loc-ui.xml" || break
  adb shell input keyevent 4; sleep 2
done
# the home screen keeps its scroll position from earlier steps: go back to the top
for i in 1 2 3; do scroll_up; done
sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/loc-ui.xml" >/dev/null 2>&1
shot 12-location-indicator
grep -q "location-indicator" "$OUT/loc-ui.xml" || fail "the child's phone does not show that its location is shared"
grep -q "shared with your parents" "$OUT/loc-ui.xml" || fail "location indicator does not say it is shared"
echo "live location works, and the child can see it is shared"

echo "== rewards: the parent gives points, the child swaps them for 15 minutes"
api POST /v1/children/$CHILD/points '{"delta": 40, "reason": "helped at home"}' "$TOKEN" >/dev/null || fail "give points refused"
SWAPPED=no
for i in $(seq 1 12); do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/rw-ui.xml" >/dev/null 2>&1
  if grep -q 'redeem-15' "$OUT/rw-ui.xml" && grep -q 'My points: 40' "$OUT/rw-ui.xml"; then
    tap_text redeem-15 exact; sleep 4
    PTS=$(api GET /v1/children/$CHILD/tasks '' "$TOKEN" | jq_ "d['points']")
    if [ "$PTS" = "20" ]; then SWAPPED=yes; break; fi
  else
    # the card may be below the fold, or the phone has not synced the points yet
    if [ $((i % 4)) -eq 0 ]; then for j in 1 2 3; do scroll_up; done; else scroll_down; fi
    sleep 4
  fi
done
shot 12b-rewards
[ "$SWAPPED" = yes ] || fail "the child could not swap points for time"
for i in 1 2 3; do scroll_up; done
echo "points swapped for time"

echo "== find my phone: the parent rings it; a big stop button tells the parents it was found"
api POST /v1/children/$CHILD/find '{}' "$TOKEN" > "$OUT/find.json" || fail "find request refused"
cat "$OUT/find.json"; echo
RANG=no
for i in $(seq 1 15); do
  if adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q "FindActivity"; then RANG=yes; break; fi
  sleep 1
done
shot 12c-find
[ "$RANG" = yes ] || fail "the phone did not ring with its stop screen"
tap_text find-stop exact
sleep 3
api GET "/v1/notifications?limit=50" '' "$TOKEN" | jq_ "[e['kind'] for e in d['events']]" | grep -q phone_found \
  || fail "stopping the ring did not tell the parents"
echo "the phone rang and the parents learned it was found"

echo "== check-in: the child taps 'I'm OK' and the parents are told"
adb shell am start -n $PKG/com.amanfamily.app.MainActivity >/dev/null
sleep 3
for i in 1 2 3 4 5 6; do on_screen checkin_ok && break; scroll_down; done
tap_text checkin_ok exact
OK_SENT=no
for i in $(seq 1 10); do
  if api GET "/v1/notifications?limit=50" '' "$TOKEN" | jq_ "[e['kind'] for e in d['events']]" | grep -q checkin_ok; then OK_SENT=yes; break; fi
  sleep 1
done
shot 12d-checkin
[ "$OK_SENT" = yes ] || fail "the check-in did not reach the parents"
for i in 1 2 3; do scroll_up; done
echo "check-in reached the parents"

echo "== time left: a different limit for each day shows the child how much time is left"
set_day_limits() {
  P=$(api GET /v1/children/$CHILD/policy '' "$TOKEN" | python3 -c "
import json,sys
p=json.load(sys.stdin)['policy']
p['day_limits']=$1
print(json.dumps(p))")
  api PUT /v1/children/$CHILD/policy "$P" "$TOKEN" >/dev/null || fail "day limits refused"
}
set_day_limits "[600]*7"
LEFT=no
for i in $(seq 1 30); do
  if adb shell dumpsys notification --noredact 2>/dev/null | grep -q "left today"; then LEFT=yes; break; fi
  sleep 2
done
shot 12e-time-left
[ "$LEFT" = yes ] || { adb shell dumpsys notification --noredact | grep -i "android.title" | head -20; fail "the time-left notice did not appear"; }
set_day_limits "None"
GONE=no
for i in $(seq 1 30); do
  if ! adb shell dumpsys notification --noredact 2>/dev/null | grep -q "left today"; then GONE=yes; break; fi
  sleep 2
done
[ "$GONE" = yes ] || fail "the time-left notice stayed after the limit was removed"
echo "time-left notice shown and removed"

echo "== app update: the parent asks the phone to update; it downloads, checks the fingerprint and opens Android's installer"
[ -n "${AMAN_UPDATE_FEED:-}" ] || fail "AMAN_UPDATE_FEED is not set"
python3 - "$APK" "$AMAN_UPDATE_FEED" <<'PY'
import hashlib, json, os, sys
apk, feed = sys.argv[1], sys.argv[2]
json.dump({"version_code": 999999, "version_name": "9.9.9", "sha256": hashlib.sha256(open(apk, "rb").read()).hexdigest(),
           "size": os.path.getsize(apk), "asset": "http://10.0.2.2:8766/app-debug.apk"}, open(feed, "w"))
PY
BEFORE=$(adb shell dumpsys package $PKG | grep -m1 lastUpdateTime || true)
adb shell appops set $PKG REQUEST_INSTALL_PACKAGES allow
api POST "/v1/children/$CHILD/update-app" '' "$TOKEN" > "$OUT/update.json" || fail "update request refused"
adb shell am start -n $PKG/com.amanfamily.app.MainActivity >/dev/null 2>&1 || true
READY=no
for i in $(seq 1 60); do
  scroll_up
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/upd-ui.xml" >/dev/null 2>&1
  if grep -q "update-banner" "$OUT/upd-ui.xml" && grep -q "Update now" "$OUT/upd-ui.xml"; then READY=yes; break; fi
  sleep 2
done
shot 13-update-banner
[ "$READY" = yes ] || fail "the phone did not offer the downloaded update"
tap_text "Update now" exact
CONFIRM=no
for i in $(seq 1 20); do
  if adb shell dumpsys window | grep -E "mCurrentFocus" | grep -qi "packageinstaller"; then CONFIRM=yes; break; fi
  sleep 1
done
shot 14-update-confirm
[ "$CONFIRM" = yes ] || fail "Android's installer did not open"
tap_text "Update" exact
DONE=no
for i in $(seq 1 60); do
  AFTER=$(adb shell dumpsys package $PKG | grep -m1 lastUpdateTime || true)
  if [ -n "$AFTER" ] && [ "$AFTER" != "$BEFORE" ]; then DONE=yes; break; fi
  sleep 2
done
[ "$DONE" = yes ] || fail "the update was not installed"
echo "the app updated itself ($AFTER)"
adb shell am start -W -n $PKG/com.amanfamily.app.MainActivity >/dev/null 2>&1 || true
sleep 3

echo "== protection switched off: the phone is covered until it is switched back on"
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow || true
A11Y=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
adb shell input keyevent KEYCODE_HOME   # AMAN's own screens stay usable (a parent may be typing the PIN)
sleep 1
adb shell settings put secure enabled_accessibility_services com.example/.None
COVERED=no
for i in $(seq 1 30); do
  if adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q ProtectionOffActivity; then COVERED=yes; break; fi
  sleep 2
done
shot 15-protection-off
[ "$COVERED" = yes ] || adb logcat -d | grep -E "AmanWatch|BAL|background activity" | tail -15 || true
adb shell settings put secure enabled_accessibility_services "$A11Y"
[ "$COVERED" = yes ] || fail "switching protection off did not cover the phone"
GONE=no
for i in $(seq 1 30); do
  if ! adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q ProtectionOffActivity; then GONE=yes; break; fi
  sleep 1
done
[ "$GONE" = yes ] || fail "the cover stayed after protection came back"
echo "protection-off cover shown and lifted"

echo "== auto-repair: granted once from a computer, the phone switches its protection back on by itself"
adb shell pm grant $PKG android.permission.WRITE_SECURE_SETTINGS || fail "could not grant auto-repair"
sleep 5
adb shell input keyevent KEYCODE_HOME
sleep 1
adb shell settings put secure enabled_accessibility_services com.example/.None
BACK=no
for i in $(seq 1 30); do
  if adb shell settings get secure enabled_accessibility_services | grep -q GuardAccessibilityService; then BACK=yes; break; fi
  sleep 1
done
[ "$BACK" = yes ] || { adb logcat -d | grep -E "AmanWatch" | tail -15; adb shell settings put secure enabled_accessibility_services "$A11Y"; fail "auto-repair did not switch protection back on"; }
sleep 3
adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2 | grep -q ProtectionOffActivity \
  && fail "the phone was covered although auto-repair fixed it"
echo "protection switched itself back on ($(adb shell settings get secure enabled_accessibility_services | tr -d '\r'))"

echo "== maximum protection: as device owner the app cannot be uninstalled and the clock is locked"
adb shell dpm set-device-owner $PKG/com.amanfamily.app.guard.AdminReceiver || fail "could not make the app device owner"
set_day_limits "None"   # any rule change makes the phone sync and apply its safeguards
LOCKED=no
for i in $(seq 1 30); do
  if adb shell dumpsys device_policy | grep -q "no_config_date_time"; then LOCKED=yes; break; fi
  sleep 2
done
[ "$LOCKED" = yes ] || { adb shell dumpsys device_policy | head -60; fail "device-owner safeguards were not applied"; }
UN=$(adb shell pm uninstall $PKG 2>&1 || true)
echo "uninstall attempt: $UN"
echo "$UN" | grep -q "DELETE_FAILED" || fail "the app could be uninstalled under maximum protection"
adb shell pm list packages | grep -q "$PKG" || fail "the app is gone"
echo "maximum protection holds"

echo "== one-click setup kit: one run from a computer turns every permission on"
adb shell appops set $PKG GET_USAGE_STATS default
adb shell appops set $PKG SYSTEM_ALERT_WINDOW default
adb shell dumpsys deviceidle whitelist -$PKG >/dev/null 2>&1 || true
# run the kit's own commands, exactly as written in the Windows file
sed -n '/^REM steps-begin/,/^REM steps-end/p' "$(dirname "$0")/setup_kit/AMAN-Setup.bat" | tr -d '\r' \
  | grep '^"%ADB%" shell ' | sed -e 's/^"%ADB%" shell //' -e 's/ >nul 2>&1$//' -e "s/%PKG%/$PKG/g" -e 's/^"\(.*\)"$/\1/' \
  | while IFS= read -r cmd; do adb shell "$cmd" </dev/null >/dev/null 2>&1 || true; done
adb shell appops get $PKG GET_USAGE_STATS | grep -q allow || fail "setup kit: usage access not on"
adb shell appops get $PKG SYSTEM_ALERT_WINDOW | grep -q allow || fail "setup kit: overlay not on"
adb shell dumpsys deviceidle whitelist | grep -q "$PKG" || fail "setup kit: battery exemption not on"
adb shell settings get secure enabled_accessibility_services | grep -q GuardAccessibilityService || fail "setup kit: protection not on"
adb shell dumpsys package $PKG | grep -q "WRITE_SECURE_SETTINGS: granted=true" || fail "setup kit: auto-repair not granted"
echo "setup kit turned everything on"

echo "== no crashes"
# adb sometimes drops the emulator for a moment after the update installed: wait for it and read again
for i in 1 2 3; do adb logcat -d > "$OUT/logcat.txt" && break; sleep 3; adb wait-for-device || true; done
[ -s "$OUT/logcat.txt" ] || fail "could not read the phone's log"
if grep -E "FATAL EXCEPTION" -A3 "$OUT/logcat.txt" | grep -q "$PKG"; then
  grep -E "FATAL EXCEPTION" -A30 "$OUT/logcat.txt" | head -60
  fail "app crashed"
fi
EVENTS=$(api GET "/v1/notifications?limit=50" '' "$TOKEN" | jq_ "[e['kind'] for e in d['events']]")
echo "family events: $EVENTS"
echo "EMULATOR E2E PASSED"
