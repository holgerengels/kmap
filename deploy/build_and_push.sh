#!/bin/bash
set -e

# Change directory to project root (one level up from deploy/)
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$ROOT_DIR"

REGISTRY="ghcr.io/holgerengels"
TARGET="${1:-all}"
TAG="$(date +%Y%m%d)-$(git rev-parse --short HEAD 2>/dev/null || echo 'nogit')"

build_and_push() {
  local name="$1"
  local dockerfile="$2"
  local image="${REGISTRY}/${name}"
  echo "==> Building ${name} (tags: latest, ${TAG})..."
  docker build --pull -f "${dockerfile}" -t "${image}:latest" -t "${image}:${TAG}" .
  echo "==> Pushing ${name} to registry..."
  docker push "${image}:latest"
  docker push "${image}:${TAG}"
}

case "$TARGET" in
  server)
    build_and_push "kmap-server" "deploy/server.docker"
    ;;
  frontend)
    build_and_push "kmap-frontend" "deploy/frontend.docker"
    ;;
  snappy)
    build_and_push "kmap-snappy" "deploy/snappy.docker"
    ;;
  all)
    build_and_push "kmap-server" "deploy/server.docker"
    build_and_push "kmap-frontend" "deploy/frontend.docker"
    build_and_push "kmap-snappy" "deploy/snappy.docker"
    ;;
  *)
    echo "Usage: $0 [all|server|frontend|snappy]"
    exit 1
    ;;
esac

echo "Done."
