#!/usr/bin/env bash
set -euo pipefail

IMAGE_TAG="${1:-unknown}"
TIMEOUT_SECONDS="${SMOKE_TEST_TIMEOUT:-90}"
INTERVAL_SECONDS=3

GATEWAY_URL="${GATEWAY_URL:-http://127.0.0.1:8080}"
PROMETHEUS_URL="${PROMETHEUS_URL:-http://127.0.0.1:9090}"

INTERNAL_SERVICES=(
    "catalog-service:8081"
    "member-service:8082"
    "circulation-service:8083"
    "inventory-service:8084"
    "fine-service:8085"
    "notification-service:8086"
)

wait_for_readiness() {
    local name="$1"
    local check_cmd="$2"
    local elapsed=0

    while (( elapsed < TIMEOUT_SECONDS )); do
        local status
        if status="$(eval "${check_cmd}" 2>/dev/null | jq -r '.status // empty' 2>/dev/null)" && [[ "${status}" == "UP" ]]; then
            echo "  [OK] ${name} readiness is UP (${elapsed}s)"
            return 0
        fi
        sleep "${INTERVAL_SECONDS}"
        elapsed=$(( elapsed + INTERVAL_SECONDS ))
    done

    echo "  [FAIL] ${name} did not become ready within ${TIMEOUT_SECONDS}s" >&2
    return 1
}

echo "==> [Smoke Test] Checking readiness endpoints (timeout: ${TIMEOUT_SECONDS}s)..."
wait_for_readiness "api-gateway" "curl -fsS ${GATEWAY_URL}/actuator/health/readiness"

for entry in "${INTERNAL_SERVICES[@]}"; do
    svc="${entry%%:*}"
    port="${entry##*:}"
    wait_for_readiness "${svc}" "docker exec ${svc} curl -fsS http://localhost:${port}/actuator/health/readiness"
done

echo "==> [Smoke Test] Checking API Gateway routing & X-Correlation-Id..."
CORR_ID="smoke-${IMAGE_TAG}"
HEADERS_FILE="$(mktemp)"
BODY_FILE="$(mktemp)"
trap 'rm -f "${HEADERS_FILE}" "${BODY_FILE}"' EXIT

HTTP_CODE="$(curl -sS -D "${HEADERS_FILE}" -o "${BODY_FILE}" -w "%{http_code}" \
    -H "X-Correlation-Id: ${CORR_ID}" \
    "${GATEWAY_URL}/api/v1/books")"

if [[ "${HTTP_CODE}" != "200" ]]; then
    echo "  [FAIL] GET /api/v1/books returned HTTP ${HTTP_CODE}" >&2
    cat "${BODY_FILE}" >&2
    exit 1
fi

ECHOED_CORR="$(awk -F': *' 'tolower($1)=="x-correlation-id"{print $2}' "${HEADERS_FILE}" | tr -d '\r' | tail -n 1)"
if [[ "${ECHOED_CORR}" != "${CORR_ID}" ]]; then
    echo "  [FAIL] Expected X-Correlation-Id='${CORR_ID}', got '${ECHOED_CORR}'" >&2
    exit 1
fi

jq -e . "${BODY_FILE}" >/dev/null
echo "  [OK] GET /api/v1/books -> HTTP 200, X-Correlation-Id=${ECHOED_CORR}"

echo "==> [Smoke Test] Checking Prometheus targets (if running)..."
if curl -fsS "${PROMETHEUS_URL}/-/ready" >/dev/null 2>&1; then
    PROM_TIMEOUT=30
    PROM_ELAPSED=0
    DOWN_TARGETS=""
    while (( PROM_ELAPSED < PROM_TIMEOUT )); do
        DOWN_TARGETS="$(curl -fsS "${PROMETHEUS_URL}/api/v1/targets" | jq -r '.data.activeTargets[] | select(.labels.job=="library-microservices" and .health != "up") | .labels.instance')"
        if [[ -z "${DOWN_TARGETS}" ]]; then
            break
        fi
        sleep 5
        PROM_ELAPSED=$(( PROM_ELAPSED + 5 ))
    done
    if [[ -n "${DOWN_TARGETS}" ]]; then
        echo "  [FAIL] Prometheus reports down targets after ${PROM_TIMEOUT}s: ${DOWN_TARGETS}" >&2
        exit 1
    fi
    echo "  [OK] All Prometheus library-microservices targets are UP"
else
    echo "  [SKIP] Prometheus not reachable at ${PROMETHEUS_URL}"
fi

echo "==> [Smoke Test] PASS for ${IMAGE_TAG}"
