#!/usr/bin/env bash
# Runs the timing scenario on a virtual display and sums up its recording: qa/timing.sh <label> [run_client.py options]
# Results: qa/runs/<label>/timing.md, timing.json, profile.md and timing.jfr
set -euo pipefail
cd "$(dirname "$0")/.."
source qa/timing_options.sh
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/jdks/microsoft-25-amd64-linux.2}"
./gradlew --no-daemon -q build clientqaJar
label="$1"
shift
# worktrees are one folder further down
slot=../scripts/client_slot.sh
[ -x "$slot" ] || slot=../../scripts/client_slot.sh
"$slot" --exclusive -- python3 -I qa/run_client.py "$label" timing "${timing_options[@]}" "$@"
"$JAVA_HOME/bin/java" -Xmx1G qa/ProfileSummary.java "qa/runs/$label/timing.jfr" "qa/runs/$label/profile.md"
