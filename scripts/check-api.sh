#!/usr/bin/env bash
# Checks that your football-data.org key can read each supported competition.
# On the free plan EL and UECL are expected to fail; Server 1 skips them.
cd "$(dirname "$0")/.." && MATCH_SOURCE=football-data exec scripts/server1.sh check-api
