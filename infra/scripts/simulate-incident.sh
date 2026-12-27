#!/usr/bin/env bash
set -euo pipefail

ACTION="${1:-}"
SERVICE="${2:-}"

ALLOWED_SERVICES=(
    "api-gateway"
    "catalog-service"
    "member-service"
    "circulation-service"
    "inventory-service"
    "fine-service"
    "notification-service"
)

is_allowed_service() {
    local target="$1"
    for svc in "${ALLOWED_SERVICES[@]}"; do
        if [[ "${svc}" == "${target}" ]]; then
            return 0
        fi
    done
    return 1
}

usage() {
    echo "Usage: $0 <stop|start|status> [service-name]" >&2
    echo "Allowed services: ${ALLOWED_SERVICES[*]}" >&2
    exit 1
}

case "${ACTION}" in
    stop|start)
        if [[ -z "${SERVICE}" ]] || ! is_allowed_service "${SERVICE}"; then
            usage
        fi
        echo "==> [Incident Simulation] docker ${ACTION} ${SERVICE}"
        docker "${ACTION}" "${SERVICE}"
        docker ps -a --filter "name=^/${SERVICE}$" --format "table {{.Names}}\t{{.Status}}"
        ;;
    status)
        docker ps -a --format "table {{.Names}}\t{{.Status}}" | grep -E "NAMES|api-gateway|catalog-service|member-service|circulation-service|inventory-service|fine-service|notification-service|postgres|kafka" || true
        ;;
    *)
        usage
        ;;
esac
