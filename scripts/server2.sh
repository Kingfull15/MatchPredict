#!/usr/bin/env bash
# Server 2 (accounts, leagues, relay).
#   scripts/server2.sh        league servers run as local processes
#   scripts/server2.sh k8s    league servers run in k3s (run scripts/k8s-up.sh first)
set -e
cd "$(dirname "$0")/.."
source scripts/env.sh
./gradlew -q :server2:installDist :league-server:installDist
if [[ ${1:-} == k8s ]]; then
    source scripts/k8s-env.sh
fi
exec server2/build/install/server2/bin/server2
