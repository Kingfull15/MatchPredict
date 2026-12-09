#!/usr/bin/env bash
# Server 1 (matches and results). With mock data, type 'matches' and 'results' in its console.
# With FOOTBALL_API_KEY set it uses real data on the daily schedule; MATCH_SOURCE=mock overrides.
set -e
cd "$(dirname "$0")/.."
source scripts/env.sh
./gradlew -q :server1:installDist
exec server1/build/install/server1/bin/server1 "$@"
