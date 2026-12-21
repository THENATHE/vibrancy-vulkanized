#!/usr/bin/env bash
# Builds the mod and the test driver, then runs one client: qa/go.sh <label> <scenario> [run_client.py options]
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/jdks/microsoft-25-amd64-linux.2}"
./gradlew --no-daemon -q build clientqaJar
label="$1"
shift
../scripts/client_slot.sh --light -- python3 -I qa/run_client.py "$label" "$@"
