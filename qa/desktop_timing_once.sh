#!/usr/bin/env bash
# Runs the timing scenario ONCE in a window on the user's own desktop.
#
# The user allowed exactly one run on their monitor, on 2026-12-21. Every other client, this scenario included, belongs on
# the virtual display: qa/run_client.py, qa/go.sh and qa/timing.sh. qa/runs/.desktop-timing-done is written right before
# the window opens, and nothing starts while it exists. Don't delete it to run this again without asking the user.
#
# Usage: qa/desktop_timing_once.sh
# Results: qa/runs/desktop-timing/timing.md, timing.json, profile.md, timing.jfr and console.log
set -euo pipefail
cd "$(dirname "$0")/.."
label=desktop-timing
marker=qa/runs/.desktop-timing-done
folder="qa/runs/$label"

if [ -e "$marker" ]; then
    echo "The one run on the desktop was already made ($(cat "$marker")). Use qa/timing.sh, which has a virtual display." >&2
    exit 1
fi

if [ -z "${WAYLAND_DISPLAY:-}${DISPLAY:-}" ]; then
    echo "There is no desktop session in this environment." >&2
    exit 1
fi

export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/jdks/microsoft-25-amd64-linux.2}"
./gradlew --no-daemon -q build clientqaJar
source qa/timing_options.sh
python3 -I qa/run_client.py "$label" timing "${timing_options[@]}" --heap 4G --processors 0 --prepare-only
mapfile -d '' -t command < <(python3 -I -c 'import json, sys; sys.stdout.write("".join(part + "\0" for part in json.load(open(sys.argv[1]))["command"]))' "$folder/launch.json")

# client_slot.sh runs what it is given at the lowest priority on half of the processor. So it only holds the slots here,
# and the client is started beside it.
slots="$(mktemp -d)"
mkfifo "$slots/held" "$slots/done"
client=""
clean_up() {
    [ -z "$client" ] || kill "$client" 2>/dev/null || true
    exec 3>&- || true
    rm -rf "$slots"
}
trap clean_up EXIT
trap 'exit 143' INT TERM
../scripts/client_slot.sh --exclusive -- bash -c 'echo held > "$1"; read -r _ < "$2" || true' hold "$slots/held" "$slots/done" &
holder=$!
# opened for reading as well, so that this doesn't wait if the slots are never given
exec 4<>"$slots/held" 3<>"$slots/done"
until read -r -t 5 _ <&4; do
    kill -0 "$holder" 2>/dev/null || { echo "client_slot.sh ended without giving the slots." >&2; exit 75; }
done

# The light lane has slots of its own.
while [ "$(find /tmp/minecraft-client-slots -name 'running-*' | wc -l)" -gt 1 ]; do
    echo "Waiting for another client to end."
    sleep 5
done

if ! (set -o noclobber; date -Is > "$marker") 2>/dev/null; then
    echo "Another run on the desktop was started meanwhile." >&2
    exit 1
fi

root="$PWD"
cd "$folder"
"${command[@]}" > console.log 2>&1 3>&- 4>&- &
client=$!
cd "$root"
echo "The window opens now. The run takes about 7 and a half minutes and closes by itself."
status=0
# the slots are lost if memory runs out, and then the client has to go as well
wait -n "$client" "$holder" || status=$?

if kill -0 "$client" 2>/dev/null; then
    echo "client_slot.sh gave up the slots, probably because memory ran out. Stopping the client." >&2
    exit 75
fi

client=""
echo "The client ended with status $status."
"$JAVA_HOME/bin/java" -Xmx1G qa/ProfileSummary.java "$folder/timing.jfr" "$folder/profile.md"
cat "$folder/timing.md"
