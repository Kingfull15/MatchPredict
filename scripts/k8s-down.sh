#!/usr/bin/env bash
# Stops k3s and the registry, keeping all data. 'scripts/k8s-down.sh --delete' removes them.
if [[ ${1:-} == --delete ]]; then
    docker rm -f mpa-k3s mpa-registry >/dev/null 2>&1
    docker volume rm mpa-k3s-data mpa-registry-data >/dev/null 2>&1
    docker network rm mpa-net >/dev/null 2>&1
    rm -f data/k3s.yaml
else
    docker stop mpa-k3s mpa-registry
fi
