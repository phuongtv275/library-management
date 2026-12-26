# Đặc tả API & Kafka Event Schema — 05_Library_Management

Tài liệu hợp đồng giao tiếp (API Contract) dùng chung cho team dev khi triển khai 6 microservices.
Toàn bộ lưu lượng từ client đi qua **API Gateway (`http://localhost:8080`)** và tự động đính kèm header **`X-Correlation-Id`**.

---

## 1. Quy ước Chung

- **Base URL (local)**: `http://localhost:8080`
- **Correlation Header**: `X-Correlation-Id` (Gateway tự sinh UUID nếu client không gửi và trả lại trong response header)
- **Idempotency Header**: `Idempotency-Key` (bắt buộc cho `POST /api/v1/loans`)
- **Error Format**: RFC 7807 `application/problem+json` (do `GlobalExceptionHandler` trong `libs/common-observability` sinh ra), luôn kèm trường `correlationId` và `timestamp`
- **Health & Metrics** (trên mọi service):
  - `GET /actuator/health` (và `/actuator/health/liveness`, `/actuator/health/readiness`)
  - `GET /actuator/prometheus`

---

## 2. REST API Endpoints theo Service

### Catalog Service (`8081`) — Route: `/api/v1/books/**`, `/api/v1/authors/**`, `/api/v1/categories/**`
| Method | Path | Trạng thái khung | Mô tả |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/books` | Có sẵn (stub trả `[]`) | Tìm kiếm / liệt kê đầu sách (phục vụ smoke test) |
| `POST` | `/api/v1/books` | Team dev triển khai | Tạo đầu sách mới |
| `GET` | `/api/v1/books/{id}` | Team dev triển khai | Xem chi tiết đầu sách |

### Member Service (`8082`) — Route: `/api/v1/members/**`
| Method | Path | Mô tả |
| :--- | :--- | :--- |
| `POST` | `/api/v1/members` | Tạo độc giả mới |
| `GET` | `/api/v1/members/{id}` | Xem thông tin độc giả và trạng thái thẻ |
| `GET` | `/internal/members/{id}/eligibility` | API nội bộ cho `circulation-service` kiểm tra quyền mượn |

### Inventory Service (`8084`) — Route: `/api/v1/copies/**`, `/api/v1/inventory/**`
| Method | Path | Mô tả |
| :--- | :--- | :--- |
| `POST` | `/api/v1/copies` | Thêm bản sao vật lý (`copy_code` duy nhất) |
| `POST` | `/internal/copies/reserve` | Khóa bi quan (`SELECT ... FOR UPDATE`) chuyển `AVAILABLE -> BORROWED` |
| `POST` | `/internal/copies/{copyId}/release` | Trả bản sao `BORROWED -> AVAILABLE` |

### Circulation Service (`8083`) — Route: `/api/v1/loans/**`
| Method | Path | Mô tả |
| :--- | :--- | :--- |
| `POST` | `/api/v1/loans` | Tạo phiếu mượn (yêu cầu `Idempotency-Key`; là nguồn chân lý của `dueDate`) |
| `POST` | `/api/v1/loans/{loanId}/return` | Trả sách, gọi release inventory và phát event `loan.returned` |
| `POST` | `/api/v1/loans/{loanId}/renew` | Gia hạn phiếu mượn (cập nhật trực tiếp `dueDate`) |

### Fine Service (`8085`) — Route: `/api/v1/fines/**`
| Method | Path | Mô tả |
| :--- | :--- | :--- |
| `GET` | `/api/v1/fines` | Danh sách phí phạt |
| `POST` | `/api/v1/fines/{id}/pay` | Ghi nhận thanh toán phí phạt mô phỏng |

### Notification Service (`8086`) — Route: `/api/v1/notifications/**`
| Method | Path | Mô tả |
| :--- | :--- | :--- |
| `GET` | `/api/v1/notifications` | Lịch sử thông báo nhắc hạn / quá hạn / phí phạt |

---

## 3. Apache Kafka Topology & Event Schemas

- **Broker Mode**: Apache Kafka 3.9 (KRaft mode, ZooKeeper-less), `auto.create.topics.enable=false`
- **Topic Naming**: `library.<domain>.<event>` (3 partitions, 1 replica trên môi trường 1 node)
- **Dead Letter Topic (DLT)**: `*.dlt` nhận message lỗi sau khi consumer thử lại tối đa 3 lần
- **Correlation Header**: Mọi message gửi ra phải dùng `KafkaCorrelationIdSupport.attachCorrelationId(...)` để gắn header `X-Correlation-Id`.
- **Idempotency**: Consumer (`fine-service`, `notification-service`) bắt buộc lưu `eventId` vào bảng `processed_events(event_id PRIMARY KEY)`.

| Topic | Producer | Consumer Group | Payload chính |
| :--- | :--- | :--- | :--- |
| `library.loan.returned` | `circulation-service` | `fine-service` | `{ "eventId", "loanId", "memberId", "dueDate", "returnedAt", "correlationId" }` |
| `library.loan.returned.dlt` | `fine-service` (error handler) | Ops / Replay | Message lỗi từ `library.loan.returned` |
| `library.loan.due-soon` | `circulation-service` | `notification-service` | `{ "eventId", "loanId", "memberId", "dueDate", "correlationId" }` |
| `library.loan.overdue` | `circulation-service` | `notification-service` | `{ "eventId", "loanId", "memberId", "dueDate", "correlationId" }` |
| `library.fine.created` | `fine-service` | `notification-service` | `{ "eventId", "fineId", "loanId", "memberId", "amount", "currency", "correlationId" }` |
| `library.fine.created.dlt` | `notification-service` (error handler) | Ops / Replay | Message lỗi từ `library.fine.created` |
