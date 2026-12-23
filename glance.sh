#!/usr/bin/env bash
# Daily Glance helper. Run from the cleanyourtv folder with TV_HOST set, e.g.
#   export TV_HOST=192.168.1.50
#   daily-glance/glance.sh install
set -euo pipefail
HF="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HF/.." && pwd)"
PY="$ROOT/tools/venv/bin/python"
TV() { "$PY" -I "$ROOT/tools/tv.py" "$@"; }
PUSH() { "$PY" -I "$ROOT/tools/b64push.py" "$@" >/dev/null; }
PKG=app.dailyglance
OLD_PKG=com.homeframe.tv
REMOTE=/sdcard/Android/data/$PKG/files
CONFIG="$HF/config.json"
OLD_HF="$ROOT/homeframe"
if [ ! -f "$CONFIG" ] && [ -f "$OLD_HF/config.json" ]; then cp "$OLD_HF/config.json" "$CONFIG"; fi
if [ ! -f "$HF/screensaver-before.txt" ] && [ -f "$OLD_HF/screensaver-before.txt" ]; then cp "$OLD_HF/screensaver-before.txt" "$HF/"; fi
[ -f "$CONFIG" ] || cp "$HF/config.example.json" "$CONFIG" 2>/dev/null || true
: "${TV_HOST:?set TV_HOST first, e.g.  export TV_HOST=192.168.1.50}"
[ -x "$PY" ] || { echo "run this from the cleanyourtv folder (tools/venv is missing)" >&2; exit 1; }

usage() {
  cat <<'USAGE'
daily-glance/glance.sh install                      install or update the app and make it the screensaver
daily-glance/glance.sh icloud                       store your Apple ID and app-specific password (asks, hides typing)
daily-glance/glance.sh calendars work "Work"        which calendars each profile shows (comma separated)
daily-glance/glance.sh calendars home "Home,Family"
daily-glance/glance.sh calendars pto "Work"         which calendars are checked for PTO
daily-glance/glance.sh calendars busy "Family"      shown during work hours as "Personal", no details
daily-glance/glance.sh birthdays group "Family"     birthdays only from that Contacts group (on = everyone, off = none)
daily-glance/glance.sh photos work ~/Pictures/work  copy a folder of photos (add --replace to clear the old ones first)
daily-glance/glance.sh photos family ~/Pictures/family
daily-glance/glance.sh photos art ~/Pictures/art      your own art, mixed in with the museum's
daily-glance/glance.sh art off                      no museum art (photos only); "art on" brings it back to Work
daily-glance/glance.sh config                       send config.json to the TV again after editing it
daily-glance/glance.sh status                       what the frame is doing, and any problem it hit
daily-glance/glance.sh open                         show the frame on the TV now (Back leaves)
daily-glance/glance.sh uninstall                    put the old screensaver back and remove the app
USAGE
}

json_set() {  # json_set <python expression on c>   edits config.json in place
  "$PY" -I - "$CONFIG" "$@" <<'PYEOF'
import json, sys
path, expr = sys.argv[1], sys.argv[2]
args = sys.argv[3:]
with open(path) as f: c = json.load(f)
exec(expr, {"c": c, "args": args})
with open(path, "w") as f: json.dump(c, f, indent=2)
PYEOF
}

push_config() {
  TV "mkdir -p $REMOTE" >/dev/null
  PUSH "$CONFIG" "$REMOTE/config.json"
  echo "config sent to the TV; the frame picks it up within a minute"
}

cmd="${1:-}"; shift || true
case "$cmd" in
  install)
    APK="$HF/dailyglance.apk"
    [ -f "$APK" ] || { echo "missing $APK" >&2; exit 1; }
    echo "copying the app to the TV..."
    PUSH "$APK" /data/local/tmp/dailyglance.apk
    TV 'pm install -r /data/local/tmp/dailyglance.apk; rm -f /data/local/tmp/dailyglance.apk'
    if [ ! -f "$HF/screensaver-before.txt" ]; then
      TV 'settings get secure screensaver_components' > "$HF/screensaver-before.txt"
    fi
    TV "settings put secure screensaver_components $PKG/$PKG.FrameDream"
    TV 'settings put secure screensaver_enabled 1'
    TV "am start -n $PKG/.FrameActivity" >/dev/null
    sleep 3
    if TV "pm list packages $OLD_PKG" | grep -q "package:$OLD_PKG\$"; then
      OLD_REMOTE=/sdcard/Android/data/$OLD_PKG/files
      echo "moving photos and settings over from Home Frame..."
      TV "mkdir -p $REMOTE/photos && cp -r $OLD_REMOTE/photos/. $REMOTE/photos/ 2>/dev/null; for f in places.json art-skip.txt art-fav.txt reminders.json; do [ -f $OLD_REMOTE/\$f ] && cp $OLD_REMOTE/\$f $REMOTE/; done; true" >/dev/null
      TV "pm uninstall $OLD_PKG" >/dev/null && echo "removed the old Home Frame app"
    fi
    push_config
    echo "installed. Daily Glance is now the screensaver, and it is open on the TV (Back leaves)."
    ;;
  icloud)
    read -r -p "Apple ID email: " ID
    read -r -s -p "App-specific password (typing is hidden): " PW; echo
    json_set 'c["icloud"]={"apple_id":args[0].strip(),"app_password":args[1].strip()}' "$ID" "$PW"
    push_config
    ;;
  calendars)
    which="${1:?work, home, pto or busy}"; names="${2-}"
    case "$which" in
      work|home) json_set 'c["profiles"][args[0]]["calendars"]=[n.strip() for n in args[1].split(",") if n.strip()]' "$which" "$names" ;;
      pto) json_set 'c["rules"]["pto_calendars"]=[n.strip() for n in args[0].split(",") if n.strip()]' "$names" ;;
      busy) json_set 'c["profiles"]["work"]["busy_calendars"]=[n.strip() for n in args[0].split(",") if n.strip()]' "$names" ;;
      *) echo "use work, home, pto or busy" >&2; exit 2 ;;
    esac
    push_config
    ;;
  photos)
    which="${1:?work, family or art}"; dir="${2:?folder of photos}"; replace="${3-}"
    case "$which" in work|family|art) ;; *) echo "use work, family or art" >&2; exit 2 ;; esac
    [ -d "$dir" ] || { echo "no such folder: $dir" >&2; exit 1; }
    TV "mkdir -p $REMOTE/photos/$which" >/dev/null
    [ "$replace" = "--replace" ] && TV "rm -f $REMOTE/photos/$which/*" >/dev/null && echo "cleared the old $which photos"
    TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
    n=0
    while IFS= read -r -d '' f; do
      base="$(basename "$f")"; base="${base%.*}"
      safe="$(printf '%s' "$base" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9._-' '_' | cut -c1-60)"
      out="$TMP/$safe.jpg"
      if ! sips -s format jpeg -s formatOptions 85 -Z 1920 "$f" --out "$out" >/dev/null 2>&1; then
        echo "  skipped (could not convert): $base"; continue
      fi
      PUSH "$out" "$REMOTE/photos/$which/$safe.jpg" && n=$((n+1)) && echo "  sent $safe.jpg"
    done < <(find "$dir" -maxdepth 1 -type f \( -iname '*.jpg' -o -iname '*.jpeg' -o -iname '*.png' -o -iname '*.heic' -o -iname '*.webp' \) -print0)
    echo "$n photos sent to $which"
    ;;
  art)
    onoff="${1:?on or off}"
    case "$onoff" in on) v=True ;; off) v=False ;; *) echo "use on or off" >&2; exit 2 ;; esac
    json_set "for k in ('work','home'): c['profiles'][k]['art']=args[0]=='True'" "$v"
    push_config
    ;;
  birthdays)
    what="${1:?on, off, or group \"Group name\"}"
    case "$what" in
      on) json_set 'c.setdefault("countdowns",{})["birthdays"]=True; c["countdowns"]["birthday_group"]=""' ;;
      off) json_set 'c.setdefault("countdowns",{})["birthdays"]=False' ;;
      group) json_set 'c.setdefault("countdowns",{})["birthdays"]=True; c["countdowns"]["birthday_group"]=args[0]' "${2:?group name, as in Contacts}" ;;
      *) echo "use on, off, or group \"Group name\"" >&2; exit 2 ;;
    esac
    push_config
    ;;
  config) push_config ;;
  status) TV "cat $REMOTE/status.txt 2>/dev/null || echo 'no status yet: open it once (glance.sh open)'" ;;
  open) TV "am start -n $PKG/.FrameActivity" >/dev/null; echo "opened on the TV" ;;
  uninstall)
    prev="$(cat "$HF/screensaver-before.txt" 2>/dev/null | tr -d '\r' || true)"
    if [ -n "$prev" ] && [ "$prev" != "null" ]; then TV "settings put secure screensaver_components $prev"; fi
    TV "pm uninstall $PKG"
    ;;
  *) usage ;;
esac
