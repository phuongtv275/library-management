# DevOps Runbook — 05_Library_Management

Tài liệu hướng dẫn vận hành, triển khai, giám sát, xử lý sự cố và khôi phục (rollback) cho hệ thống **Quản lý Thư viện (05_Library_Management)** trên môi trường Local và Linux Server.

---

## 1. Yêu cầu Hạ tầng & Quy hoạch Thư mục Server

### 1.1. Thông số Linux Server đề xuất

* **Hệ điều hành**: Ubuntu 22.04 LTS hoặc Ubuntu 24.04 LTS (64-bit).
* **Cấu hình tối thiểu**: 4 vCPU, 8 GB RAM, 40 GB SSD (đủ vận hành đồng thời 7 Spring Boot containers, PostgreSQL, Apache Kafka KRaft, Prometheus/Grafana/Alertmanager và EFK stack).
* **Phần mềm bắt buộc**: Docker Engine (`>= 24.x`), Docker Compose v2 (`docker compose`), `curl`, `jq`, `rsync`.

### 1.2. Cấu trúc thư mục triển khai trên Linux Server

Toàn bộ cấu hình vận hành được đặt tập trung tại `/opt/library-management/`:

```text
/opt/library-management/
├── .env                    # Biến môi trường & secret thật (chmod 600, KHÔNG commit Git)
├── .env.release            # Chứa IMAGE_TAG hiện tại đang chạy (do deploy.sh cập nhật)
├── .current_tag            # Lưu tag bất biến đang hoạt động (ví dụ: sha-a1b2c3d)
├── .previous_tag           # Lưu tag ổn định ngay trước đó để rollback tức thì
├── .deploy_history         # Nhật ký lịch sử các lần deploy/rollback kèm timestamp
├── backups/                # Thư mục lưu file sao lưu PostgreSQL định kỳ
└── infra/                  # Đồng bộ tự động từ thư mục infra/ trong GitHub repo
    ├── docker/
    ├── nginx/
    ├── monitoring/
    ├── logging/
    ├── scripts/
    └── vps/
```

### 1.3. Danh sách Secrets & Biến môi trường

| Nơi lưu trữ | Tên biến / Secret | Mục đích |
| :--- | :--- | :--- |
| GitHub Actions Secrets | `SERVER_HOST` | Địa chỉ IP hoặc domain của Linux Server |
| GitHub Actions Secrets | `SERVER_USER` | User Linux dùng để deploy (ví dụ `phuongtv`, không dùng `root`) |
| GitHub Actions Secrets | `SERVER_SSH_KEY` | Private SSH key tương ứng với `authorized_keys` của user deploy |
| GitHub Actions Secrets | `GHCR_READ_TOKEN` | Chỉ cần nếu repo/image để chế độ **private** (repo `phuongtv275/library-management` đang **Public** nên không cần) |
| Server `.env` (`chmod 600`) | `POSTGRES_PASSWORD`, `CATALOG_DB_PASS`, ... | Mật khẩu PostgreSQL và 6 user DB độc lập |
| Server `.env` (`chmod 600`) | `CLUSTER_ID`, `KAFKA_HEAP_OPTS="-Xms256m -Xmx384m"` | Cấu hình cụm Apache Kafka KRaft và giới hạn JVM heap (bọc ngoặc kép để an toàn khi đọc bằng Bash) |
| Server `.env` (`chmod 600`) | `OBSERVABILITY_PROFILES` | Profile Compose tự động bật trong `deploy.sh`: `monitoring,logging` (mặc định), `monitoring`, `logging`, hoặc `none` |
| Server `.env` (`chmod 600`) | `GRAFANA_ADMIN_USER`, `GRAFANA_ADMIN_PASSWORD` | Tài khoản quản trị Grafana |
| Server `.env` (`chmod 600`) | `ALERTMANAGER_WEBHOOK_URL` | Webhook Discord/Telegram/Slack nhận cảnh báo từ Alertmanager |

---

## 2. Thiết lập Linux Server từ Đầu (Day-0 Provisioning)

Thực hiện một lần duy nhất khi chuẩn bị máy chủ Ubuntu mới (22.04/24.04).

### Cách khuyến nghị: Chạy script tự động `infra/vps/initial-script.sh`

Đăng nhập bằng `root` và chạy script idempotent có sẵn trong repo:

```bash
bash infra/vps/initial-script.sh

# Hoặc truyền luôn Public Key của GitHub Actions & dung lượng Swap
SWAP_SIZE=4G DEPLOY_SSH_PUBKEY="ssh-ed25519 AAAA... github-actions-deploy" bash infra/vps/initial-script.sh
```

Script tự động thực hiện đủ các bước: cài Docker Engine/Compose, Nginx, Certbot, `rsync`, `jq`, `ufw`; tạo user `phuongtv` (`sudo,docker`); chuẩn bị `~/.ssh/authorized_keys`; tạo `/opt/library-management/backups`; đặt `vm.max_map_count=262144` (`/etc/sysctl.d/99-elasticsearch.conf`); tạo Swap `4G` (`vm.swappiness=10`); bật Nginx & cấu hình UFW chỉ mở `OpenSSH`, `80/tcp`, `443/tcp`.

### Chi tiết các bước thủ công tương ứng (tham khảo)

### Bước 1: Tạo user `phuongtv` và cài Docker

```bash
# Tạo user phuongtv và cấp quyền docker
sudo adduser --disabled-password --gecos "" phuongtv
sudo usermod -aG sudo,docker phuongtv

# Cài đặt công cụ hỗ trợ smoke test, đồng bộ file và Nginx
sudo apt-get update && sudo apt-get install -y curl jq rsync nginx certbot python3-certbot-nginx
```

### Bước 2: Cấu hình nhân Linux cho Elasticsearch (Bắt buộc)

Elasticsearch yêu cầu `vm.max_map_count` tối thiểu `262144`; nếu thiếu container Elasticsearch sẽ tự thoát ngay khi khởi động:

```bash
sudo sysctl -w vm.max_map_count=262144
echo "vm.max_map_count=262144" | sudo tee /etc/sysctl.d/99-elasticsearch.conf >/dev/null
sudo sysctl --system
```

### Bước 3: Thiết lập tường lửa (UFW)

Chỉ mở các cổng thực sự cần thiết qua Nginx reverse proxy cài trực tiếp trên host Ubuntu (`22`, `80`, `443`); tuyệt đối không mở `5432` (PostgreSQL), `9092` (Kafka), `9200` (Elasticsearch), `8080`, `3000`, `5601` hay `8081–8086` ra Internet. Trong `docker-compose.prod.yml` và `docker-compose.observability.yml`, các cổng `8080`, `3000`, `5601`, `9090`, `9093`, `24224` chỉ bind vào `127.0.0.1`:

```bash
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow OpenSSH
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw --force enable
sudo ufw status verbose
```

### Bước 4: Chuẩn bị thư mục, SSH Key & Truy cập UI

```bash
sudo mkdir -p /opt/library-management/backups
sudo chown -R phuongtv:phuongtv /opt/library-management

# Chuyển sang user phuongtv
su - phuongtv
mkdir -p ~/.ssh && chmod 700 ~/.ssh
# Dán Public Key (chiều GitHub Actions -> VPS) vào ~/.ssh/authorized_keys rồi đặt chmod 600 ~/.ssh/authorized_keys

# Tạo file .env từ mẫu (repo Public có thể tải trực tiếp không cần git clone)
curl -fsSL https://raw.githubusercontent.com/phuongtv275/library-management/develop/.env.example -o /opt/library-management/.env
chmod 600 /opt/library-management/.env
nano /opt/library-management/.env

# Chỉ cần đăng nhập GHCR nếu image ở chế độ private
# echo "<GHCR_READ_TOKEN>" | docker login ghcr.io -u <GITHUB_USERNAME> --password-stdin
```

**Truy cập các UI nội bộ trên VPS**:
- **SSH Tunnel (nhanh, an toàn cho Staging/Demo)**:
  ```bash
  ssh -N -L 3000:127.0.0.1:3000 -L 5601:127.0.0.1:5601 -L 9090:127.0.0.1:9090 -L 9093:127.0.0.1:9093 phuongtv@<SERVER_IP>
  ```
- **Nginx trên host Ubuntu**: dùng mẫu `infra/nginx/library-management.conf` đặt tại `/etc/nginx/sites-available/library-management.conf` (chặn `/internal/` bằng `403`), reload bằng `sudo nginx -t && sudo systemctl reload nginx`.

---

## 3. Vận hành Local & Quy trình Triển khai (Day-1 Operations)

### 3.1. Khởi chạy trên máy Local

```bash
# 1. Tạo file .env local từ mẫu
cp .env.example .env

# 2. Build và khởi chạy cụm ứng dụng (Gateway + 6 Microservices + Postgres + Kafka)
docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml up -d --build

# 3. Khởi chạy cụm Monitoring & Logging theo Docker Compose profiles (chọn monitoring, logging hoặc cả hai)
docker compose --env-file .env \
  -f infra/docker/docker-compose.observability.yml \
  --profile monitoring --profile logging up -d

# 4. Kiểm tra trạng thái container (toàn bộ phải healthy)
docker compose -f infra/docker/docker-compose.base.yml ps
```

### 3.2. Triển khai trên Linux Server (Tự động & Thủ công)

* **Triển khai tự động (Staging — Mặc định)**: Khi PR được merge (`push`) vào `develop` (bỏ qua thay đổi `docs/**` và `**/*.md`), `.github/workflows/cd-deploy.yml` chạy thẳng (không chạy lại CI trùng lặp), đẩy đồng bộ cả 7 image gắn tag bất biến `sha-<7chars>` lên GHCR, `rsync` thư mục `infra/` sang `/opt/library-management/infra/` và gọi `deploy.sh`. Sau khi app deploy + smoke test PASS, `deploy.sh` tự động `up -d` cụm observability theo biến `OBSERVABILITY_PROFILES` và reload Prometheus (`/-/reload`). Repo đang ở chế độ **Public** nên server không cần `GHCR_READ_TOKEN`. (Nhánh `main` tạm thời chỉ chạy full CI, chưa tự động deploy Production.)
* **Triển khai thủ công một phiên bản cụ thể trên Server**:

```bash
cd /opt/library-management
./infra/scripts/deploy.sh sha-a1b2c3d
```

### 3.3. Kiểm chứng sau Triển khai (Post-Deploy Verification)

Script `infra/scripts/smoke-test.sh` tự động chạy ngay sau bước `docker compose up -d` và kiểm tra:

1. Endpoint `/actuator/health/readiness` của `api-gateway` và toàn bộ 6 microservices trả về HTTP `200` với `"status": "UP"` (chờ tối đa 90 giây).
2. Gửi request kiểm thử thực qua Gateway (`GET http://127.0.0.1:8080/api/v1/books`) kèm header `X-Correlation-Id: smoke-<IMAGE_TAG>`, kiểm tra HTTP `200`, xác nhận response trả về đúng `X-Correlation-Id` và JSON hợp lệ.
3. Nếu Prometheus đang chạy trên `http://127.0.0.1:9090`, chờ tối đa 30 giây (poll mỗi 5 giây) để xác nhận toàn bộ target `library-microservices` ở trạng thái `up`.

---

## 4. Quy trình Rollback (Tự động & Thủ công)

### 4.1. Rollback Tự động (Trong CD Pipeline)

Khi `deploy.sh` chạy `smoke-test.sh` và nhận mã thoát khác `0`:

1. `deploy.sh` đọc tag ổn định gần nhất trong `/opt/library-management/.previous_tag`.
2. Tự động gọi `./infra/scripts/rollback.sh` để ghi lại `IMAGE_TAG` cũ vào `.env.release`.
3. Chạy `docker compose pull && up -d --remove-orphans` để khôi phục container phiên bản trước.
4. Chạy lại `smoke-test.sh` để xác nhận hệ thống đã trở lại ổn định, ghi log vào `.deploy_history` và trả về `exit 1` để GitHub Actions đánh dấu bản phát hành lỗi là **Failed**.

### 4.2. Rollback Thủ công qua GitHub Actions (Khuyến nghị cho Demo & Vận hành)

1. Mở repository trên GitHub → tab **Actions** → chọn workflow **Manual Rollback (`rollback.yml`)**.
2. Nhấn **Run workflow**, nhập `target_tag` ổn định muốn quay về (ví dụ `sha-9c8d7e6`, có thể xem trong tab Packages/GHCR hoặc `.deploy_history`).
3. Theo dõi log job hoàn tất bước khôi phục container và `smoke-test.sh` báo **PASS**.

### 4.3. Rollback Khẩn cấp Trực tiếp trên Linux Server

```bash
cd /opt/library-management

# Xem lịch sử các tag đã triển khai
cat .deploy_history

# Rollback về phiên bản ngay trước đó (.previous_tag)
./infra/scripts/rollback.sh

# Hoặc rollback chỉ định chính xác một tag cụ thể
./infra/scripts/rollback.sh sha-9c8d7e6
```

---

## 5. Kịch bản Xử lý Sự cố (Incident Response Playbooks)

### Playbook 1: Cảnh báo `ServiceDown` (Service ngừng hoạt động)

* **Triệu chứng**: Alertmanager bắn cảnh báo `ServiceDown` sau 30 giây (`up{job="library-microservices"} == 0`); panel trạng thái trên Grafana Overview chuyển đỏ; các lời gọi từ `circulation-service` sang service bị sập tăng lỗi `5xx` hoặc timeout.
* **Các bước chẩn đoán**:
  1. Kiểm tra trạng thái container và mã thoát (xem có bị `OOMKilled` hay crash không):

     ```bash
     docker ps -a --filter "name=inventory-service"
     docker inspect inventory-service --format='State={{.State.Status}} ExitCode={{.State.ExitCode}} OOMKilled={{.State.OOMKilled}}'
     ```
  2. Xem log cuối cùng trước khi sập:

     ```bash
     docker logs --tail 100 inventory-service
     ```
  3. Mở **Kibana Discover** (index `library-logs-*`) truy vấn chuỗi lỗi liên dịch vụ:

     ```text
     service : "circulation-service" and level : "ERROR"
     ```

     Lấy `correlationId` từ bản ghi lỗi và lọc `correlationId : "<id>"` để xem trọn vẹn điểm đứt gãy.
* **Khôi phục**:

  ```bash
  cd /opt/library-management
  docker compose --env-file .env --env-file .env.release \
    -f infra/docker/docker-compose.base.yml \
    -f infra/docker/docker-compose.prod.yml up -d inventory-service
  ```
* **Xác nhận**: Đợi 15–30 giây kiểm tra `curl -fsS http://localhost:8080/actuator/health`, Prometheus Target chuyển `UP` và Alertmanager gửi thông báo `RESOLVED`.

### Playbook 2: Tăng đột biến lỗi HTTP 5xx hoặc Độ trễ p95 cao

* **Triệu chứng**: Cảnh báo `HighHttp5xxErrorRate` (`> 5%`) hoặc `HighRequestLatencyP95` (`> 1.0s`).
* **Các bước chẩn đoán**:
  1. Mở **Grafana → Service Detail Dashboard**, chọn service đang bị cảnh báo tại biến `$application`.
  2. Kiểm tra lần lượt 3 nhóm biểu đồ:
     * **URI Error Breakdown**: Xác định endpoint nào phát sinh lỗi 5xx.
     * **JVM & HikariCP**: Kiểm tra `jvm_memory_used_bytes` (có tiến sát giới hạn 85% gây GC liên tục không) và `hikaricp_connections_pending` (có nghẽn kết nối DB hoặc lock hàng đợi không).
     * **Kafka Consumer Group Lag**: Kiểm tra `kafka_consumergroup_lag` và các dead-letter topic `*.dlt`.
  3. Tra cứu stack trace chi tiết trên Kibana bằng `service : "<ten-service>" and level : "ERROR"`.
* **Khôi phục**:
  * Nếu lỗi phát sinh ngay sau lần deploy mới nhất → thực hiện **Rollback** theo Mục 4.
  * Nếu nghẽn lock DB do truy vấn treo → kiểm tra `pg_stat_activity` trên PostgreSQL.

### Playbook 3: Lỗi Kết nối PostgreSQL hoặc Đầy Ổ đĩa Server

* **Kiểm tra dung lượng đĩa & Docker**:

  ```bash
  df -h
  docker system df
  ```
* **Giải phóng dung lượng an toàn** (không xóa volume dữ liệu DB):

  ```bash
  docker image prune -a --filter "until=168h" -f
  ```
* **Kiểm tra sức khỏe PostgreSQL & kết nối đang mở**:

  ```bash
  docker exec postgres pg_isready -U postgres
  docker exec postgres psql -U postgres -c "SELECT datname, count(*) FROM pg_stat_activity GROUP BY datname;"
  ```
* **Kiểm tra dung lượng index Elasticsearch** (port `9200` được cô lập trong `library-monitoring-net`):

  ```bash
  docker exec elasticsearch curl -s 'http://localhost:9200/_cat/indices/library-logs-*?v'
  ```

  (Container one-shot `efk-init` tự động tạo ILM policy 7 ngày `library-logs-7d-policy`, index template và Kibana Data View `library-logs-*` ngay khi cụm `logging` khởi chạy.)

### Playbook 4: Triển khai Nhầm Phiên bản Lỗi (Faulty Release)

1. Xác nhận lỗi qua `smoke-test.sh` hoặc biểu đồ lỗi tăng vọt ngay sau thời điểm deploy trên Grafana.
2. Kích hoạt ngay `rollback.sh` (tự động hoặc qua workflow `rollback.yml`).
3. Thu thập bằng chứng (log Kibana theo `correlationId`, test/scan artifact trên GitHub Actions).
4. Tạo nhánh `fix/<mo-ta-loi>`, bổ sung unit/integration test tái hiện đúng lỗi đó, mở PR và chỉ phát hành lại khi CI pass toàn bộ.

---

## 6. Bảo trì Định kỳ & Sao lưu Dữ liệu

### 6.1. Sao lưu và Khôi phục PostgreSQL

```bash
# Sao lưu toàn bộ 6 database ra file nén có gắn ngày giờ
mkdir -p /opt/library-management/backups
docker exec postgres pg_dumpall -U postgres | gzip > /opt/library-management/backups/pg_backup_$(date +%Y%m%d_%H%M%S).sql.gz

# Khôi phục từ file backup khi cần
gunzip -c /opt/library-management/backups/pg_backup_<timestamp>.sql.gz | docker exec -i postgres psql -U postgres
```

### 6.2. Lịch bảo trì khuyến nghị

* **Hàng tuần**: Kiểm tra báo cáo Trivy trong GitHub Actions; rà soát cảnh báo giả (false positives) trên Alertmanager; dọn image cũ trên server bằng `docker image prune`.
* **Hàng tháng**: Diễn tập thử quy trình `rollback.sh` và kiểm thử khôi phục file backup PostgreSQL trên môi trường staging/local; rà soát hạn dùng của GHCR token và SSH deploy key.

---

## 7. Bảng Tra cứu Nhanh Các Lệnh Vận hành

| Mục đích | Lệnh thực thi |
| :--- | :--- |
| Xem trạng thái toàn bộ container ứng dụng | `docker compose -f infra/docker/docker-compose.base.yml ps` |
| Xem mức dùng CPU/RAM thời gian thực | `docker stats --no-stream` |
| Xem log JSON trực tiếp của 1 service | `docker logs -f --tail 50 circulation-service` |
| Chạy kiểm thử sau deploy | `/opt/library-management/infra/scripts/smoke-test.sh` |
| Mô phỏng sự cố service ngừng hoạt động | `/opt/library-management/infra/scripts/simulate-incident.sh stop inventory-service` |
| Rollback nhanh về phiên bản trước | `/opt/library-management/infra/scripts/rollback.sh` |
| Kiểm tra Prometheus đang scrape đúng targets | `curl -s http://localhost:9090/api/v1/targets \| jq '.data.activeTargets[] \| {job: .labels.job, instance: .labels.instance, health: .health}'` |
| Truy vấn nhanh log theo Correlation ID trên Kibana | `correlationId : "<UUID>"` |