#!/usr/bin/env bash
# Runs the subnix-k8s-ui Docker image, mounting the host's kubeconfig
# read-only (README "Variant 1" -- the common case for a local/routable
# cluster). For GKE clusters or an inline KUBECONFIG_CONTENT, run `docker
# run` yourself per the other variants documented in the README.
set -euo pipefail

IMAGE_TAG="${IMAGE_TAG:-subnix-k8s-ui}"
PORT="${PORT:-8095}"
KUBECONFIG_SRC="${KUBECONFIG:-$HOME/.kube/config}"

if [ ! -f "$KUBECONFIG_SRC" ]; then
    echo "[run-docker.sh] ERROR: no kubeconfig found at $KUBECONFIG_SRC. Set KUBECONFIG to point at one." >&2
    exit 1
fi

echo "[run-docker.sh] starting $IMAGE_TAG on port $PORT, kubeconfig=$KUBECONFIG_SRC"
docker run --rm -p "8095:8095" -e QUARKUS_HTTP_PORT=8095 --network=host \
    -v "${KUBECONFIG_SRC}:/config/kubeconfig:ro" \
    "$IMAGE_TAG"
