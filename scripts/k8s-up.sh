#!/usr/bin/env bash
# A single-node k3s and a local registry, both as Docker containers, plus the league base image.
# Safe to run again; run it again after changing the league server.
set -e
cd "$(dirname "$0")/.."
K3S_IMAGE=rancher/k3s:v1.31.5-k3s1
# Set to 0.0.0.0 to let a real phone reach the league servers.
NODE_BIND=${NODE_BIND:-127.0.0.1}
mkdir -p data

docker network inspect mpa-net >/dev/null 2>&1 || docker network create mpa-net >/dev/null

start() { # name, then the docker run arguments
    if docker container inspect "$1" >/dev/null 2>&1; then
        docker start "$1" >/dev/null
    else
        docker run -d --name "$1" --network mpa-net --restart unless-stopped "${@:2}" >/dev/null
    fi
}
start mpa-registry -p 127.0.0.1:5065:5000 -v mpa-registry-data:/var/lib/registry registry:2
start mpa-k3s --privileged --hostname mpa-node \
    -p 127.0.0.1:6445:6443 -p "$NODE_BIND:30100-30119:30100-30119" \
    -v mpa-k3s-data:/var/lib/rancher/k3s \
    -v "$PWD/deploy/k3s/registries.yaml:/etc/rancher/k3s/registries.yaml:ro" \
    "$K3S_IMAGE" server --node-name mpa-node --disable traefik --disable metrics-server --tls-san 127.0.0.1

echo "Waiting for k3s..."
for _ in $(seq 90); do
    docker exec mpa-k3s kubectl get node mpa-node 2>/dev/null | grep -q ' Ready' && break
    sleep 2
done
docker exec mpa-k3s kubectl get node mpa-node
(umask 077; docker exec mpa-k3s cat /etc/rancher/k3s/k3s.yaml | sed 's/:6443/:6445/' > data/k3s.yaml)

echo "Building the league base image..."
./gradlew -q :league-server:installDist
docker build -q -t localhost:5065/league-server-base:1.0 \
    -f deploy/league-base/Dockerfile league-server/build/install/league-server
docker push -q localhost:5065/league-server-base:1.0
# Existing league pods pick up a new base image when Server 2 next starts.
echo "Ready. Start Server 2 with: scripts/server2.sh k8s"
