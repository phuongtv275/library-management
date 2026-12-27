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
└── infra/                  # Đồng bộ tự động từ thư mục infra/ trong GitHub repo
    ├── docker/
    ├── monitoring/
    ├── logging/
    └── scripts/
```

### 1.3. Danh sách Secrets & Biến môi trường

| Nơi lưu trữ | Tên biến / Secret | Mục đích |
| :--- | :--- | :--- |
| GitHub Actions Secrets | `SERVER_HOST` | Địa chỉ IP hoặc domain của Linux Server |
| GitHub Actions Secrets | `SERVER_USER` | User Linux dùng để deploy (khuyến nghị `deploy`, không dùng `root`) |
| GitHub Actions Secrets | `SERVER_SSH_KEY` | Private SSH key tương ứng với `authorized_keys` của user `deploy` |
| GitHub Actions Secrets | `GHCR_READ_TOKEN` | Token chỉ đọc (`read:packages`) dùng khi kéo image trên server (nếu repo private) |
| Server `.env` (`chmod 600`) | `POSTGRES_PASSWORD`, `CATALOG_DB_PASS`, ... | Mật khẩu PostgreSQL và 6 user DB độc lập |
| Server `.env` (`chmod 600`) | `CLUSTER_ID`, `KAFKA_HEAP_OPTS` | Cấu hình cụm Apache Kafka KRaft và giới hạn JVM heap |
| Server `.env` (`chmod 600`) | `GRAFANA_ADMIN_USER`, `GRAFANA_ADMIN_PASSWORD` | Tài khoản quản trị Grafana |
| Server `.env` (`chmod 600`) | `ALERTMANAGER_WEBHOOK_URL` | Webhook Discord/Telegram/Slack nhận cảnh báo từ Alertmanager |

---

## 2. Thiết lập Linux Server từ Đầu (Day-0 Provisioning)

Thực hiện một lần duy nhất khi chuẩn bị máy chủ Linux mới:

### Bước 1: Tạo user `deploy` và cài Docker

```bash
# Tạo user deploy và cấp quyền docker
sudo adduser --disabled-password --gecos "" deploy
sudo usermod -aG docker deploy

# Cài đặt công cụ hỗ trợ smoke test và đồng bộ file
sudo apt-get update && sudo apt-get install -y curl jq rsync
```

### Bước 2: Cấu hình nhân Linux cho Elasticsearch (Bắt buộc)

Elasticsearch yêu cầu `vm.max_map_count` tối thiểu `262144`; nếu thiếu container Elasticsearch sẽ tự thoát ngay khi khởi động:

```bash
sudo sysctl -w vm.max_map_count=262144
echo "vm.max_map_count=262144" | sudo tee -a /etc/sysctl.conf
```

### Bước 3: Thiết lập tường lửa (UFW)

Chỉ mở các cổng thực sự cần thiết qua Nginx reverse proxy cài trực tiếp trên host Ubuntu (`80/443`, `22`); tuyệt đối không mở `5432` (PostgreSQL), `9092` (Kafka), `9200` (Elasticsearch) hay `8081–8086` ra Internet. Trong `docker-compose.prod.yml`, các cổng `8080`, `3000`, `5601` chỉ bind vào `127.0.0.1` để Nginx host proxy vào:

```bash
sudo ufw allow 22/tcp       # SSH
sudo ufw allow 8080/tcp     # API Gateway (hoặc 80/443 nếu đi qua Nginx)
sudo ufw allow 3000/tcp     # Grafana (khuyến nghị giới hạn IP khi lên production)
sudo ufw allow 5601/tcp     # Kibana (khuyến nghị giới hạn IP khi lên production)
sudo ufw enable
sudo ufw status
```

### Bước 4: Chuẩn bị thư mục, SSH Key và đăng nhập GHCR

```bash
sudo mkdir -p /opt/library-management
sudo chown -R deploy:deploy /opt/library-management

# Chuyển sang user deploy
sudo su - deploy
mkdir -p ~/.ssh && chmod 700 ~/.ssh
# Dán Public Key vào ~/.ssh/authorized_keys rồi đặt chmod 600 ~/.ssh/authorized_keys

# Tạo file .env từ .env.example và điền giá trị thật
chmod 600 /opt/library-management/.env

# Đăng nhập GHCR (nếu image ở chế độ private)
echo "<GHCR_READ_TOKEN>" | docker login ghcr.io -u <GITHUB_USERNAME> --password-stdin
```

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

* **Triển khai tự động (Staging — Mặc định)**: Khi Pull Request được merge vào `develop` và CI pass, `.github/workflows/cd-deploy.yml` sẽ tự động đẩy image gắn tag `sha-<7chars>` lên GHCR, đồng bộ thư mục `infra/` sang `/opt/library-management/infra/` và gọi `deploy.sh` (nhánh `main` tạm thời chỉ chạy CI). Repo đang ở chế độ **Public** nên server không cần `GHCR_READ_TOKEN`.
* **Triển khai thủ công một phiên bản cụ thể trên Server**:

```bash
cd /opt/library-management
./infra/scripts/deploy.sh sha-a1b2c3d
```

### 3.3. Kiểm chứng sau Triển khai (Post-Deploy Verification)

Script `infra/scripts/smoke-test.sh` tự động chạy ngay sau bước `docker compose up -d` và kiểm tra:

1. Endpoint `/actuator/health/readiness` của `api-gateway` và toàn bộ 6 microservices trả về HTTP `200` với `"status": "UP"` (chờ tối đa 90 giây).
2. Gửi request kiểm thử thực qua Gateway (`GET http://localhost:8080/api/v1/books`) kèm header `X-Correlation-Id: smoke-<IMAGE_TAG>`, kiểm tra HTTP `200` và xác nhận response trả về đúng `X-Correlation-Id`.
3. Kiểm tra Prometheus targets (`http://localhost:9090/api/v1/targets`) không có target ứng dụng nào ở trạng thái `down`.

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
* **Kiểm tra dung lượng index Elasticsearch**:

  ```bash
  curl -s http://localhost:9200/_cat/indices/library-logs-*?v
  ```

  (Nếu chưa kích hoạt ILM 7 ngày, có thể xóa thủ công các index cũ quá hạn để khôi phục ngay dung lượng đĩa).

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