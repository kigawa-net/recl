FROM gradle:9.6.0-jdk21 AS build
WORKDIR /workspace

# Fortis lives in its own public repository and is pinned in gradle/fortis.version.
# It is cloned outside the build context so the embedded storage module can be compiled.
COPY gradle/fortis.version /tmp/fortis.version
RUN set -eux; \
    if ! command -v git >/dev/null 2>&1; then \
      apt-get update; \
      apt-get install -y --no-install-recommends git; \
      rm -rf /var/lib/apt/lists/*; \
    fi; \
    git clone --quiet --filter=blob:none https://github.com/kigawa-net/fortis.git /fortis; \
    git -C /fortis checkout --quiet "$(cat /tmp/fortis.version)"; \
    git -C /fortis rev-parse HEAD

COPY . .
RUN gradle --no-daemon -Pfortis.dir=/fortis :app:installDist

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --create-home recl
WORKDIR /app
COPY --from=build --chown=10001:10001 /workspace/app/build/install/app/ ./
USER 10001:10001
ENV PORT=8080
EXPOSE 8080
ENTRYPOINT ["/app/bin/app"]
