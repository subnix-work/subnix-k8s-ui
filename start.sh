#!/usr/bin/env bash
# Container entrypoint: resolves KUBECONFIG (mounted gcloud session, mounted
# file, or inline content), then execs the single native Quarkus
# executable directly -- no JVM to launch, no two-phase startup dance, no
# health-check wait loop, no `wait -n` supervision of a second process.
# `exec` replaces this shell with the native binary as PID 1, so a
# container `docker stop`/SIGTERM reaches it directly, and it dying takes
# the container down with it -- already Docker's default ENTRYPOINT
# behavior, no supervision code needed to get that.
set -euo pipefail

# ---- KUBECONFIG resolution ----
# Three supported ways in: a mounted gcloud session (GCLOUD_CONFIG_PATH,
# for GKE clusters -- see below), a mounted kubeconfig file
# (KUBECONFIG_PATH, default /config/kubeconfig), or inline kubeconfig
# content via an env var (KUBECONFIG_CONTENT, e.g. from a Kubernetes
# Secret) written to a private temp file at startup. GCLOUD_CONFIG_PATH
# wins if set, then KUBECONFIG_CONTENT, then KUBECONFIG_PATH.
if [ -n "${GCLOUD_CONFIG_PATH:-}" ]; then
    # Reuses a `gcloud auth login` session from the host (mounted in
    # read-write -- gcloud caches refreshed access tokens back into its
    # own credentials.db) instead of a static kubeconfig, and lets gcloud
    # itself mint a kubeconfig whose exec-plugin path points at THIS
    # container's own gcloud install, not whatever absolute path the
    # host's gcloud lives at.
    if [ ! -d "$GCLOUD_CONFIG_PATH" ]; then
        echo "[start.sh] ERROR: GCLOUD_CONFIG_PATH=$GCLOUD_CONFIG_PATH is set but is not a directory. Mount your host's gcloud config dir there (e.g. -v \$HOME/.config/gcloud:$GCLOUD_CONFIG_PATH)." >&2
        exit 1
    fi
    : "${GKE_PROJECT_ID:?GCLOUD_CONFIG_PATH is set -- GKE_PROJECT_ID is required too}"
    : "${GKE_CLUSTER_LOCATION:?GCLOUD_CONFIG_PATH is set -- GKE_CLUSTER_LOCATION is required too}"
    : "${GKE_CLUSTER_NAME:?GCLOUD_CONFIG_PATH is set -- GKE_CLUSTER_NAME is required too}"
    export CLOUDSDK_CONFIG="$GCLOUD_CONFIG_PATH"
    export KUBECONFIG="${HOME}/.kube/config"
    mkdir -p "$(dirname "$KUBECONFIG")"
    echo "[start.sh] using GCLOUD_CONFIG_PATH=$GCLOUD_CONFIG_PATH -- fetching GKE credentials for $GKE_CLUSTER_NAME ($GKE_CLUSTER_LOCATION, project $GKE_PROJECT_ID)"
    if ! gcloud container clusters get-credentials "$GKE_CLUSTER_NAME" \
        --project="$GKE_PROJECT_ID" --location="$GKE_CLUSTER_LOCATION"; then
        echo "[start.sh] ERROR: 'gcloud container clusters get-credentials' failed. Is the mounted gcloud session authenticated? Run 'gcloud auth login' on the host and retry." >&2
        exit 1
    fi
    echo "[start.sh] KUBECONFIG generated at $KUBECONFIG via gcloud"
elif [ -n "${KUBECONFIG_CONTENT:-}" ]; then
    KUBECONFIG_FILE="$(mktemp)"
    chmod 600 "$KUBECONFIG_FILE"
    printf '%s' "$KUBECONFIG_CONTENT" > "$KUBECONFIG_FILE"
    export KUBECONFIG="$KUBECONFIG_FILE"
    echo "[start.sh] using KUBECONFIG_CONTENT (written to $KUBECONFIG_FILE)"
elif [ -n "${KUBECONFIG_PATH:-}" ] && [ -f "$KUBECONFIG_PATH" ]; then
    export KUBECONFIG="$KUBECONFIG_PATH"
    echo "[start.sh] using KUBECONFIG_PATH=$KUBECONFIG_PATH"
else
    echo "[start.sh] ERROR: none of GCLOUD_CONFIG_PATH, KUBECONFIG_CONTENT, or a file at KUBECONFIG_PATH ($KUBECONFIG_PATH) was found." >&2
    echo "[start.sh] Mount a gcloud config dir at GCLOUD_CONFIG_PATH (+ GKE_PROJECT_ID/GKE_CLUSTER_LOCATION/GKE_CLUSTER_NAME), mount a kubeconfig at $KUBECONFIG_PATH, or set KUBECONFIG_CONTENT with its contents." >&2
    exit 1
fi

echo "[start.sh] starting subnix-k8s-ui (native)..."
exec /app/subnix-k8s-ui
