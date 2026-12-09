#!/usr/bin/env bash
# Checks that your football-data.org key can read the three competitions.
cd "$(dirname "$0")/.." && MATCH_SOURCE=football-data exec scripts/server1.sh check-api
