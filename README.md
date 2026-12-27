# 05_Library_Management — DevOps-First Microservices

Hệ thống **Quản lý Thư viện** theo kiến trúc Microservices (**Monorepo**), được xây dựng theo triết lý **DevOps-first**: hoàn thiện trọn vẹn nền tảng CI/CD, Docker Compose module hóa, GHCR immutable releases, Monitoring (Prometheus/Alertmanager/Grafana) và Centralized Logging (Fluent Bit/Elasticsearch/Kibana) trước khi phát triển sâu các tính năng nghiệp vụ.

## Trạng thái bản release hiện tại (DevOps Foundation)

- **Hoàn thành (Giai đoạn 1 → 4)**:
  - Root Gradle Multi-Project (`Gradle 9.9.4`, `Java 21`, `Spring Boot 4.2.1`, `Spring Cloud 2026.0.1`), Checkstyle & JaCoCo.
  - Thư viện dùng chung `libs/common-observability` (`logstash-logback-encoder:9.0` tương thích Jackson 3, hỗ trợ tự động cả **Servlet** và **Reactive**, `SensitiveDataMasker`, RFC 7807 `ProblemDetail`).
  - Walking Skeleton đủ 7 module (`api-gateway` Reactive WebFlux + 6 microservices, giữ nguyên package `org.example.*`), stub `GET /api/v1/books` phục vụ smoke test xuyên Gateway.
  - 7 multi-stage hardened `Dockerfile` (non-root `appuser`, `HEALTHCHECK` readiness), 6 DB PostgreSQL tách biệt, 6 Kafka topics (`library.*` & `*.dlt`), Docker Compose tách `profiles: [monitoring, logging]`, mẫu Nginx reverse proxy trên host Ubuntu.
  - Cụm Observability hoàn chỉnh: Prometheus (12 targets), 4 alert rules (`ServiceDown`, `HighHttp5xxErrorRate`, `HighRequestLatencyP95`, `HighJvmHeapUsage`), Alertmanager webhook template, Grafana provisioned 2 dashboard, Fluent Bit, Elasticsearch 8.17, Kibana 8.17, `efk-init` (ILM 7 ngày + Data View `library-logs-*`).
  - GitHub Actions CI/CD hoàn chỉnh trên Staging VPS (`ci.yml`, `cd-deploy.yml`, `rollback.yml`), tương thích **Git SHA-256** (`actions/checkout@v6`), Trivy `CRITICAL` gate (`v0.36.0`), `deploy.sh` tự động deploy observability profiles + auto-rollback khi smoke test thất bại, script Day-0 VPS `infra/vps/initial-script.sh`.
- **Bước tiếp theo**: Chốt đặc tả nghiệp vụ và triển khai các tính năng cốt lõi (`catalog`, `member`, `inventory`, `circulation`, `fine`, `notification`).

---

## Tech Stack & Phiên bản

| Lớp | Công nghệ |
| :--- | :--- |
| **Backend & Build** | Java 21, Spring Boot `4.2.1`, Spring Cloud `2026.0.1` (Gateway WebFlux), Gradle `9.9.4` Multi-Project, Checkstyle `10.21.4`, JaCoCo |
| **Observability Lib** | `logstash-logback-encoder:9.0` (Jackson 3), Spring Boot Actuator, Micrometer Prometheus Registry |
| **Data & Messaging** | PostgreSQL `16-alpine` (6 DB/user tách biệt), Apache Kafka `3.9.0` (KRaft mode, `auto.create.topics=false`) |
| **Monitoring & Alerting** | Prometheus `v2.55.1`, Alertmanager `v0.27.0`, Grafana `11.4.0`, `postgres-exporter`, `kafka-exporter`, `cadvisor`, `node-exporter` |
| **Centralized Logging** | Fluent Bit `3.2`, Elasticsearch `8.17.0` (`ES_JAVA_OPTS=-Xms512m -Xmx512m`, ILM 7 ngày), Kibana `8.17.0` |
| **Reverse Proxy & Infra** | Docker Engine + Compose v2, Nginx trực tiếp trên Ubuntu host, Certbot |
| **CI/CD & Registry** | GitHub Actions (`checkout@v6`, `dorny/paths-filter@v3`, `trivy-action@v0.36.0`), GHCR public (`sha-<7chars>`) |

---

## Bản đồ Service & Cấu trúc Monorepo

| Module | Port | Database | Ghi chú hiện tại |
| :--- | :---: | :--- | :--- |
| `services/api-gateway` | `8080` | — | Reactive WebFlux Gateway, chặn `/internal/**`, tự sinh/forward `X-Correlation-Id` |
| `services/catalog-service` | `8081` | `catalog_db` | Có stub `GET /api/v1/books` (`200 []`) phục vụ smoke test |
| `services/member-service` | `8082` | `member_db` | Walking skeleton + Actuator + JSON log |
| `services/circulation-service` | `8083` | `circulation_db` | Walking skeleton + Actuator + JSON log |
| `services/inventory-service` | `8084` | `inventory_db` | Walking skeleton + Actuator + JSON log |
| `services/fine-service` | `8085` | `fine_db` | Walking skeleton + Actuator + JSON log |
| `services/notification-service` | `8086` | `notification_db` | Walking skeleton + Actuator + JSON log |
| `libs/common-observability` | — | — | Auto-config Servlet & Reactive `X-Correlation-Id`, JSON Logback, `SensitiveDataMasker`, RFC 7807 |

```text
library-management/
├── build.gradle / settings.gradle / gradlew     # Root Gradle 9.9.4 Multi-Project
├── config/checkstyle/checkstyle.xml
├── .env.example                                 # Mẫu biến môi trường (KHÔNG commit .env)
├── .github/
│   ├── PULL_REQUEST_TEMPLATE.md
│   └── workflows/{ci.yml,cd-deploy.yml,rollback.yml}
├── libs/common-observability/
├── services/{api-gateway,catalog,member,circulation,inventory,fine,notification}-service/
├── docs/                                        # Kiến trúc, API spec, Git/CI-CD, Runbook, Demo
└── infra/
    ├── docker/                                  # base, local, prod, observability + postgres/kafka init
    ├── nginx/library-management.conf            # Reverse proxy mẫu cho Nginx trên Ubuntu host
    ├── monitoring/                              # Prometheus, alert rules, Alertmanager, Grafana provisioning
    ├── logging/                                 # Fluent Bit, Elasticsearch ILM + Kibana Data View init
    ├── scripts/                                 # deploy.sh, smoke-test.sh, rollback.sh, simulate-incident.sh
    └── vps/initial-script.sh                    # Khởi tạo Day-0 cho Ubuntu VPS (chạy bằng root)
```

---

## Khởi chạy nhanh trên máy Local

### 1. Chạy Checkstyle, Unit Tests & JaCoCo
```bash
./gradlew check --no-daemon
```

### 2. Chạy cụm ứng dụng + Observability bằng Docker Compose
```bash
# Tạo file .env từ mẫu (chỉ làm 1 lần)
cp -n .env.example .env

# Khởi chạy cụm ứng dụng (7 services + PostgreSQL 16 + Kafka KRaft)
docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml up -d --build

# Khởi chạy Monitoring & Logging (có thể chọn riêng --profile monitoring hoặc --profile logging)
docker compose --env-file .env \
  -f infra/docker/docker-compose.observability.yml \
  --profile monitoring --profile logging up -d
```

### 3. Kiểm thử nhanh (Metrics + Correlation ID Trace)
```bash
curl -i -H "X-Correlation-Id: quickstart-001" http://localhost:8080/api/v1/books
```

| Dịch vụ | URL Local |
| :--- | :--- |
| API Gateway | http://localhost:8080 |
| Prometheus (Targets / Alerts) | http://localhost:9090 |
| Alertmanager | http://localhost:9093 |
| Grafana (`Library Management`) | http://localhost:3000 |
| Kibana Discover (`library-logs-*`) | http://localhost:5601 |

### 4. Tắt sạch container
```bash
docker compose --env-file .env \
  -f infra/docker/docker-compose.observability.yml \
  --profile monitoring --profile logging down

docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml down
```
*(Thêm `-v` nếu muốn xóa luôn volume dữ liệu.)*

---

## Quy trình CI/CD & Triển khai Staging VPS

- **Chiến lược nhánh**: `feature/*`, `fix/*`, `ops/*` tách từ `develop` → mở PR vào `develop` (Squash & Merge); phát hành `develop` → `main` (Create a merge commit).
- **CI (`ci.yml`)**:
  - Trên `pull_request` (`develop`, `main`): chạy `dorny/paths-filter@v3` (tương thích SHA-256 qua REST API) → `common-lib-check`, `infra-lint`, matrix `build-test-scan` (Checkstyle, Tests, JaCoCo, Docker Buildx, Trivy `CRITICAL`) → job tổng **`ci-gate`**.
  - Trên `push` (`main`) và `workflow_dispatch`: bỏ path-filter để luôn kiểm tra toàn bộ 7 services + `libs/common-observability`.
- **CD Staging (`cd-deploy.yml`)**:
  - Kích hoạt thẳng khi **`push` vào `develop`** (bỏ qua `docs/**` và `**/*.md`, không chạy lại CI trùng lặp).
  - Push đồng bộ cả 7 image bất biến `ghcr.io/phuongtv275/library-<svc>:sha-<7chars>` → `rsync infra/` lên VPS → chạy `deploy.sh` (sao lưu `.previous_tag`, deploy app, `smoke-test.sh`, auto-rollback nếu fail, rồi idempotent `up -d` observability theo `OBSERVABILITY_PROFILES` + reload Prometheus).
- **Rollback thủ công (`rollback.yml`)**: Tab **Actions → Manual Rollback - Staging VPS → Run workflow**, nhập `target_tag` (`sha-<7hex>` hoặc `vX.Y.Z`).
- **Day-0 VPS & GitHub Secrets**:
  - Chạy `bash infra/vps/initial-script.sh` bằng `root` trên VPS Ubuntu 22.04/24.04 (tạo user `phuongtv`, cài Docker/Nginx/Certbot/`rsync`/`jq`, `vm.max_map_count=262144`, Swap `4G`, UFW mở `OpenSSH`, `80/tcp`, `443/tcp`).
  - Khai báo đúng 3 GitHub Secrets: `SERVER_HOST`, `SERVER_USER` (`phuongtv`), `SERVER_SSH_KEY` (repo đang **Public** nên không cần `GHCR_READ_TOKEN`).
  - Truy cập UI nội bộ VPS qua SSH tunnel (hoặc cấu hình `infra/nginx/library-management.conf`):
    ```bash
    ssh -N -L 3000:127.0.0.1:3000 -L 5601:127.0.0.1:5601 -L 9090:127.0.0.1:9090 -L 9093:127.0.0.1:9093 phuongtv@<SERVER_IP>
    ```

---

## Tài liệu chi tiết

| Tài liệu | Nội dung |
| :--- | :--- |
| [docs/architecture.md](docs/architecture.md) | Kiến trúc tổng thể Microservices, mạng, Kafka, Observability & bảo mật |
| [docs/api-spec.md](docs/api-spec.md) | Đặc tả REST API endpoints và Kafka Event Schemas |
| [docs/git-and-cicd-workflow.md](docs/git-and-cicd-workflow.md) | Quy ước nhánh, Conventional Commits, PR và chi tiết pipeline CI/CD |
| [docs/devops-runbook.md](docs/devops-runbook.md) | Hướng dẫn provisioning VPS, vận hành, rollback, xử lý sự cố và sao lưu |
| [docs/demo-checklist.md](docs/demo-checklist.md) | Checklist 6 kịch bản demo bắt buộc |
