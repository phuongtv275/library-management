# Phân Tích Nghiệp Vụ, Thiết Kế DB & Đặc Tả API (MVP — Kafka) — 05_Library_Management

Tài liệu này mô tả phạm vi tính năng **MVP** để triển khai và demo sản phẩm trên hạ tầng DevOps của dự án **05_Library_Management**, cập nhật theo 3 quyết định kỹ thuật hiện tại:

* **Khởi tạo DB bằng Spring SQL Init (giữ nguyên hạ tầng DevOps)**: Không dùng Flyway và không chỉnh sửa `infra/docker/postgres/init-dbs.sh` (hạ tầng đã dựng sẵn chỉ tạo 6 DB rỗng + 6 user) hay `JPA_DDL_AUTO=none` do Docker Compose truyền vào. Thay vào đó, mỗi microservice tự khởi tạo schema và **seed data demo** dạng idempotent (`CREATE TABLE IF NOT EXISTS`, `INSERT ... ON CONFLICT DO NOTHING`) bằng **Spring SQL Init** (`src/main/resources/schema.sql` và `src/main/resources/data.sql`, cấu hình `spring.sql.init.mode: always`).
* **Giao tiếp bất đồng bộ bằng Apache Kafka**: Đồng bộ theo đúng **6 topic đã khởi tạo sẵn** trong `infra/docker/kafka/init-topics.sh` (với `KAFKA_AUTO_CREATE_TOPICS_ENABLE=false`): `library.loan.returned`, `library.loan.returned.dlt`, `library.fine.created`, `library.fine.created.dlt`, `library.loan.due-soon`, `library.loan.overdue`. Truyền `X-Correlation-Id` qua **Kafka Record Headers** và nạp vào SLF4J MDC với key `correlationId`.
* **Chưa triển khai Authentication/Authorization**: Truyền trực tiếp `memberId` qua JSON body hoặc query parameter để tinh gọn tối đa luồng demo MVP.

---

## 1. Phạm vi 5 Tính năng MVP Trọng tâm cho Demo

| \# | Tính năng Demo | Microservices tham gia | Giá trị chứng minh (Nghiệp vụ & DevOps) |
| :--- | :--- | :--- | :--- |
| **1** | Tìm kiếm đầu sách & kiểm tra bản sao khả dụng | Catalog, Inventory | Luồng nghiệp vụ 1; tận dụng seed data sẵn ngay khi bật Docker |
| **2** | Mượn sách có kiểm tra thẻ, khóa bản sao & chống gửi lặp | Circulation, Member, Inventory | REST Sync + Resilience4j Timeout/Retry + `Idempotency-Key` + `SELECT ... FOR UPDATE` chống cấp trùng (`409 Conflict`) |
| **3** | Gia hạn phiếu mượn | Circulation | Khẳng định `circulation-service` là nguồn chân lý duy nhất về `due_date` |
| **4** | Trả sách quá hạn → Tự động tính phạt & ghi nhận thông báo | Circulation → Inventory → **Kafka** → Fine → **Kafka** → Notification | Luồng bất đồng bộ Kafka + Idempotent Consumer + truy vết **1 `X-Correlation-Id` xuyên 5 service trên Kibana** |
| **5** | Tra cứu/thanh toán phạt mô phỏng, xem thông báo & kích hoạt nhắc hạn | Fine, Notification, Circulation | Khép kín vòng đời sản phẩm; có API kích hoạt nhắc hạn tức thì phục vụ buổi bảo vệ |

---

## 2. Thiết kế Schema 6 Database & Seed Data Demo

Mỗi microservice kết nối vào database độc lập trên PostgreSQL (đã được tạo sẵn bởi `infra/docker/postgres/init-dbs.sh`) và tự quản lý `schema.sql` (tạo bảng, index, partial unique index) cùng `data.sql` (seed data idempotent) trong `src/main/resources/` của riêng service đó để đảm bảo nguyên tắc **Database-per-Service** mà không chỉnh sửa hạ tầng DevOps.

### 2.1. Schema từng Database

* **`catalog_db` (`catalog-service`)**:
  * `books(id UUID PK, isbn VARCHAR UNIQUE NOT NULL, title VARCHAR NOT NULL, author VARCHAR NOT NULL, category VARCHAR NOT NULL, published_year INT, created_at TIMESTAMPTZ)`
* **`inventory_db` (`inventory-service`)**:
  * `book_copies(id UUID PK, book_id UUID NOT NULL, copy_code VARCHAR UNIQUE NOT NULL, status VARCHAR NOT NULL, version BIGINT NOT NULL DEFAULT 0, updated_at TIMESTAMPTZ)`
  * Trạng thái hợp lệ: `AVAILABLE`, `BORROWED`, `LOST`.
  * Chỉ mục: `CREATE INDEX idx_book_copies_book_status ON book_copies(book_id, status);`
  * Truy vấn giữ bản sao chống race condition: `SELECT * FROM book_copies WHERE book_id = :bookId AND status = 'AVAILABLE' ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED`
* **`member_db` (`member-service`)**:
  * `members(id UUID PK, member_code VARCHAR UNIQUE NOT NULL, full_name VARCHAR NOT NULL, email VARCHAR UNIQUE NOT NULL, card_status VARCHAR NOT NULL, max_active_loans INT NOT NULL DEFAULT 5, created_at TIMESTAMPTZ)`
  * Trạng thái thẻ hợp lệ: `ACTIVE`, `SUSPENDED`, `EXPIRED`.
* **`circulation_db` (`circulation-service`)**:
  * `loans(id UUID PK, member_id UUID NOT NULL, book_id UUID NOT NULL, copy_id UUID NOT NULL, borrowed_at TIMESTAMPTZ NOT NULL, due_date TIMESTAMPTZ NOT NULL, returned_at TIMESTAMPTZ NULL, renew_count INT NOT NULL DEFAULT 0, status VARCHAR NOT NULL)`
  * Ràng buộc chống 1 bản sao cấp cho 2 độc giả cùng lúc: `CREATE UNIQUE INDEX uq_active_loan_copy ON loans(copy_id) WHERE status = 'ACTIVE';`
  * `idempotency_keys(idempotency_key VARCHAR PK, request_hash VARCHAR NOT NULL, response_status INT NOT NULL, response_body TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL)`
* **`fine_db` (`fine-service`)**:
  * `fines(id UUID PK, loan_id UUID UNIQUE NOT NULL, member_id UUID NOT NULL, overdue_days INT NOT NULL, amount NUMERIC(12,2) NOT NULL, status VARCHAR NOT NULL, created_at TIMESTAMPTZ, paid_at TIMESTAMPTZ NULL)`
  * `processed_events(event_id UUID PK, processed_at TIMESTAMPTZ NOT NULL)` — đảm bảo Kafka consumer xử lý idempotent.
* **`notification_db` (`notification-service`)**:
  * `notifications(id UUID PK, member_id UUID NOT NULL, type VARCHAR NOT NULL, reference_id UUID NOT NULL, message TEXT NOT NULL, status VARCHAR NOT NULL, correlation_id VARCHAR, created_at TIMESTAMPTZ)`
  * `processed_events(event_id UUID PK, processed_at TIMESTAMPTZ NOT NULL)`.

### 2.2. Dữ liệu Mẫu Cố định (Seed Data trong `data.sql` từng service)

Cố định sẵn các UUID sau trong `src/main/resources/data.sql` của từng service sở hữu dữ liệu (dùng `INSERT ... ON CONFLICT DO NOTHING`) để bật hệ thống lên là demo được ngay mà không cần nhập tay:

| Thực thể | Service sở hữu (DB) | ID cố định | Thông tin mẫu | Mục đích trong buổi Demo |
| :--- | :--- | :--- | :--- | :--- |
| Book 1 | `catalog-service` (`catalog_db`) | `10000000-0000-0000-0000-000000000001` | *Clean Architecture* (`978-0134494166`) | Test mượn thành công lần 1 và chặn `409 Conflict` lần 2 |
| Copy `CA-001` | `inventory-service` (`inventory_db`) | (UUID cố định) | Đúng **1 bản sao** `CA-001` (`AVAILABLE`) gắn Book 1 | Đảm bảo chỉ có 1 bản sao để kiểm thử race condition / `409 Conflict` |
| Book 2 | `catalog-service` (`catalog_db`) | `10000000-0000-0000-0000-000000000002` | *Effective Java* (`978-0134685991`) | Test tìm kiếm và tạo lưu lượng mượn/trả lên Grafana |
| Copies `EJ-001..003` | `inventory-service` (`inventory_db`) | (UUID cố định) | **3 bản sao** `EJ-001..003` (`AVAILABLE`) gắn Book 2 | Tạo lưu lượng mượn/trả đồng thời lên Grafana |
| Member 1 | `member-service` (`member_db`) | `20000000-0000-0000-0000-000000000001` | `MEM-001` — Nguyễn Văn A (`ACTIVE`, max 5) | Độc giả hợp lệ cho luồng mượn, gia hạn, trả, tính phạt |
| Member 2 | `member-service` (`member_db`) | `20000000-0000-0000-0000-000000000002` | `MEM-002` — Trần Thị B (`SUSPENDED`, max 5) | Test luồng từ chối mượn `422 Unprocessable Entity` khi thẻ bị khóa |

---

## 3. Đặc tả REST API (Không Auth — Qua API Gateway & Nội bộ)

### 3.1. Quy ước Chung

* **Base URL công khai (API Gateway)**: `http://<HOST>:8080/api/v1`
* **Base URL nội bộ (`backend-net`)**: `http://<service-name>:<port>/internal`
  * Lưu ý cấu hình: `circulation-service` khai báo mặc định `http://member-service:8082` và `http://inventory-service:8084` trong `application.yaml` (override được qua biến môi trường `MEMBER_SERVICE_URL` / `INVENTORY_SERVICE_URL`) để tự phân giải qua Docker DNS trên `backend-net` mà không cần chỉnh sửa `docker-compose.base.yml`.
* **Headers**:
  * `X-Correlation-Id`: Tự sinh UUID tại API Gateway nếu client không gửi và luôn trả lại trong response header.
  * `Idempotency-Key`: Bắt buộc trên `POST /api/v1/loans`.
* **Lỗi chuẩn RFC 7807 (`ProblemDetail`)**:

```json
{
  "type": "https://library.local/errors/out-of-stock",
  "title": "No Available Book Copy",
  "status": 409,
  "detail": "Book 10000000-0000-0000-0000-000000000001 currently has 0 available copies.",
  "correlationId": "9f3c2d8a-7b1e-4c4e-9a8d-5e1f2c3a4b5d"
}
```

### 3.2. Danh sách Endpoints 6 Microservices

| Service | Method | Endpoint | Mô tả ngắn | Status Codes |
| :--- | :--- | :--- | :--- | :--- |
| **Catalog** | `POST` | `/api/v1/books` | Tạo đầu sách mới | `201`, `400`, `409` |
| **Catalog** | `GET` | `/api/v1/books?q=<keyword>&page=0&size=20` | Tìm kiếm sách theo tên, tác giả, ISBN (`q` là **optional** để tương thích `infra/scripts/smoke-test.sh`; `page` mặc định `0`, `size` mặc định `20`; trả object phân trang `{ content, page, size, totalElements, totalPages }`) | `200` |
| **Catalog** | `GET` | `/api/v1/books/{bookId}` | Xem chi tiết đầu sách | `200`, `404` |
| **Inventory** | `POST` | `/api/v1/inventory/copies` | Nhập thêm bản sao (`bookId`, `copyCode`) | `201`, `409` |
| **Inventory** | `GET` | `/api/v1/inventory/books/{bookId}/availability` | Xem `{ totalCopies, availableCopies }` | `200` |
| **Inventory** | `POST` | `/internal/copies/reserve` | **(Nội bộ)** Giữ 1 bản sao `AVAILABLE` → `BORROWED` (có lock) | `200`, `409` |
| **Inventory** | `POST` | `/internal/copies/{copyId}/release` | **(Nội bộ)** Trả bản sao `BORROWED` → `AVAILABLE` | `200`, `404`, `409` |
| **Member** | `POST` | `/api/v1/members` | Tạo độc giả mới | `201`, `409` |
| **Member** | `PATCH` | `/api/v1/members/{memberId}/status` | Đổi trạng thái thẻ (`ACTIVE`, `SUSPENDED`, `EXPIRED`) | `200`, `404` |
| **Member** | `GET` | `/internal/members/{memberId}/eligibility` | **(Nội bộ)** Trả `{ eligible, cardStatus, maxActiveLoans }` | `200`, `404` |
| **Circulation** | `POST` | `/api/v1/loans` | Tạo phiếu mượn (`loanDays` mặc định `14`, hợp lệ `1..30`; kiểm tra thẻ `ACTIVE` & `activeLoans < maxActiveLoans`, sai trả `422`; yêu cầu `Idempotency-Key` — trùng key & payload trả lại response cũ, trùng key & khác payload trả `409`, lỗi hạ tầng `503` không cache để cho phép retry) | `201`, `400`, `409`, `422`, `503` |
| **Circulation** | `PUT` | `/api/v1/loans/{loanId}/renew` | Gia hạn thêm 7 ngày (tối đa 2 lần, chưa quá hạn) | `200`, `404`, `422` |
| **Circulation** | `POST` | `/api/v1/loans/{loanId}/return` | Trả sách (hỗ trợ `simulatedReturnedAt` để demo quá hạn) | `200`, `404`, `409` |
| **Circulation** | `GET` | `/api/v1/loans?memberId={id}` | Xem lịch sử phiếu mượn của độc giả | `200` |
| **Circulation** | `POST` | `/api/v1/loans/trigger-due-reminders?withinDays=2` | **(Demo Trigger)** `withinDays` optional (mặc định `2`); quét phiếu `ACTIVE` quá hạn → bắn `library.loan.overdue`, sắp đến hạn trong `withinDays` ngày → bắn `library.loan.due-soon` | `202` |
| **Fine** | `GET` | `/api/v1/fines?memberId={id}` | Tra cứu phí phạt của độc giả | `200` |
| **Fine** | `POST` | `/api/v1/fines/{fineId}/pay` | Thanh toán phí phạt mô phỏng (`UNPAID` → `PAID`) | `200`, `404`, `409` |
| **Notification** | `GET` | `/api/v1/notifications?memberId={id}` | Xem lịch sử thông báo đã gửi/ghi nhận | `200` |

**Payload mẫu `GET /api/v1/books?q=Clean&page=0&size=20`**:

```json
{
  "content": [
    {
      "id": "10000000-0000-0000-0000-000000000001",
      "isbn": "978-0134494166",
      "title": "Clean Architecture",
      "author": "Robert C. Martin",
      "category": "Software Engineering",
      "publishedYear": 2017,
      "createdAt": "2026-12-27T08:00:00Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

**Payload mẫu `POST /api/v1/loans` (Header: `Idempotency-Key: loan-req-001`)**:

```json
// Request
{
  "memberId": "20000000-0000-0000-0000-000000000001",
  "bookId": "10000000-0000-0000-0000-000000000001",
  "loanDays": 7
}

// Response 201 Created
{
  "loanId": "33333333-3333-3333-3333-333333333333",
  "memberId": "20000000-0000-0000-0000-000000000001",
  "bookId": "10000000-0000-0000-0000-000000000001",
  "copyId": "44444444-4444-4444-4444-444444444444",
  "borrowedAt": "2026-12-27T08:00:00Z",
  "dueDate": "2027-01-03T08:00:00Z",
  "status": "ACTIVE"
}
```

---

## 4. Đặc tả Sự kiện Apache Kafka (Topics, Headers & Payloads)

### 4.1. Quy hoạch Kafka Topics & Consumer Groups (Khớp `infra/docker/kafka/init-topics.sh`)

| Kafka Topic | Partition Key | Producer | Consumer Group | Dead Letter Topic (DLT) |
| :--- | :--- | :--- | :--- | :--- |
| `library.loan.returned` | `loanId` | `circulation-service` | `fine-service-group` | `library.loan.returned.dlt` |
| `library.fine.created` | `loanId` | `fine-service` | `notification-service-group` | `library.fine.created.dlt` |
| `library.loan.due-soon` | `loanId` | `circulation-service` | `notification-service-group` | Không có (retry 3 lần, log error & skip) |
| `library.loan.overdue` | `loanId` | `circulation-service` | `notification-service-group` | Không có (retry 3 lần, log error & skip) |

* **Cơ chế truyền Correlation ID qua Kafka**:
  * Producer luôn gắn `X-Correlation-Id` (đọc từ SLF4J `MDC` key `correlationId`) và `X-Event-Id` vào **Kafka Record Headers** (`ProducerRecord.headers()`).
  * Consumer đọc `X-Correlation-Id` từ `@Header(name = "X-Correlation-Id", required = false)` (hoặc `RecordInterceptor`), nạp vào `MDC.put("correlationId", ...)` trước khi xử lý và `MDC.clear()` ở khối `finally`.
* **Xử lý lỗi Consumer**:
  * Với `library.loan.returned` và `library.fine.created`: cấu hình Spring Kafka `DefaultErrorHandler` với custom `DeadLetterPublishingRecoverer` trỏ đúng hậu tố `.dlt` **chữ thường** (`record.topic() + ".dlt"`), retry tối đa 3 lần cách nhau 1 giây trước khi đẩy sang DLT.
  * Với `library.loan.due-soon` và `library.loan.overdue` (không có topic DLT trong `init-topics.sh` và Kafka tắt `KAFKA_AUTO_CREATE_TOPICS_ENABLE=false`): retry tối đa 3 lần cách nhau 1 giây, nếu vẫn lỗi thì log error kèm `correlationId` và skip để không phát sinh `UnknownTopicOrPartitionException`.

### 4.2. Cấu trúc JSON Payload

#### Topic `library.loan.returned`

```json
{
  "eventId": "e1a2b3c4-1111-2222-3333-444455556666",
  "eventType": "LOAN_RETURNED",
  "occurredAt": "2027-01-06T09:00:00Z",
  "loanId": "33333333-3333-3333-3333-333333333333",
  "memberId": "20000000-0000-0000-0000-000000000001",
  "copyId": "44444444-4444-4444-4444-444444444444",
  "dueDate": "2027-01-03T08:00:00Z",
  "returnedAt": "2027-01-06T09:00:00Z"
}
```

#### Topic `library.fine.created`

```json
{
  "eventId": "f9e8d7c6-1111-2222-3333-444455556666",
  "eventType": "FINE_CREATED",
  "occurredAt": "2027-01-06T09:00:01Z",
  "fineId": "55555555-5555-5555-5555-555555555555",
  "loanId": "33333333-3333-3333-3333-333333333333",
  "memberId": "20000000-0000-0000-0000-000000000001",
  "overdueDays": 3,
  "amount": 15000.00,
  "currency": "VND"
}
```

#### Topic `library.loan.due-soon`

```json
{
  "eventId": "a1b2c3d4-7777-8888-9999-000011112222",
  "eventType": "LOAN_DUE_SOON",
  "occurredAt": "2027-01-01T08:00:00Z",
  "loanId": "33333333-3333-3333-3333-333333333333",
  "memberId": "20000000-0000-0000-0000-000000000001",
  "dueDate": "2027-01-03T08:00:00Z"
}
```

#### Topic `library.loan.overdue`

```json
{
  "eventId": "b2c3d4e5-7777-8888-9999-000011113333",
  "eventType": "LOAN_OVERDUE",
  "occurredAt": "2027-01-05T08:00:00Z",
  "loanId": "33333333-3333-3333-3333-333333333333",
  "memberId": "20000000-0000-0000-0000-000000000001",
  "dueDate": "2027-01-03T08:00:00Z"
}
```

---

## 5. Quy tắc Nghiệp vụ & Custom Metrics Bắt buộc

1. **Chống mượn vượt số bản sao & hoàn trả bù (Compensating Action)**:
   * `Inventory Service` khóa dòng bản sao bằng `FOR UPDATE SKIP LOCKED` + `@Version`.
   * Nếu `Inventory Service` đã giữ bản sao thành công nhưng bước lưu phiếu mượn vào `circulation_db` gặp lỗi → `Circulation Service` gọi bù `POST /internal/copies/{copyId}/release` để không làm treo bản sao.
2. **Tính phí phạt mô phỏng & Idempotency (`Fine Service`)**:
   * Chỉ tính khi `returnedAt.isAfter(dueDate)`.
   * Số ngày quá hạn: `Math.max(1, ChronoUnit.DAYS.between(dueDate.toLocalDate(), returnedAt.toLocalDate()))`.
   * Đơn giá mô phỏng: `5,000 VND / ngày`, trần tối đa `100,000 VND / phiếu mượn`.
   * Trước khi chèn bản ghi vào `fines`, kiểm tra `processed_events(event_id)` và `fines(loan_id)` trong cùng một `@Transactional` để tránh tính phạt 2 lần khi Kafka redeliver.
3. **Custom Micrometer Metrics (hiển thị trực tiếp trên Grafana)**:
   * Prometheus metric names (đang được query trong `library-overview.json`):
     * `library_loans_created_total` (đăng ký Micrometer Counter tên `library.loans.created`)
     * `library_loans_returned_total` (đăng ký Micrometer Counter tên `library.loans.returned`)
     * `library_inventory_reserve_conflicts_total` (đăng ký Micrometer Counter tên `library.inventory.reserve.conflicts`)
     * `library_fines_calculated_total` (đăng ký Micrometer Counter tên `library.fines.calculated`)
   * *Lưu ý*: Không gắn hậu tố `_total` khi đăng ký `Counter` trong Micrometer Java vì Micrometer Prometheus registry tự động chuyển dấu `.` thành `_` và nối thêm `_total` (tránh bị trùng `_total_total`).

---

## 6. Chuỗi Lệnh Demo End-to-End (Dùng ngay với Seed Data)

```bash
export BASE_URL="http://localhost:8080/api/v1"
export BOOK_1="10000000-0000-0000-0000-000000000001"    # Clean Architecture (1 bản sao)
export MEM_ACTIVE="20000000-0000-0000-0000-000000000001"
export MEM_SUSPENDED="20000000-0000-0000-0000-000000000002"

# 1. Tìm sách & kiểm tra tồn kho bản sao
curl -s "$BASE_URL/books?q=Clean" | jq
curl -s "$BASE_URL/inventory/books/$BOOK_1/availability" | jq

# 2. Thử mượn bằng thẻ SUSPENDED -> kỳ vọng 422 Unprocessable Entity
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" -H "Idempotency-Key: demo-suspended-01" \
  -d "{\"memberId\":\"$MEM_SUSPENDED\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"

# 3. Mượn bản sao duy nhất bằng thẻ ACTIVE (ghi lại X-Correlation-Id trả về)
LOAN_ID=$(curl -s -D - -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" -H "Idempotency-Key: demo-loan-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}" | tee /dev/stderr | tail -n 1 | jq -r '.loanId')

# 4. Gửi lặp lại đúng Idempotency-Key -> trả lại đúng phiếu cũ, không tạo trùng
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" -H "Idempotency-Key: demo-loan-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"

# 5. Mượn tiếp lần 2 với key mới -> kỳ vọng 409 Conflict (hết bản sao)
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" -H "Idempotency-Key: demo-loan-02" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"

# 6. Gia hạn thêm 7 ngày
curl -s -X PUT "$BASE_URL/loans/$LOAN_ID/renew" | jq

# 7. Trả sách giả lập trễ 3 ngày -> chạy xuyên Circulation -> Inventory -> Kafka -> Fine -> Kafka -> Notification
curl -i -X POST "$BASE_URL/loans/$LOAN_ID/return" \
  -H "Content-Type: application/json" \
  -d '{"simulatedReturnedAt":"2027-01-20T10:00:00Z"}'

# 8. Kiểm tra phí phạt & thông báo tự sinh + thanh toán mô phỏng
curl -s "$BASE_URL/fines?memberId=$MEM_ACTIVE" | jq
curl -s "$BASE_URL/notifications?memberId=$MEM_ACTIVE" | jq

# 9. Kích hoạt nhắc hạn thủ công qua Kafka (mặc định withinDays=2; dùng withinDays=14 khi demo ngay sau khi tạo phiếu mượn)
curl -i -X POST "$BASE_URL/loans/trigger-due-reminders?withinDays=14"
```
