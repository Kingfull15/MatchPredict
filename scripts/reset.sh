#!/usr/bin/env bash
# Deletes ALL local data: both databases, every league's data and the k3s cluster.
# Stop the servers first.
set -e
cd "$(dirname "$0")/.."
read -r -p "Delete all MatchPredict databases and league data? [y/N] " answer
[[ $answer == [yY] ]] || exit 1
scripts/k8s-down.sh --delete || true
docker compose down --volumes
rm -rf data
