# Tài Liệu Kiến Trúc Hệ Thống — 05_Library_Management

Tài liệu này mô tả chi tiết kiến trúc tổng thể của hệ thống **Quản lý Thư viện (05_Library_Management)** theo mô hình Microservices kết hợp quy trình DevOps khép kín (CI/CD, Monitoring, Centralized Logging và Resilience).

---

## 1. Tổng quan & Nguyên tắc Thiết kế Kiến trúc

Hệ thống giải quyết trọn vẹn vòng đời nghiệp vụ thư viện: quản lý đầu sách, bản sao vật lý, độc giả, quy trình mượn/trả/gia hạn, tính phí phạt quá hạn và gửi thông báo tự động.

### 1.1. Các nguyên tắc kiến trúc cốt lõi

* **Database-per-Service**: Mỗi microservice sở hữu hoàn toàn database/schema riêng trên PostgreSQL; tuyệt đối không truy vấn trực tiếp vào bảng nội bộ của service khác.
* **Giao tiếp lai (Hybrid Communication)**:
  * **Đồng bộ (REST/HTTP)** cho các thao tác cần phản hồi tức thì và tính nhất quán chặt (ví dụ: kiểm tra thẻ độc giả, giữ bản sao khi tạo phiếu mượn).
  * **Bất đồng bộ (Apache Kafka)** cho các sự kiện hậu xử lý nhằm giảm coupling và tăng khả năng chịu lỗi (ví dụ: tính phí phạt khi trả sách, gửi thông báo nhắc hạn).
* **Observability-by-Design**: Mọi service bắt buộc phơi bày `/actuator/health`, `/actuator/prometheus` và xuất log JSON có `timestamp`, `service`, `level`, `correlationId`.
* **Immutable Artifacts & Automated Verification**: Mọi bản phát hành đều dùng Docker image gắn tag bất biến theo commit SHA trên GHCR; không triển khai nếu chưa qua CI và tự động rollback nếu kiểm tra sau deploy thất bại.
* **Zero-Secret in Git**: Tách biệt hoàn toàn cấu hình khỏi mã nguồn; mật khẩu, khóa SSH và token chỉ được tiêm qua GitHub Secrets và biến môi trường trên Linux Server.

### 1.2. Các Quyết định Kiến trúc Chính (ADR Tóm tắt)

| Hạng mục | Lựa chọn | Lý do kỹ thuật |
| :--- | :--- | :--- |
| Tổ chức mã nguồn | **Monorepo** (Gradle multi-project) | Dễ dùng chung `libs/common-observability`, đồng bộ cấu hình `infra/` và vẫn tối ưu CI nhờ path-based filtering |
| API Gateway | **Spring Cloud Gateway** | Tích hợp trực tiếp với hệ sinh thái Java 21 / Spring Boot, dễ viết Global Filter sinh `X-Correlation-Id`, Rate Limit và xuất metrics Actuator |
| Message Broker | **Apache Kafka (KRaft mode)** | Không cần ZooKeeper, hỗ trợ event streaming bền vững, replay offset, consumer group lag và xuất metrics qua `kafka-exporter` (`9308`) |
| Log Shipper | **Fluent Bit** | Tiêu tốn ít RAM/CPU hơn nhiều so với Fluentd/Logstash, phù hợp chạy cùng cụm 14+ container trên một Linux Server |
| CSDL | **PostgreSQL 16** (tách DB/User theo service) | Hỗ trợ mạnh transaction ACID và row-level locking (`SELECT ... FOR UPDATE`) để chống mượn vượt bản sao |

---

## 2. Kiến trúc Tổng thể Hệ thống (System & Deployment View)

### 2.1. Sơ đồ Kiến trúc Tổng thể

```mermaid
flowchart TB
    subgraph Edge["Tầng Truy cập & CI/CD"]
        User["Client / Web / Postman"]
        GHA["GitHub Actions (CI/CD)"]
        GHCR["GitHub Container Registry (GHCR)"]
        GHA -->|"Push Immutable Image"| GHCR
    end

    subgraph Server["Linux Server (Docker Compose)"]
        subgraph FrontNet["frontend-net"]
            GW["API Gateway (8080)"]
            GRAF["Grafana (3000)"]
            KIB["Kibana (5601)"]
        end

        subgraph BackNet["backend-net (Cô lập nội bộ)"]
            CAT["Catalog Service (8081)"]
            MEM["Member Service (8082)"]
            CIR["Circulation Service (8083)"]
            INV["Inventory Service (8084)"]
            FIN["Fine Service (8085)"]
            NOT["Notification Service (8086)"]
            MQ["Apache Kafka KRaft (9092)"]
            PG["PostgreSQL 16 (6 DB riêng)"]
        end

        subgraph MonNet["monitoring-net"]
            PROM["Prometheus (9090)"]
            AM["Alertmanager (9093)"]
            EXP["Exporters (cAdvisor, Postgres, Node)"]
            FB["Fluent Bit (24224)"]
            ES["Elasticsearch (9200)"]
        end
    end

    User -->|"HTTP/HTTPS"| GW
    GHCR -->|"Pull Image & Deploy"| Server

    GW --> CAT
    GW --> MEM
    GW --> CIR
    GW --> INV
    GW --> FIN
    GW --> NOT

    CIR -->|"REST Sync"| MEM
    CIR -->|"REST Sync"| INV
    CIR -->|"Publish Events"| MQ
    MQ -->|"Consume Events"| FIN
    MQ -->|"Consume Events"| NOT

    CAT --> PG
    MEM --> PG
    CIR --> PG
    INV --> PG
    FIN --> PG
    NOT --> PG

    PROM -.->|"Scrape /actuator/prometheus"| BackNet
    PROM -.->|"Scrape Gateway"| GW
    PROM -.->|"Scrape Infra"| EXP
    PROM --> AM
    GRAF --> PROM

    BackNet -.->|"JSON stdout (fluentd driver)"| FB
    GW -.->|"JSON stdout (fluentd driver)"| FB
    FB --> ES
    KIB --> ES
```

### 2.2. Phân tách Mạng & Quy hoạch Tài nguyên trên Linux Server

Để đảm bảo an toàn và vận hành ổn định trên một máy chủ Linux cấu hình tiêu chuẩn (khuyến nghị **4 vCPU / 8 GB RAM / 40 GB SSD**):

* **`frontend-net`**: Mạng duy nhất mở port ra ngoài cho `api-gateway` (`8080`), `grafana` (`3000`), `kibana` (`5601`) (trên production có thể đặt sau Nginx reverse proxy + TLS/Basic Auth cho Grafana/Kibana).
* **`backend-net`**: Mạng nội bộ `internal: true` chứa toàn bộ 6 microservices, `postgres`, `kafka`. Không mở trực tiếp port DB hay service nội bộ ra Internet.
* **`monitoring-net`**: Mạng thu thập metrics và logs nối Prometheus, Alertmanager, Fluent Bit, Elasticsearch, Exporters với các container ứng dụng.

| Nhóm Container | Số lượng | Giới hạn RAM đề xuất | Giới hạn CPU đề xuất | Volume bền vững |
| :--- | :--- | :--- | :--- | :--- |
| API Gateway + 6 Microservices | 7 | 384 MB / service (\~2.7 GB) | 0.5 CPU / service | Không (Stateless) |
| PostgreSQL 16 | 1 | 512 MB | 1.0 CPU | `pg_data` |
| Apache Kafka 3.9 (KRaft) | 1 | 512 MB | 0.7 CPU | `kafka_data` |
| Prometheus + Alertmanager + Grafana | 3 | 640 MB tổng | 0.7 CPU tổng | `prom_data`, `grafana_data` |
| Elasticsearch + Kibana + Fluent Bit | 3 | 1.5 GB tổng (ES Heap 512 MB) | 1.2 CPU tổng | `es_data` |

---

## 3. Kiến trúc Back-end & Phân rã Microservices

### 3.1. Phân định Trách nhiệm & Sở hữu Dữ liệu

| Service | Trách nhiệm nghiệp vụ | Database riêng | Bảng / Thực thể chính |
| :--- | :--- | :--- | :--- |
| **API Gateway** | Định tuyến `/api/v1/**`, tạo `X-Correlation-Id`, rate limiting, CORS | Không | Stateless |
| **Catalog Service** | Quản lý đầu sách, tác giả, thể loại, tìm kiếm theo từ khóa/ISBN | `catalog_db` | `books`, `authors`, `categories`, `book_authors` |
| **Member Service** | Quản lý độc giả, trạng thái thẻ (`ACTIVE`, `SUSPENDED`, `EXPIRED`), hạn mức mượn | `member_db` | `members`, `membership_cards` |
| **Circulation Service** | Điều phối mượn, trả, gia hạn; lưu nguồn chân lý duy nhất về hạn trả (`due_date`) | `circulation_db` | `loans`, `loan_extensions`, `idempotency_keys` |
| **Inventory Service** | Quản lý từng bản sao vật lý, trạng thái tồn kho, khóa chống cấp trùng | `inventory_db` | `book_copies` (`version`, `status`, `copy_code`) |
| **Fine Service** | Lắng nghe sự kiện trả sách quá hạn, tính phí phạt mô phỏng, ghi nhận trạng thái thanh toán | `fine_db` | `fines`, `fine_policies`, `processed_events` |
| **Notification Service** | Gửi/lưu lịch sử thông báo sắp đến hạn, quá hạn và phát sinh phí phạt | `notification_db` | `notifications`, `processed_events` |

### 3.2. Cấu trúc Nội bộ Chuẩn của một Microservice

Tất cả 6 microservices tuân thủ cùng một kiến trúc phân tầng sạch (Layered Architecture) viết bằng **Java 21 + Spring Boot 3.x + Gradle**, phụ thuộc vào module nội bộ `libs/common-observability`:

* **`api/` (Controller & DTO)**: Tiếp nhận HTTP request, kiểm tra dữ liệu đầu vào (`jakarta.validation`), ánh xạ DTO (không trả thẳng Entity ra ngoài).
* **`service/` (Domain Logic)**: Chứa toàn bộ nghiệp vụ, quản lý ranh giới `@Transactional`, ghi custom Micrometer metrics.
* **`repository/` (Data Access)**: Spring Data JPA + Flyway/Liquibase migration để quản lý schema tự động theo phiên bản.
* **`client/` (Sync Outbound)**: `RestClient` tích hợp `CorrelationIdInterceptor` và **Resilience4j** (Timeout, Retry có giới hạn, Circuit Breaker).
* **`messaging/` (Async Integration)**: Kafka Producer/Consumer tự động gắn và đọc `X-Correlation-Id` từ Kafka record header.
* **`libs/common-observability`**: Cung cấp sẵn `CorrelationIdFilter`, `GlobalExceptionHandler` (trả chuẩn RFC 7807 `ProblemDetail`), và `SensitiveDataMasker`.

### 3.3. Luồng Nghiệp vụ Chính

#### Luồng 1: Mượn sách (Đồng bộ + Khóa bản sao + Idempotency)

```mermaid
sequenceDiagram
    autonumber
    participant C as "Client"
    participant GW as "API Gateway"
    participant CIR as "Circulation Service"
    participant MEM as "Member Service"
    participant INV as "Inventory Service"

    C->>GW: "POST /api/v1/loans (Idempotency-Key)"
    GW->>GW: "Sinh X-Correlation-Id nếu chưa có"
    GW->>CIR: "Chuyển tiếp kèm X-Correlation-Id"
    CIR->>CIR: "Kiểm tra Idempotency-Key (trả kết quả cũ nếu trùng)"
    CIR->>MEM: "GET /internal/members/{id}/eligibility (Timeout 2s, Retry <= 2)"
    MEM-->>CIR: "200 OK (Thẻ ACTIVE, chưa vượt hạn mức)"
    CIR->>INV: "POST /internal/copies/reserve (Pessimistic Lock FOR UPDATE)"
    alt "Còn bản sao AVAILABLE"
        INV-->>CIR: "200 OK (copyId đã chuyển sang BORROWED)"
        CIR->>CIR: "Lưu phiếu mượn (dueDate = now + 14d), tăng metric loans_created"
        CIR-->>GW: "201 Created"
        GW-->>C: "201 Created + X-Correlation-Id"
    else "Hết bản sao hoặc xung đột"
        INV-->>CIR: "409 Conflict (OUT_OF_STOCK)"
        CIR-->>GW: "409 Conflict"
        GW-->>C: "409 Conflict + X-Correlation-Id"
    end
```

#### Luồng 2: Trả sách, Tính phí phạt & Thông báo (Bất đồng bộ qua Apache Kafka)

```mermaid
sequenceDiagram
    autonumber
    participant C as "Client"
    participant GW as "API Gateway"
    participant CIR as "Circulation Service"
    participant INV as "Inventory Service"
    participant MQ as "Kafka (library.loan.returned)"
    participant FIN as "Fine Service"
    participant NOT as "Notification Service"

    C->>GW: "POST /api/v1/loans/{loanId}/return"
    GW->>CIR: "Chuyển tiếp kèm X-Correlation-Id"
    CIR->>CIR: "Cập nhật status=RETURNED, ghi nhận returnedAt"
    CIR->>INV: "POST /internal/copies/{copyId}/release (Chuyển về AVAILABLE)"
    INV-->>CIR: "200 OK"
    CIR->>MQ: "Publish LoanReturnedEvent (eventId, loanId, dueDate, returnedAt, correlationId)"
    CIR-->>GW: "200 OK"
    GW-->>C: "200 OK + X-Correlation-Id"

    MQ-->>FIN: "Consume loan.returned (nạp correlationId vào MDC)"
    FIN->>FIN: "Kiểm tra processed_events (Idempotency)"
    alt "returnedAt > dueDate"
        FIN->>FIN: "Tính phí phạt mô phỏng & lưu fine_db"
        FIN->>MQ: "Publish FineCreatedEvent (kèm correlationId)"
    end

    MQ-->>NOT: "Consume fine.created / loan.due_soon"
    NOT->>NOT: "Lưu thông báo & ghi log gửi thông báo thành công"
```

### 3.4. Thiết kế Messaging Topology (Apache Kafka) & Độ tin cậy

* **Chế độ vận hành**: Apache Kafka 3.9 **KRaft mode** (không cần ZooKeeper), tắt `auto.create.topics.enable`.
* **Dead Letter Topic (DLT)**: Các topic `*.dlt` nhận toàn bộ message lỗi sau khi consumer thử lại tối đa 3 lần (tránh vòng lặp vô hạn).

| Topic | Producer | Consumer Group | Mục đích & Chống xử lý trùng |
| :--- | :--- | :--- | :--- |
| `library.loan.returned` | Circulation Service | `fine-service` | Tính phí phạt nếu quá hạn; kiểm tra `event_id` trong `processed_events` |
| `library.loan.due-soon` | Circulation Service (Scheduler) | `notification-service` | Nhắc độc giả trước hạn trả 2 ngày |
| `library.loan.overdue` | Circulation Service (Scheduler) | `notification-service` | Thông báo quá hạn trả sách |
| `library.fine.created` | Fine Service | `notification-service` | Thông báo số tiền phạt phát sinh |

* **Bảo vệ toàn vẹn nghiệp vụ (Chống 3 rủi ro lõi)**:
  1. **Chống mượn vượt số bản sao & cấp trùng 1 bản sao**: Bảng `book_copies` sử dụng `SELECT ... FOR UPDATE` trong transaction tại Inventory Service kết hợp cột `@Version` (Optimistic Lock) và chỉ mục duy nhất (partial unique index) ở Circulation Service cho `(copy_id) WHERE status = 'ACTIVE'`.
  2. **Chống tính phí phạt sai khi gia hạn/trả sách**: Gia hạn cập nhật trực tiếp `due_date` tại Circulation Service; Fine Service không tự tính hạn trả mà chỉ đọc `dueDate` và `returnedAt` trong sự kiện `LoanReturnedEvent` do Circulation phát ra.
  3. **Timeout, Retry & Idempotency**: Cấu hình Resilience4j `connectTimeout=2s`, `readTimeout=3s`, `maxAttempts=3` (chỉ retry lỗi mạng/5xx, không retry 4xx), kết hợp header `Idempotency-Key` ở API tạo phiếu mượn.

---

## 4. Kiến trúc Quy trình CI/CD & Phát hành

### 4.1. Luồng CI/CD & Tự động Rollback

```mermaid
flowchart LR
    Dev["Feature Branch & PR"] --> Filter["Path Filter"]
    Filter --> Build["Gradle Build + Checkstyle"]
    Build --> Test["Unit Test + Testcontainers Integration Test"]
    Test --> Art["Upload JUnit & JaCoCo Artifacts"]
    Test --> Img["Docker Buildx (Multi-stage, Non-root)"]
    Img --> Trivy["Trivy Vulnerability Scan (Gate CRITICAL)"]

    Trivy -->|"PR Merged to main"| Push["Tag sha-7chars & Push GHCR"]
    Push --> SSH["SSH Linux Server: Backup CURRENT_TAG"]
    SSH --> Up["docker compose pull && up -d"]
    Up --> Smoke["Chạy smoke-test.sh (Health + API)"]
    Smoke -->|"PASS"| OK["Release Hoàn tất"]
    Smoke -->|"FAIL"| RB["Auto-Rollback về PREVIOUS_TAG"]
```

### 4.2. Thiết kế CI Pipeline (`.github/workflows/ci.yml`)

* **Kích hoạt**: Chạy tự động trên mọi `pull_request` và `push` vào `main`. Nhánh `main` bật **Branch Protection** bắt buộc CI pass mới cho merge.
* **Tối ưu thời gian chạy**: Dùng `dorny/paths-filter` xác định service thay đổi để chạy matrix song song; nếu sửa `libs/common-observability` hoặc `build.gradle`, tự động kiểm tra toàn bộ 7 service.
* **Kiểm soát chất lượng & Bảo mật**:
  * `./gradlew :services:<svc>:check` chạy đồng thời Checkstyle, JUnit 5 Unit Test và Integration Test (Testcontainers).
  * Lưu trữ báo cáo kiểm thử (`build/reports/tests/`, `build/reports/jacoco/`) làm GitHub Actions Artifacts ở mọi lần chạy (`if: always()`).
  * Quét image cục bộ bằng **Trivy** (`severity: CRITICAL`, `exit-code: '1'`, `ignore-unfixed: true`) để chặn image chứa lỗ hổng nghiêm trọng trước khi merge.

### 4.3. Thiết kế CD Pipeline (`.github/workflows/cd-deploy.yml`) & Rollback

* **Gắn tag bất biến**: Mọi image đẩy lên `ghcr.io/<owner>/library-<service>` đều mang tag `sha-<7-ký-tự-commit>` (và tag `vX.Y.Z` khi tạo release). Tuyệt đối không dùng `latest` làm phiên bản triển khai duy nhất.
* **Triển khai an toàn trên Linux Server**:
  * GitHub Actions kết nối qua SSH bằng deploy key lưu trong GitHub Secrets (`SERVER_SSH_KEY`, `SERVER_HOST`, `SERVER_USER`).
  * Script `infra/scripts/deploy.sh` lưu lại tag đang chạy vào `.previous_tag` (và ghi nhật ký `.deploy_history`), cập nhật `.env.release`, kéo image mới từ GHCR và chạy `docker compose up -d --remove-orphans`.
* **Kiểm tra sau triển khai (Post-deploy Verification)**:
  * `infra/scripts/smoke-test.sh` kiểm tra lặp (tối đa 90s) endpoint `/actuator/health/readiness` của Gateway và các service, sau đó gửi request kiểm thử thực qua Gateway (gắn `X-Correlation-Id: smoke-<tag>`).
* **Cơ chế Rollback 2 lớp**:
  * **Tự động**: Nếu `smoke-test.sh` thất bại, `deploy.sh` tự động gọi `rollback.sh` kéo lại `.previous_tag`, khởi động lại container cũ và trả mã lỗi cho GitHub Actions.
  * **Thủ công (`.github/workflows/rollback.yml`)**: Cho phép chọn trực tiếp bất kỳ `target_tag` ổn định nào qua `workflow_dispatch` để quay ngược tức thì khi phát hiện lỗi nghiệp vụ sau khi release.

---

## 5. Kiến trúc Monitoring & Alerting (Prometheus + Grafana + Alertmanager)

### 5.1. Kiến trúc Thu thập Metrics Thực

```mermaid
flowchart LR
    Apps["7 Spring Boot Services (/actuator/prometheus)"] --> PROM["Prometheus (Scrape 15s)"]
    PGExp["postgres_exporter (9187)"] --> PROM
    MQProm["Kafka Exporter (9308)"] --> PROM
    CAdv["cAdvisor (8080) & Node Exporter (9100)"] --> PROM

    PROM -->|"PromQL"| GRAF["Grafana (Provisioned Dashboards)"]
    PROM -->|"Alert Rules Evaluation"| AM["Alertmanager (9093)"]
    AM -->|"Webhook / Email / Discord"| Ops["Kênh cảnh báo vận hành"]
```

### 5.2. Danh mục Chỉ số Theo dõi (4 Lớp Metrics)

1. **Application RED Metrics (Micrometer/Actuator)**:
   * **Rate**: `http_server_requests_seconds_count` theo `application`, `uri`, `method`.
   * **Errors**: Tỷ lệ HTTP `4xx` và `5xx`.
   * **Duration**: Độ trễ phân vị `p50`, `p95`, `p99` tính từ histogram `http_server_requests_seconds_bucket`.
2. **Runtime & Database Pool Metrics**:
   * JVM Heap Used/Max (`jvm_memory_used_bytes`), GC Pause (`jvm_gc_pause_seconds`), Live Threads (`jvm_threads_live_threads`), HikariCP Active/Pending Connections (`hikaricp_connections_active`).
3. **Custom Business Metrics** (phản ánh trực tiếp lưu lượng thực):
   * `library_loans_created_total`, `library_loans_returned_total`, `library_inventory_reserve_conflicts_total`, `library_fines_calculated_total`.
4. **Infrastructure & Middleware Metrics**:
   * Container CPU/RAM (`container_cpu_usage_seconds_total`, `container_memory_working_set_bytes`), Kafka Consumer Group Lag (`kafka_consumergroup_lag`), PostgreSQL Active Connections & Deadlocks.

### 5.3. Dashboard Provisioning & Cảnh báo (Alerting)

* Toàn bộ Datasource và 2 Dashboard (**System Overview** & **Service Detail** có biến lọc `$application`) được lưu dạng JSON trong `infra/monitoring/grafana/provisioning/` và tự động nạp khi khởi chạy container.
* **4 Quy tắc cảnh báo cốt lõi** trong `alert_rules.yml`:
  * `ServiceDown` (`critical`): `up{job="library-microservices"} == 0` duy trì trong `30s`.
  * `HighHttp5xxErrorRate` (`warning`): Tỷ lệ 5xx vượt `5%` trong `1m`.
  * `HighRequestLatencyP95` (`warning`): Độ trễ `p95 > 1.0s` trong `2m`.
  * `HighJvmHeapUsage` (`warning`): JVM Heap sử dụng `> 85%` trong `3m`.

---

## 6. Kiến trúc Centralized Logging & Truy vết Correlation ID (EFK)

### 6.1. Luồng Thu thập & Chuẩn hóa Log

```mermaid
flowchart LR
    App["Spring Boot Services (Logback JSON -> stdout)"] --> Docker["Docker Logging Driver (fluentd)"]
    Docker -->|"TCP 24224"| FB["Fluent Bit (JSON Parser + Enrich)"]
    FB -->|"HTTP Bulk 9200"| ES["Elasticsearch (library-logs-YYYY.MM.DD)"]
    ES -->|"KQL Query"| KIB["Kibana (5601)"]
```

* **Định dạng JSON chuẩn**: Mỗi dòng log xuất ra `stdout` chứa đầy đủ `timestamp` (ISO-8601), `service`, `level`, `correlationId`, `logger`, `message`, và `stack_trace` (khi có lỗi).
* **Truy vết xuyên dịch vụ bằng Correlation ID**:
  * API Gateway sinh hoặc giữ nguyên header `X-Correlation-Id` và trả lại header này trong HTTP response cho client.
  * `CorrelationIdFilter` nạp `correlationId` vào SLF4J `MDC` cho từng request.
  * `RestClient` interceptor tự động đính kèm `X-Correlation-Id` cho mọi lời gọi REST nội bộ; `KafkaCorrelationIdSupport` tự động truyền/đọc `X-Correlation-Id` qua Kafka record header để các thao tác bất đồng bộ tại Fine Service và Notification Service vẫn nối liền chung một chuỗi truy vết.
* **Quản trị lưu trữ & Bảo mật Log**:
  * Elasticsearch thiết lập JVM Heap cố định (`512m`) và chính sách **ILM (Index Lifecycle Management)** tự động xóa index cũ hơn 7 ngày để chống đầy đĩa.
  * `SensitiveDataMasker` che hoàn toàn các trường `password`, `token`, `authorization`, `secret` trước khi log được ghi ra `stdout`.

---

## 7. Kiến trúc Bảo mật & Quản trị Rủi ro

| Lớp bảo vệ | Biện pháp áp dụng trong thiết kế |
| :--- | :--- |
| **Mã nguồn & CI** | Branch Protection trên `main`, Checkstyle, Trivy quét lỗ hổng `CRITICAL` trong image, `.gitignore` chặn `.env` |
| **Container** | Multi-stage Dockerfile với JRE slim, chạy bằng non-root user (`appuser`), có `HEALTHCHECK` và `resources.limits` |
| **Mạng** | Tách `frontend-net`, `backend-net`, `monitoring-net`; không public port PostgreSQL, Kafka (`9092`) và 6 microservices nội bộ |
| **Secrets** | Không hardcode trong `application.yml`; tiêm qua GitHub Secrets (CI/CD) và `/opt/library-management/.env` (`chmod 600`) trên server |
| **Phục hồi sự cố** | Health check readiness/liveness, `restart: unless-stopped`, volume tách biệt cho DB/Broker/Monitoring, auto-rollback và manual rollback theo SHA |