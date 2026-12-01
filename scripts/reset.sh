#!/usr/bin/env bash
# Deletes ALL local data: both databases and every league's data. Stop the servers first.
set -e
cd "$(dirname "$0")/.."
read -r -p "Delete all MatchPredict databases and league data? [y/N] " answer
[[ $answer == [yY] ]] || exit 1
docker compose down --volumes
rm -rf data
