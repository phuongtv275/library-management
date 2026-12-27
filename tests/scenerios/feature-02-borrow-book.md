# Kịch Bản Kiểm Thử — Tính Năng 2: Mượn Sách, Khóa Bản Sao & Chống Gửi Lặp

Tài liệu này tổng hợp bộ kịch bản test thủ công cho **Tính năng 2** (`member-service`, `inventory-service` internal, `circulation-service` dùng Spring Cloud OpenFeign), chạy xuyên qua API Gateway (`http://localhost:8080/api/v1`) trên PostgreSQL 16 thật.

---

## 1. Điều kiện tiên quyết & Chuẩn bị biến

### 1.1. Kiểm tra cụm đang chạy và sẵn sàng (`UP`)

```bash
curl -fsS http://localhost:8080/actuator/health/readiness | jq
docker exec catalog-service curl -fsS http://localhost:8081/actuator/health/readiness | jq
docker exec member-service curl -fsS http://localhost:8082/actuator/health/readiness | jq
docker exec circulation-service curl -fsS http://localhost:8083/actuator/health/readiness | jq
docker exec inventory-service curl -fsS http://localhost:8084/actuator/health/readiness | jq
```

*(Tùy chọn)* Nếu muốn reset DB về đúng trạng thái seed sạch trước khi chạy lại từ đầu:

```bash
docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml down -v
```

### 1.2. Thiết lập biến môi trường

```bash
export BASE_URL="http://localhost:8080/api/v1"
export BOOK_1="10000000-0000-0000-0000-000000000001"    # Clean Architecture (1 bản sao: CA-001)
export BOOK_2="10000000-0000-0000-0000-000000000002"    # Effective Java (3 bản sao: EJ-001..003)
export MEM_ACTIVE="20000000-0000-0000-0000-000000000001"    # MEM-001 (ACTIVE, max 5)
export MEM_SUSPENDED="20000000-0000-0000-0000-000000000002" # MEM-002 (SUSPENDED, max 5)
```

---

## 2. Bảng tóm tắt 16 Test Cases

| Mã TC | Nhóm | Kịch bản kiểm thử | Kết quả kỳ vọng |
| :--- | :--- | :--- | :--- |
| **TC-01** | A. Member | Tạo độc giả mới hợp lệ | `201 Created`, `cardStatus=ACTIVE` |
| **TC-02** | A. Member | Tạo độc giả trùng `memberCode` hoặc `email` | `409 Conflict` (`duplicate-resource`) |
| **TC-03** | A. Member | Tạo độc giả lỗi validation | `400 Bad Request` (`validation-error`) |
| **TC-04** | A. Member | Đổi trạng thái thẻ & ID không tồn tại | `200 OK` / `404 Not Found` (`resource-not-found`) |
| **TC-05** | B. Validation | Mượn thiếu header `Idempotency-Key` | `400 Bad Request` (`bad-request`) |
| **TC-06** | B. Validation | Mượn sai `loanDays` hoặc thiếu trường bắt buộc | `400 Bad Request` (`validation-error`) |
| **TC-07** | B. Eligibility | Mượn bằng thẻ `SUSPENDED` (`MEM-002`) | `422 Unprocessable Content` (`business-rule-violation`) |
| **TC-08** | B. Eligibility | Mượn bằng `memberId` không tồn tại | `404 Not Found` (`resource-not-found`) |
| **TC-09** | B. Eligibility | Mượn vượt giới hạn `maxActiveLoans` | Lần 1 `201 Created`; lần 2 `422` (`business-rule-violation`) |
| **TC-10** | C. Loan & Lock | Mượn bản sao duy nhất `CA-001` của Book 1 (`ACTIVE`) | `201 Created`, echo `X-Correlation-Id`, Book 1 còn `0` |
| **TC-11** | C. Idempotency | Gửi lặp đúng `Idempotency-Key` + cùng payload | `201 Created`, trả lại đúng `loanId` & `copyId` cũ |
| **TC-12** | C. Idempotency | Gửi lại `Idempotency-Key` cũ + khác `loanDays` | `409 Conflict` (`idempotency-conflict`) |
| **TC-13** | C. Lock/Stock | Mượn tiếp Book 1 với key mới khi đã hết bản sao | `409 Conflict` (`out-of-stock`) |
| **TC-14** | C. History | Xem lịch sử phiếu mượn của `MEM-001` | `200 OK`, thấy phiếu `ACTIVE` vừa tạo |
| **TC-15** | D. Resilience | `inventory-service` down → `503` không cache, bật lại retry cùng key thành công | Lần 1 `503` (`upstream-unavailable`); lần 2 `201 Created` |
| **TC-16** | D. Metrics | Kiểm tra custom Prometheus metrics thực tế | `library_loans_created_total` & `library_inventory_reserve_conflicts_total` tăng |

---

## 3. Chi tiết từng Test Case

### Nhóm A — Quản lý độc giả (`member-service`)

#### TC-01: Tạo độc giả mới hợp lệ
* **Mục tiêu**: Xác minh tạo độc giả trả `201 Created`, mặc định `cardStatus=ACTIVE` (nếu không truyền) và giữ đúng `maxActiveLoans`.

```bash
NEW_MEM_ID=$(curl -s -i -X POST "$BASE_URL/members" \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: tc-01-create-member" \
  -d '{"memberCode":"MEM-100","fullName":"Phạm Minh D","email":"minhd@library.local","maxActiveLoans":2}' \
  | tee /dev/stderr | tail -n 1 | jq -r '.id')
echo "NEW_MEM_ID=$NEW_MEM_ID"
```

* **Kỳ vọng**: HTTP `201 Created`, header `X-Correlation-Id: tc-01-create-member`, JSON có `id`, `memberCode: "MEM-100"`, `cardStatus: "ACTIVE"`, `maxActiveLoans: 2`.

#### TC-02: Tạo độc giả trùng `memberCode` hoặc `email`
* **Mục tiêu**: Đảm bảo ràng buộc unique trả chuẩn RFC 7807 `409 Conflict`.

```bash
# Trùng memberCode
curl -i -X POST "$BASE_URL/members" \
  -H "Content-Type: application/json" \
  -d '{"memberCode":"MEM-100","fullName":"Người Khác","email":"other@library.local"}'

# Trùng email (không phân biệt hoa/thường)
curl -i -X POST "$BASE_URL/members" \
  -H "Content-Type: application/json" \
  -d '{"memberCode":"MEM-101","fullName":"Người Khác","email":"MINHD@LIBRARY.LOCAL"}'
```

* **Kỳ vọng**: Cả 2 đều trả HTTP `409 Conflict`, `type: "https://library.local/errors/duplicate-resource"`, có `correlationId` và `timestamp`.

#### TC-03: Tạo độc giả lỗi validation
* **Mục tiêu**: Đảm bảo Bean Validation chặn input sai định dạng.

```bash
curl -i -X POST "$BASE_URL/members" \
  -H "Content-Type: application/json" \
  -d '{"memberCode":"","fullName":"","email":"not-an-email","maxActiveLoans":0}'
```

* **Kỳ vọng**: HTTP `400 Bad Request`, `type: "https://library.local/errors/validation-error"`, trường `errors` liệt kê `memberCode`, `fullName`, `email`, `maxActiveLoans`.

#### TC-04: Cập nhật trạng thái thẻ & ID không tồn tại
* **Mục tiêu**: Xác minh đổi trạng thái `ACTIVE` → `SUSPENDED` → `EXPIRED` và xử lý `404`.

```bash
curl -i -X PATCH "$BASE_URL/members/$NEW_MEM_ID/status" \
  -H "Content-Type: application/json" \
  -d '{"cardStatus":"SUSPENDED"}'

curl -i -X PATCH "$BASE_URL/members/99999999-9999-9999-9999-999999999999/status" \
  -H "Content-Type: application/json" \
  -d '{"cardStatus":"EXPIRED"}'
```

* **Kỳ vọng**: Request 1 trả `200 OK` với `cardStatus: "SUSPENDED"`; Request 2 trả `404 Not Found`, `type: "https://library.local/errors/resource-not-found"`.

---

### Nhóm B — Validation & Điều kiện mượn (`circulation-service` + `member-service`)

#### TC-05: Mượn thiếu header `Idempotency-Key`
* **Mục tiêu**: Xác minh handler `MissingRequestHeaderException` trả `400 Bad Request` thay vì `500`.

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"
```

* **Kỳ vọng**: HTTP `400 Bad Request`, `type: "https://library.local/errors/bad-request"`, `detail` nêu rõ header `'Idempotency-Key' is missing`.

#### TC-06: Mượn với `loanDays` ngoài `1..30` hoặc thiếu trường bắt buộc
* **Mục tiêu**: Kiểm tra validation request payload tại `LoanController`.

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-06-invalid" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"loanDays\":99}"
```

* **Kỳ vọng**: HTTP `400 Bad Request`, `type: "https://library.local/errors/validation-error"`, `errors` chứa `bookId` và `loanDays`.

#### TC-07: Mượn bằng thẻ `SUSPENDED` (`MEM-002`)
* **Mục tiêu**: Xác minh OpenFeign gọi `member-service` kiểm tra đủ điều kiện và từ chối trước khi giữ bản sao.

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-suspended-01" \
  -H "X-Correlation-Id: corr-susp-01" \
  -d "{\"memberId\":\"$MEM_SUSPENDED\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"

# Kiểm tra Book 1 vẫn còn nguyên 1 bản sao khả dụng
curl -s "$BASE_URL/inventory/books/$BOOK_1/availability" | jq
```

* **Kỳ vọng**: HTTP `422 Unprocessable Content`, `type: "https://library.local/errors/business-rule-violation"`, echo `X-Correlation-Id: corr-susp-01`; `availableCopies` của Book 1 vẫn là `1`.

#### TC-08: Mượn bằng `memberId` không tồn tại
* **Mục tiêu**: Xác minh OpenFeign `ErrorDecoder` chuyển `404` từ `member-service` thành `404` (không retry).

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-08-missing-member" \
  -d "{\"memberId\":\"99999999-9999-9999-9999-999999999999\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"
```

* **Kỳ vọng**: HTTP `404 Not Found`, `type: "https://library.local/errors/resource-not-found"`.

#### TC-09: Mượn vượt giới hạn `maxActiveLoans`
* **Mục tiêu**: Tạo độc giả mới có `maxActiveLoans: 1`, mượn Book 2 thành công lần 1 và bị chặn `422` lần 2.

```bash
LIMIT_MEM_ID=$(curl -s -X POST "$BASE_URL/members" \
  -H "Content-Type: application/json" \
  -d '{"memberCode":"MEM-LIMIT","fullName":"Trần Giới Hạn","email":"limit@library.local","maxActiveLoans":1}' \
  | jq -r '.id')

# Lần 1: thành công (201)
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-09-limit-1" \
  -d "{\"memberId\":\"$LIMIT_MEM_ID\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}"

# Lần 2: vượt hạn mức maxActiveLoans=1 -> 422
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-09-limit-2" \
  -d "{\"memberId\":\"$LIMIT_MEM_ID\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}"
```

* **Kỳ vọng**: Lần 1 trả `201 Created`; lần 2 trả `422 Unprocessable Content`, `type: "https://library.local/errors/business-rule-violation"`, `detail` báo đã đạt giới hạn `(1)`.

---

### Nhóm C — Mượn thành công, Idempotency-Key & Khóa bản sao

#### TC-10: Mượn bản sao duy nhất `CA-001` của Book 1 (`ACTIVE`)
* **Mục tiêu**: Chạy đủ luồng Gateway → Circulation → (OpenFeign) Member & Inventory (`FOR UPDATE SKIP LOCKED`) → PostgreSQL.

```bash
curl -s -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-loan-01" \
  -H "X-Correlation-Id: corr-loan-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"

# Xác nhận Book 1 đã hết bản sao khả dụng (0/1)
curl -s "$BASE_URL/inventory/books/$BOOK_1/availability" | jq
```

* **Kỳ vọng**: HTTP `201 Created`, echo `X-Correlation-Id: corr-loan-01`, JSON có `loanId`, `copyId: "40000000-0000-0000-0000-000000000001"`, `status: "ACTIVE"`, `dueDate` = `borrowedAt + 7 ngày`. `GET availability` trả `totalCopies: 1, availableCopies: 0`.

#### TC-11: Gửi lặp đúng `Idempotency-Key` + cùng payload
* **Mục tiêu**: Chứng minh chống tạo phiếu trùng khi client retry.

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-loan-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"
```

* **Kỳ vọng**: HTTP `201 Created`, trả lại **chính xác `loanId` và `copyId`** của TC-10 (không tạo phiếu mới).

#### TC-12: Gửi lại `Idempotency-Key` cũ + khác payload (`loanDays: 14`)
* **Mục tiêu**: Chứng minh phát hiện `request_hash` SHA-256 khác nhau.

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-loan-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":14}"
```

* **Kỳ vọng**: HTTP `409 Conflict`, `type: "https://library.local/errors/idempotency-conflict"`.

#### TC-13: Mượn tiếp Book 1 với key mới khi đã hết bản sao
* **Mục tiêu**: Chứng minh `inventory-service` từ chối cấp trùng và tăng metric conflict.

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-loan-02" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"
```

* **Kỳ vọng**: HTTP `409 Conflict`, `type: "https://library.local/errors/out-of-stock"`.

#### TC-14: Xem lịch sử phiếu mượn của độc giả
* **Mục tiêu**: Xác minh truy vấn danh sách phiếu mượn theo `memberId`.

```bash
curl -s "$BASE_URL/loans?memberId=$MEM_ACTIVE" | jq
```

* **Kỳ vọng**: HTTP `200 OK`, mảng JSON chứa đúng phiếu mượn Book 1 ở trạng thái `ACTIVE` (không bị trùng từ TC-11).

---

### Nhóm D — Resilience (`503` không cache) & Custom Prometheus Metrics

#### TC-15: `inventory-service` tạm ngừng → `503` không cache, bật lại retry cùng key thành công
* **Mục tiêu**: Chứng minh lỗi hạ tầng `503` không bị lưu vào bảng `idempotency_keys`, cho phép client retry cùng `Idempotency-Key` khi dịch vụ phục hồi.

```bash
# 1. Tạm dừng inventory-service
docker stop inventory-service

# 2. Gọi mượn Book 2 -> kỳ vọng 503 upstream-unavailable (Feign retry rồi báo lỗi)
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-retry-503" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}"

# 3. Khởi động lại inventory-service và đợi UP
docker start inventory-service
until docker exec inventory-service curl -fsS http://localhost:8084/actuator/health/readiness | grep -q '"UP"'; do sleep 2; done

# 4. Retry lại ĐÚNG key demo-retry-503 -> kỳ vọng 201 Created
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: demo-retry-503" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}"
```

* **Kỳ vọng**: Lần gọi bước 2 trả `503 Service Unavailable` (`type: "https://library.local/errors/upstream-unavailable"`); lần retry bước 4 với cùng `Idempotency-Key: demo-retry-503` trả `201 Created`.

#### TC-16: Kiểm tra Custom Prometheus Metrics thực tế
* **Mục tiêu**: Xác minh tên metric xuất ra khớp đúng với Grafana `library-overview.json`.

```bash
docker exec circulation-service curl -fsS http://localhost:8083/actuator/prometheus | grep library_loans_created_total
docker exec inventory-service curl -fsS http://localhost:8084/actuator/prometheus | grep library_inventory_reserve_conflicts_total
```

* **Kỳ vọng**:
  * `library_loans_created_total` >= `3.0` (nếu đã chạy TC-09, TC-10, TC-15).
  * `library_inventory_reserve_conflicts_total` >= `1.0` (từ TC-13).
