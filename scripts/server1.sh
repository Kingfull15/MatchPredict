#!/usr/bin/env bash
# Server 1 (matches and results). Type 'matches' and 'results' in its console.
set -e
cd "$(dirname "$0")/.."
./gradlew -q :server1:installDist
exec server1/build/install/server1/bin/server1
