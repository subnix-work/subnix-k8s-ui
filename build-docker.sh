#!/usr/bin/env bash
# Builds the subnix-k8s-ui Docker image (native compile inside the build
# stage -- see the Dockerfile's own comments for why: no local GraalVM
# install needed, just Docker).
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

IMAGE_TAG="${IMAGE_TAG:-subnix-k8s-ui}"

echo "[build-docker.sh] building $IMAGE_TAG..."
docker build -t "$IMAGE_TAG" .
