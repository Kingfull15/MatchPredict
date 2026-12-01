#!/usr/bin/env bash
# Server 2 (accounts, leagues, relay). It starts the league servers itself.
set -e
cd "$(dirname "$0")/.."
./gradlew -q :server2:installDist :league-server:installDist
exec server2/build/install/server2/bin/server2
