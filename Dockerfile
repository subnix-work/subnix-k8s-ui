# syntax=docker/dockerfile:1
#
# Single-image build: one native-compiled Quarkus/Vaadin executable + helm +
# jgrep/ygrep (for the JSON log-formatting feature), all in one Arch Linux
# runtime image. Arch (not Debian) mainly because jgrep/ygrep are otherwise
# only published via AUR -- see the vendor/ note below for why this image
# doesn't actually build them via AUR at image-build time. Unlike the
# predecessor tinox-k8s-ui, there is no `kubectl` in this image at all:
# every Kubernetes operation goes through the in-process fabric8
# KubernetesClient talking to the API server directly. `helm` remains a CLI
# subprocess (no mature Java Helm client exists with adequate parity for
# release management).
#
# Native compilation (GraalVM/Mandrel, via quarkus-maven-plugin's `native`
# profile) was verified end-to-end against the real cluster before this
# Dockerfile was switched over to it: Vaadin's push channel, the
# fabric8-based RBAC discovery/SubjectAccessReview
# path, native watchLog() log streaming, the exec terminal's custom
# QueueInputStream plumbing, and the helm ProcessBuilder subprocess were all
# individually confirmed working in the native binary, not just "it
# compiles". The payoff: no JVM in the runtime image at all
# (`jre-openjdk-headless` dropped), a ~35ms cold start instead of ~1.5s, and
# a smaller resident memory footprint.
#
# jgrep/ygrep are vendored as prebuilt binaries (vendor/jgrep, vendor/ygrep
# -- real release builds, stripped, from `jgrep-bin`/`ygrep-bin` AUR
# installs) rather than built from AUR inside this Dockerfile, for the same
# reason as the predecessor project: aur.archlinux.org fails a TLS
# handshake from this network. Vendoring sidesteps it entirely; if AUR
# access is fixed later, the vendor/ binaries can just be refreshed from
# `pacman -Qi jgrep-bin ygrep-bin`'s install location.

# ---- Stage 1: native-compile the Quarkus/Vaadin application ----
# The Mandrel builder image ships a JDK + GraalVM native-image + gcc, but no
# Maven -- the Maven Wrapper (mvnw, self-bootstrapping, no local Maven
# install required either on the host or in this stage) is what makes this
# stage buildable via a plain `docker build` alone, no `-v /var/run/docker.sock`
# docker-in-docker trick and no dependency on a local GraalVM install on the
# machine running `docker build`.
FROM quay.io/quarkus/ubi9-quarkus-mandrel-builder-image:jdk-25 AS app-builder
WORKDIR /code
COPY --chown=quarkus:quarkus mvnw ./
COPY --chown=quarkus:quarkus .mvn .mvn
COPY --chown=quarkus:quarkus pom.xml ./
COPY --chown=quarkus:quarkus src ./src
# Vaadin's production frontend bundle (minified JS, no dev-mode Vite
# server) is Quarkus's own default for a plain `package` (only
# `quarkus:dev` uses the dev bundle) -- no extra -Pproduction-style
# profile needed here. No `-Dquarkus.native.container-build=true`: this
# stage already IS the native builder container, so native-image runs
# directly instead of spawning a nested one.
RUN ./mvnw -q package -Pnative -DskipTests

# ---- Stage 2: runtime ----
FROM archlinux:latest
RUN pacman -Sy --noconfirm --needed helm ca-certificates bash curl python tar gzip \
    && pacman -Scc --noconfirm

# gcloud CLI + gke-gcloud-auth-plugin -- needed for two independent
# reasons: (1) a GKE kubeconfig's `exec:` credential-plugin entry
# references gke-gcloud-auth-plugin, and fabric8 (like any client-go
# compatible client) invokes it exactly like kubectl would, so the binary
# must be present regardless of kubectl itself no longer being needed;
# (2) the GCLOUD_CONFIG_PATH credential mode in start.sh needs
# `gcloud container clusters get-credentials` to generate the kubeconfig
# in the first place. Installed from Google's own tarball
# (storage.googleapis.com), not AUR/pacman -- same reasoning as the
# jgrep/ygrep vendoring note above (only aur.archlinux.org itself is
# unreachable from this network; dl.google.com 404s on this exact path,
# storage.googleapis.com/cloud-sdk-release/ is where it actually lives).
RUN curl -fsSL https://storage.googleapis.com/cloud-sdk-release/google-cloud-cli-linux-x86_64.tar.gz -o /tmp/gcloud.tar.gz \
    && tar -xzf /tmp/gcloud.tar.gz -C /opt \
    && rm /tmp/gcloud.tar.gz \
    && /opt/google-cloud-sdk/install.sh --quiet --usage-reporting=false --path-update=false --command-completion=false \
    && /opt/google-cloud-sdk/bin/gcloud components install gke-gcloud-auth-plugin --quiet \
    && pacman -Scc --noconfirm
ENV PATH="/opt/google-cloud-sdk/bin:${PATH}"
# Required by client-go's exec-credential plugin lookup in older kubectl/
# gcloud combinations; current versions default this to true already, but
# setting it explicitly costs nothing and avoids a version-dependent trap.
ENV USE_GKE_GCLOUD_AUTH_PLUGIN=True

COPY vendor/jgrep /usr/bin/jgrep
COPY vendor/ygrep /usr/bin/ygrep
COPY --from=app-builder /code/target/*-runner /app/subnix-k8s-ui
COPY start.sh /app/start.sh
RUN chmod +x /app/start.sh /app/subnix-k8s-ui /usr/bin/jgrep /usr/bin/ygrep

ENV KUBECONFIG_PATH=/config/kubeconfig

EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=3 \
    CMD curl -fsS http://localhost:8080/q/health || exit 1

ENTRYPOINT ["/app/start.sh"]
