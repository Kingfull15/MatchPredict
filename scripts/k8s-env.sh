# Sourced: points Server 2 at the k3s cluster running in Docker.
gateway=$(docker network inspect mpa-net -f '{{(index .IPAM.Config 0).Gateway}}')
export LAUNCHER=kubernetes
export KUBECONFIG="$PWD/data/k3s.yaml"
export REGISTRY=localhost:5065
# Pods reach Server 2 through the Docker network, so it listens there as well as locally.
export LEAGUE_SERVER2_HOST="$gateway"
# 0.0.0.0 already includes the Docker network.
if [[ ${BIND_ADDRESS:-} != 0.0.0.0 ]]; then
    export BIND_ADDRESS="${BIND_ADDRESS:-127.0.0.1},$gateway"
fi
