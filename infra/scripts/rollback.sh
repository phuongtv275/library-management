#!/usr/bin/env bash
set -euo pipefail

APP_DIR="${APP_DIR:-/opt/library-management}"
cd "${APP_DIR}"

TARGET_TAG="${1:-}"
if [[ -z "${TARGET_TAG}" ]]; then
    if [[ -f "${APP_DIR}/.previous_tag" ]]; then
        TARGET_TAG="$(tr -d '[:space:]' < "${APP_DIR}/.previous_tag")"
    else
        echo "ERROR: No target_tag provided and ${APP_DIR}/.previous_tag does not exist." >&2
        exit 1
    fi
fi

if [[ ! -f "${APP_DIR}/.env" ]]; then
    echo "ERROR: Missing ${APP_DIR}/.env" >&2
    exit 1
fi

echo "==> [Rollback] Rolling back to tag: ${TARGET_TAG}"
echo "IMAGE_TAG=${TARGET_TAG}" > "${APP_DIR}/.env.release"

COMPOSE_CMD=(
    docker compose
    --env-file "${APP_DIR}/.env"
    --env-file "${APP_DIR}/.env.release"
    -f "${APP_DIR}/infra/docker/docker-compose.base.yml"
    -f "${APP_DIR}/infra/docker/docker-compose.prod.yml"
)

"${COMPOSE_CMD[@]}" pull
"${COMPOSE_CMD[@]}" up -d --remove-orphans

if "${APP_DIR}/infra/scripts/smoke-test.sh" "${TARGET_TAG}"; then
    echo "${TARGET_TAG}" > "${APP_DIR}/.current_tag"
    echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) ROLLBACK ${TARGET_TAG} SUCCESS" >> "${APP_DIR}/.deploy_history"
    echo "==> [Rollback] Successfully restored ${TARGET_TAG}"
    exit 0
else
    echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) ROLLBACK ${TARGET_TAG} FAILED" >> "${APP_DIR}/.deploy_history"
    echo "ERROR: Rollback smoke test failed for ${TARGET_TAG}" >&2
    exit 1
fi
