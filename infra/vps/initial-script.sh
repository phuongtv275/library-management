#!/usr/bin/env bash
set -euo pipefail

# Day-0 VPS Provisioning Script for 05_Library_Management (Ubuntu 22.04/24.04)
# Run as root ONCE on a fresh VPS before switching to the deploy user.

DEPLOY_USER="${DEPLOY_USER:-phuongtv}"
APP_DIR="${APP_DIR:-/opt/library-management}"
SWAP_SIZE="${SWAP_SIZE:-4G}"
DEPLOY_SSH_PUBKEY="${DEPLOY_SSH_PUBKEY:-}"

export DEBIAN_FRONTEND=noninteractive

if [[ "${EUID}" -ne 0 ]]; then
    echo "ERROR: Please run this script as root (e.g. sudo bash initial-script.sh)." >&2
    exit 1
fi

echo "==> [1/8] Updating system packages..."
apt-get update
apt-get upgrade -y

echo "==> [2/8] Installing base packages, Nginx, and Certbot..."
apt-get install -y \
    ca-certificates \
    curl \
    gnupg \
    git \
    rsync \
    jq \
    ufw \
    nginx \
    certbot \
    python3-certbot-nginx

echo "==> [3/8] Installing Docker Engine & Compose plugin..."
install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg | gpg --batch --yes --dearmor -o /etc/apt/keyrings/docker.gpg
chmod a+r /etc/apt/keyrings/docker.gpg

UBUNTU_CODENAME="$(. /etc/os-release && echo "${VERSION_CODENAME}")"
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu ${UBUNTU_CODENAME} stable" > /etc/apt/sources.list.d/docker.list

apt-get update
apt-get install -y \
    docker-ce \
    docker-ce-cli \
    containerd.io \
    docker-buildx-plugin \
    docker-compose-plugin

systemctl enable --now docker

echo "==> [4/8] Creating deploy user '${DEPLOY_USER}' and configuring groups..."
if ! id "${DEPLOY_USER}" >/dev/null 2>&1; then
    adduser --disabled-password --gecos "" "${DEPLOY_USER}"
fi
groupadd -f docker
usermod -aG sudo,docker "${DEPLOY_USER}"

echo "==> [5/8] Preparing SSH directory for '${DEPLOY_USER}'..."
SSH_DIR="/home/${DEPLOY_USER}/.ssh"
AUTH_KEYS="${SSH_DIR}/authorized_keys"
install -d -m 700 -o "${DEPLOY_USER}" -g "${DEPLOY_USER}" "${SSH_DIR}"
touch "${AUTH_KEYS}"

if [[ ! -s "${AUTH_KEYS}" && -s /root/.ssh/authorized_keys ]]; then
    cp /root/.ssh/authorized_keys "${AUTH_KEYS}"
fi

if [[ -n "${DEPLOY_SSH_PUBKEY}" ]] && ! grep -qxF "${DEPLOY_SSH_PUBKEY}" "${AUTH_KEYS}"; then
    echo "${DEPLOY_SSH_PUBKEY}" >> "${AUTH_KEYS}"
fi

chmod 600 "${AUTH_KEYS}"
chown "${DEPLOY_USER}:${DEPLOY_USER}" "${AUTH_KEYS}"

echo "==> [6/8] Creating application directory '${APP_DIR}'..."
mkdir -p "${APP_DIR}/backups"
chown -R "${DEPLOY_USER}:${DEPLOY_USER}" "${APP_DIR}"

echo "==> [7/8] Configuring kernel vm.max_map_count for Elasticsearch & Swap (${SWAP_SIZE})..."
cat > /etc/sysctl.d/99-elasticsearch.conf <<'EOF'
vm.max_map_count=262144
EOF

if ! swapon --show | grep -q '/swapfile'; then
    if [[ ! -f /swapfile ]]; then
        fallocate -l "${SWAP_SIZE}" /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=4096 status=progress
    fi
    chmod 600 /swapfile
    mkswap /swapfile
    swapon /swapfile
fi

if ! grep -q '^/swapfile ' /etc/fstab; then
    echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

cat > /etc/sysctl.d/99-swap.conf <<'EOF'
vm.swappiness=10
EOF

sysctl --system >/dev/null

echo "==> [8/8] Enabling Nginx & configuring UFW firewall..."
systemctl enable --now nginx

ufw default deny incoming
ufw default allow outgoing
ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable

echo ""
echo "============================================================"
echo "VPS provisioning complete!"
echo "============================================================"
docker --version
docker compose version
echo "vm.max_map_count = $(sysctl -n vm.max_map_count)"
ufw status verbose
echo ""
echo "Next steps:"
echo "  1. (Optional) Set a sudo password:  passwd ${DEPLOY_USER}"
echo "  2. Append GitHub Actions deploy public key to ${AUTH_KEYS} (if not passed via DEPLOY_SSH_PUBKEY)"
echo "  3. Verify SSH login as ${DEPLOY_USER} and Docker access:  docker ps"
echo "  4. Create ${APP_DIR}/.env from .env.example and run:  chmod 600 ${APP_DIR}/.env"
echo "  5. Configure Nginx site from infra/nginx/library-management.conf and reload Nginx"
