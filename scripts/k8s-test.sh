#!/usr/bin/env bash
# Runs the tests against real league pods. Needs scripts/k8s-up.sh first.
set -e
cd "$(dirname "$0")/.."
source scripts/k8s-env.sh
K8S_IT=1 ./gradlew :server2:test --tests '*KubernetesIT' --rerun --console=plain
