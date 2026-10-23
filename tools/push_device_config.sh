#!/usr/bin/env bash
# Push this TV's own launcher settings as device.json and restart Home so it reads them. The launcher
# reads device.json over its built-in defaults and under a theme's config.json, so a theme push does not
# wipe the TV's values; see README_DEVICE.md and themes/README.md for the keys.
#
# Usage: TV_HOST=192.168.1.40 tools/push_device_config.sh
#        TV_HOST=192.168.1.40 tools/push_device_config.sh device/sony-kd49x8000d/config.json
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONFIG="${1:-$SCRIPT_DIR/../device/sony-kd49x8000d/config.json}"
# Relative paths are resolved against the caller's directory, as theme.sh does; Git Bash needs pwd -W
# for the Windows Python to open them.
case "$CONFIG" in
  /*) CONFIG="$(cd "$(dirname "$CONFIG")" 2>/dev/null && { pwd -W 2>/dev/null || pwd; } || printf '%s' "$(dirname "$CONFIG")")/$(basename "$CONFIG")" ;;
  *) CONFIG="$(pwd -W 2>/dev/null || pwd)/$CONFIG" ;;
esac
cd "$SCRIPT_DIR"
: "${TV_HOST:?set TV_HOST to the TV IP address, e.g. TV_HOST=192.168.1.40 $0}"
PY=venv/bin/python
[ -x "$PY" ] || PY=venv/Scripts/python.exe
[ -x "$PY" ] || { echo "run: python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt" >&2; exit 1; }
[ -f "$CONFIG" ] || { echo "no such file: $CONFIG" >&2; exit 1; }
"$PY" -I -c 'import json,sys; json.load(open(sys.argv[1], encoding="utf-8-sig"))' "$CONFIG" 2>/dev/null \
  || { echo "$CONFIG is not valid JSON" >&2; exit 1; }

export MSYS_NO_PATHCONV=1
PKG=com.gathin.tvhome
DIR=/sdcard/Android/data/$PKG/files
URI=content://$PKG.theme
TMP=/data/local/tmp/cyt-device
tv() { "$PY" -I tv.py "$@"; }

# Restart Home so it rereads device.json. Android drops a force-stopped app's accessibility services, so
# put the list back afterwards (the same reason theme.sh does); the fork's InputKeyService is opt-in and
# most TVs have nothing to restore.
RESTART="a=\$(settings get secure enabled_accessibility_services); am force-stop $PKG; case \"\$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -n 1)\" in $PKG/*) am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null ;; *) am start -n $PKG/.MainActivity >/dev/null ;; esac; case \"\$a\" in *$PKG*) sleep 1; settings put secure enabled_accessibility_services \"\$a\"; settings put secure accessibility_enabled 1 ;; esac"

tv "mkdir -p $DIR" >/dev/null 2>&1 || true
tv --push "$CONFIG" "$TMP-device.json" >/dev/null
# ThemeProvider writes the file as the launcher; cp is the fallback for firmware without it. Remove our
# copy first, or the provider cannot truncate a shell-owned file (see theme.sh).
tv "rm -f $DIR/device.json 2>/dev/null; { o=\$(content write --uri $URI/device.json < $TMP-device.json 2>&1) && case \"\$o\" in *'Unsupported operation'*) false ;; esac; } || cp $TMP-device.json $DIR/device.json 2>/dev/null; rm -f $TMP-device.json"
tv "$RESTART; echo applied" | tail -n 1
echo "Device settings from $(basename "$CONFIG") are on the TV."
