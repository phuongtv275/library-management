#!/usr/bin/env bash
set -euo pipefail

APP_DIR="${APP_DIR:-/opt/library-management}"
cd "${APP_DIR}"

IMAGE_TAG="${1:-}"
if [[ -z "${IMAGE_TAG}" ]]; then
    echo "Usage: $0 <IMAGE_TAG>" >&2
    exit 1
fi

if [[ ! -f "${APP_DIR}/.env" ]]; then
    echo "ERROR: Missing ${APP_DIR}/.env" >&2
    exit 1
fi

if [[ -f "${APP_DIR}/.current_tag" ]]; then
    CURRENT_TAG="$(tr -d '[:space:]' < "${APP_DIR}/.current_tag")"
    if [[ -n "${CURRENT_TAG}" && "${CURRENT_TAG}" != "${IMAGE_TAG}" ]]; then
        echo "${CURRENT_TAG}" > "${APP_DIR}/.previous_tag"
        echo "==> [Deploy] Saved previous tag: ${CURRENT_TAG}"
    fi
fi

echo "==> [Deploy] Deploying image tag: ${IMAGE_TAG}"
echo "IMAGE_TAG=${IMAGE_TAG}" > "${APP_DIR}/.env.release"

COMPOSE_CMD=(
    docker compose
    --env-file "${APP_DIR}/.env"
    --env-file "${APP_DIR}/.env.release"
    -f "${APP_DIR}/infra/docker/docker-compose.base.yml"
    -f "${APP_DIR}/infra/docker/docker-compose.prod.yml"
)

"${COMPOSE_CMD[@]}" pull
"${COMPOSE_CMD[@]}" up -d --remove-orphans

if "${APP_DIR}/infra/scripts/smoke-test.sh" "${IMAGE_TAG}"; then
    echo "${IMAGE_TAG}" > "${APP_DIR}/.current_tag"
    echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) DEPLOY ${IMAGE_TAG} SUCCESS" >> "${APP_DIR}/.deploy_history"
    echo "==> [Deploy] Release ${IMAGE_TAG} succeeded!"
    exit 0
else
    echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) DEPLOY ${IMAGE_TAG} FAILED" >> "${APP_DIR}/.deploy_history"
    echo "ERROR: Smoke test failed for ${IMAGE_TAG}." >&2
    if [[ -f "${APP_DIR}/.previous_tag" ]]; then
        echo "==> [Deploy] Triggering automatic rollback to previous tag..." >&2
        "${APP_DIR}/infra/scripts/rollback.sh" || echo "ERROR: Automatic rollback also failed!" >&2
    fi
    exit 1
fi
