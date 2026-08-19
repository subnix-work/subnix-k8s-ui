# subnix-k8s-ui

Web-based Kubernetes cluster management UI.

**Direct successor to [`tinox-k8s-ui`](https://github.com/subnix-work/tinox-k8s-ui)**,
ported to a **pure single-process Quarkus application**. The Vaadin frontend
and the Kubernetes access logic run in the same process, the same JVM, the
same port — no separate backend process, no internal HTTP hop, and no
`kubectl`/`helm` subprocess for Kubernetes operations. Instead, a real
Kubernetes Java client ([`quarkus-kubernetes-client`](https://quarkus.io/guides/kubernetes-client),
fabric8-based) talks directly to the Kubernetes API.

## Screenshots

| Overview | Nodes (CPU/Memory sparklines) |
|---|---|
| ![Overview](docs/screenshots/overview.png) | ![Nodes](docs/screenshots/nodes-metrics.png) |

| Pods (Logs/Exec/Delete actions) | Events |
|---|---|
| ![Pods](docs/screenshots/pods-list.png) | ![Events](docs/screenshots/events.png) |

| ServiceAccount "Access" tab (native RBAC, not in the predecessor) | Helm releases |
|---|---|
| ![Access](docs/screenshots/access-tab.png) | ![Helm](docs/screenshots/helm-releases.png) |

## Features

- Cluster overview (node/namespace/pod counts, pod phase distribution)
- Generic list/detail view for 21 resource types (see below), incl. YAML
  view + Server-Side Apply, delete/scale/restart, node cordon/uncordon/drain
- Live pod logs (native fabric8 `watchLog()`, follow/pause), incl. JSON log
  formatting via `jgrep` (raw/formatted toggle)
- Interactive exec terminal per pod/container (xterm.js, native fabric8
  exec — no local PTY process)
- CPU/memory metrics (`client.top()`) as grid sparklines + larger charts in
  the detail view
- Cluster events dashboard with filters (type/kind/free text)
- Helm release management (list/status/values/uninstall, CLI subprocess)
- **RBAC "Access" tab for ServiceAccounts** — a sortable/filterable table of
  effective permissions built from live API discovery + parallel
  `SubjectAccessReview` checks, not a raw-text `kubectl auth can-i --list`
  passthrough
- Multi-context support (context selection in the navbar)

### Supported resource types

Cluster: Nodes, Namespaces · Workloads: Pods, Deployments, ReplicaSets,
StatefulSets, DaemonSets, Jobs, CronJobs · Network: Services, Ingresses ·
Config: ConfigMaps, Secrets · Storage: PersistentVolumes,
PersistentVolumeClaims, StorageClasses · Access Control: ServiceAccounts,
Roles, RoleBindings, ClusterRoles, ClusterRoleBindings

**Not supported:** Custom Resources (CRDs) — there is no generic CRD
detection/view; a new, statically known resource type can, however, be
added via a one-line entry in `ResourceKind.ALL`
(`src/main/java/de/subnix/resource/ResourceKind.java`), since the resource
service operates generically over `:kind` via
`client.genericKubernetesResources(...)` for every entry, built-in or CRD.

## What's different from `tinox-k8s-ui`

- **One process instead of two.** The predecessor ran a separate Tinox
  backend (shelling out to `kubectl`/`helm`) and a Quarkus/Vaadin frontend
  talking to it over an internal HTTP hop. This project merges both into a
  single Quarkus process — Vaadin views call CDI-injected services directly,
  in-process.
- **A real Kubernetes client instead of `kubectl` subprocesses.** All
  Kubernetes operations (resource CRUD, node cordon/uncordon/drain, metrics,
  events, YAML get/apply, log streaming, exec) go through the fabric8
  `KubernetesClient` talking to the API server directly — no `kubectl`
  binary in the image at all. `helm` remains a CLI subprocess (no mature
  Java Helm client exists with adequate parity for release management).
- **Native log streaming and exec**, not a polling workaround. The
  predecessor's log-tailing protocol was a deliberate workaround for a
  concurrency bug in Tinox's runtime; that constraint doesn't exist in
  Quarkus, so this project uses fabric8's native `watchLog()`/exec streaming
  directly, pushed to the UI via Vaadin's `@Push`.

## Architecture

```
┌─────────────────────────────────────────────────────┐
│  subnix-k8s-ui -- one process, one port              │
│                                                          │
│   Vaadin UI  ──in-process CDI injection──▶  Services    │
│  (browser,                                (ResourceSer- │
│   @Push)     ◀───────────────────────────  vice, Metrics-│
│                                            Service, Rbac- │
│                                            AccessService, │
│                                            HelmService...)│
└──────────────────────────┬───────────────────────────┘
                            │ fabric8 KubernetesClient (HTTPS)
                            │ + `helm` CLI subprocess (Helm only)
                            ▼
                   Kubernetes cluster
              (via mounted/generated kubeconfig)
```

No internal HTTP hop, no second process, no `kubectl` anywhere — every
Kubernetes operation except Helm release management goes through the
in-process fabric8 `KubernetesClient` talking to the API server directly.

## Access protection

This application has **no built-in authentication or authorization** — the
same deliberate decision as its predecessor `tinox-k8s-ui`. It assumes it
runs on a trusted internal network (e.g. behind a VPN), not exposed directly
to the internet. This is a highly privileged UI: it can read Secrets, delete
resources, and open an interactive shell inside any pod, all with whatever
RBAC permissions the kubeconfig it's given carries.

If you need to expose this UI beyond a trusted internal network, put a
reverse proxy with its own authentication in front of it (e.g.
[`oauth2-proxy`](https://oauth2-proxy.github.io/oauth2-proxy/)) — this
project does not attempt to solve that itself.

## Local dev setup

```bash
mvn quarkus:dev
```

Requires a valid kubeconfig (`KUBECONFIG` env var or `~/.kube/config`) — no
other setup needed for local development.

## Docker

A single Arch Linux runtime image (`Dockerfile` in the repo root, two build
stages). Stage 1 **natively compiles** the app (GraalVM/Mandrel, via
Quarkus's `native` Maven profile) inside
`quay.io/quarkus/ubi9-quarkus-mandrel-builder-image` — using the committed
Maven Wrapper (`mvnw`/`.mvn/`) rather than a plain `maven:...` image, since
the Mandrel builder image has a JDK + `native-image` + `gcc` but no Maven
preinstalled; `mvnw` bootstraps its own Maven distribution, so
`docker build` works standalone with no local GraalVM install and no
Docker-in-Docker trick. Stage 2 is the Arch runtime, now **with no JVM at
all** — just the native executable, `helm`, `gcloud`, and vendored
`jgrep`/`ygrep`. `jgrep`/`ygrep` (for JSON log formatting) ship as prebuilt
binaries under `vendor/` (`aur.archlinux.org` is not reachable via TLS from
the network this was built on; refreshing the `vendor/` binaries on a
machine with working AUR access is straightforward, see the comment in the
Dockerfile). `start.sh` resolves `KUBECONFIG` and then `exec`s the native
binary directly — no multi-process supervision needed, unlike the
predecessor.

Native compilation was verified end-to-end against a real cluster before
adopting it here — not just "it compiles": Vaadin's push channel, the
RBAC "Access" tab (fabric8 API discovery + parallel
`SubjectAccessReview` calls, a reflection-heavy path), native `watchLog()`
log streaming, the exec terminal (including its custom `QueueInputStream`
stdin plumbing — the trickiest bug in the whole port), and the `helm`
`ProcessBuilder` subprocess were each individually exercised
against the running native binary and the containerized image. Startup
time dropped from ~1.5s (JVM) to single-digit milliseconds.

```bash
docker build -t subnix-k8s-ui .

# Variant 1: mount kubeconfig
docker run --rm -p 8080:8080 \
  -v $HOME/.kube/config:/config/kubeconfig:ro \
  subnix-k8s-ui

# Variant 2: kubeconfig content as env var
docker run --rm -p 8080:8080 \
  -e KUBECONFIG_CONTENT="$(cat $HOME/.kube/config)" \
  subnix-k8s-ui

# Variant 3: GKE cluster, reusing the host's `gcloud auth login` session
docker run --rm -p 8080:8080 \
  -v $HOME/.config/gcloud:/config/gcloud \
  -e GCLOUD_CONFIG_PATH=/config/gcloud \
  -e GKE_PROJECT_ID=my-project \
  -e GKE_CLUSTER_LOCATION=europe-west3 \
  -e GKE_CLUSTER_NAME=my-cluster \
  subnix-k8s-ui
```

**Variant 3 (GKE)** exists because a kubeconfig generated by `gcloud
container clusters get-credentials` on the host doesn't work as-is inside
the container: it points its `exec` credential plugin at the host's own,
often absolute (e.g. Homebrew on macOS) `gke-gcloud-auth-plugin` path, which
doesn't exist in the container. Mounting the host's `~/.config/gcloud`
(read-write — gcloud caches refreshed access tokens back into it) lets the
container's own `gcloud` reuse that already-authenticated session and mint
a fresh kubeconfig with a path that's valid inside the container.

After that the UI is reachable at `http://localhost:8080`.

**Local clusters with `127.0.0.1`/`localhost` as the API server address**
(e.g. a local k3s/minikube, where `kubectl config view` shows a `server`
like `https://127.0.0.1:6443`): `127.0.0.1` inside the container is the
container itself, not the host — a normally bridged `docker run` can't
reach the API server (`connection refused`). Use `--network host` (Linux)
in that case. For a "real" cluster with a routable server address (the
normal case in production) this isn't necessary.

Fully verified live against a real cluster: `docker build --no-cache` from
scratch, `docker run --network host` with a real kubeconfig, browser
against `http://localhost:8080`, Playwright screenshot confirming real
cluster data in the UI (native executable, no JVM, no dev mode).

### Building without Docker

`mvn package -Pnative -Dquarkus.native.container-build=true` builds the
native executable directly on the host (still containerized for the actual
`native-image` compilation step, so no local GraalVM install is needed
either) — useful for testing the native build without a full Docker image
rebuild. Drop `-Dquarkus.native.container-build=true` only if a local
GraalVM/Mandrel with `native-image` is installed and on `PATH`.

## Status

Feature-complete: a real Kubernetes Java client (no `kubectl`), Helm
release management, native RBAC access review, live logs/exec, and a
native-image build — all verified against a real cluster.

## License

This project is licensed under the [Apache License 2.0](LICENSE) — the
same license as its main dependencies (Quarkus, Vaadin, fabric8
`kubernetes-client`).

The `vendor/jgrep` and `vendor/ygrep` binaries (prebuilt from the
`jgrep-bin`/`ygrep-bin` AUR packages, see the Dockerfile's vendoring note)
carry their own upstream license, which is unverified here — confirm it
independently before redistributing those two binaries.
