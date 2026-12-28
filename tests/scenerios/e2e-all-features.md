# Kịch Bản Kiểm Thử Tổng Thể (E2E) — Cả 5 Tính Năng MVP

Tài liệu này gom toàn bộ **5 tính năng đã triển khai** của hệ thống **05_Library_Management** thành một kịch bản chạy nối tiếp từ đầu đến cuối trong **1 phiên terminal duy nhất** (không xung đột trạng thái dữ liệu):

1. **Tính năng 1**: Tìm kiếm đầu sách, tạo sách & quản lý tồn kho bản sao (`catalog-service`, `inventory-service`).
2. **Tính năng 2**: Quản lý độc giả, mượn sách, kiểm tra thẻ/hạn mức, chống gửi lặp (`Idempotency-Key`) & khóa bi quan chống cấp trùng (`FOR UPDATE SKIP LOCKED`) (`member-service`, `inventory-service`, `circulation-service`).
3. **Tính năng 3**: Gia hạn phiếu mượn (tối đa 2 lần, mỗi lần +7 ngày) (`circulation-service`).
4. **Tính năng 4**: Trả sách quá hạn → **Kafka (`library.loan.returned`)** → Tính phạt idempotent → **Kafka (`library.fine.created`)** → Lưu thông báo kèm truy vết 1 `X-Correlation-Id` (`circulation-service` → `inventory-service` → `fine-service` → `notification-service`).
5. **Tính năng 5**: Tra cứu & thanh toán phí phạt mô phỏng, kích hoạt nhắc hạn qua **Kafka (`library.loan.due-soon` / `library.loan.overdue`)** & xem lịch sử thông báo (`fine-service`, `circulation-service`, `notification-service`).

> Tất cả lệnh được thiết kế để chạy **tuần tự từ TC-01 đến TC-24** trong cùng một terminal Bash (đã tính trước số lượng bản sao, hạn mức mượn và `loanDays` để không bị đè dữ liệu giữa các bước).

---

## 1. Build & Khởi Chạy Full Stack Local

```bash
export COMPOSE="docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml"

# Build tuần tự các image (tránh tràn RAM hoặc lỗi DNS song song)
$COMPOSE build api-gateway
$COMPOSE build catalog-service
$COMPOSE build inventory-service
$COMPOSE build member-service
$COMPOSE build circulation-service
$COMPOSE build fine-service
$COMPOSE build notification-service

# Khởi động full stack (PostgreSQL + Kafka + kafka-init + 6 services + API Gateway)
$COMPOSE up -d
```

Kiểm tra 6 Kafka topics và trạng thái `readiness` của toàn bộ dịch vụ:

```bash
docker exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list

curl -fsS http://localhost:8080/actuator/health/readiness | jq
docker exec catalog-service curl -fsS http://localhost:8081/actuator/health/readiness | jq
docker exec member-service curl -fsS http://localhost:8082/actuator/health/readiness | jq
docker exec circulation-service curl -fsS http://localhost:8083/actuator/health/readiness | jq
docker exec inventory-service curl -fsS http://localhost:8084/actuator/health/readiness | jq
docker exec fine-service curl -fsS http://localhost:8085/actuator/health/readiness | jq
docker exec notification-service curl -fsS http://localhost:8086/actuator/health/readiness | jq
```

*(Kỳ vọng danh sách Kafka topic có đủ 6 topic: `library.loan.returned`, `library.loan.returned.dlt`, `library.fine.created`, `library.fine.created.dlt`, `library.loan.due-soon`, `library.loan.overdue`.)*

---

## 2. Reset Dữ Liệu Sạch Trước Khi Chạy

**Cách 1 — Reset nhanh bằng SQL (giữ nguyên container & seed data chuẩn):**

```bash
# 1. Catalog DB: xóa sách tạo thêm khi test, giữ 2 sách seed
docker exec postgres psql -U catalog_user -d catalog_db \
  -c "DELETE FROM books WHERE id NOT IN ('10000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000002');"

# 2. Inventory DB: trả bản sao seed về AVAILABLE & xóa bản sao tạo thêm
docker exec postgres psql -U inventory_user -d inventory_db \
  -c "UPDATE book_copies SET status = 'AVAILABLE', updated_at = NOW(); DELETE FROM book_copies WHERE copy_code NOT IN ('CA-001','EJ-001','EJ-002','EJ-003');"

# 3. Member DB: xóa độc giả test thêm & khôi phục trạng thái seed
docker exec postgres psql -U member_user -d member_db \
  -c "DELETE FROM members WHERE id NOT IN ('20000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000002');
      UPDATE members SET card_status = 'ACTIVE' WHERE id = '20000000-0000-0000-0000-000000000001';
      UPDATE members SET card_status = 'SUSPENDED' WHERE id = '20000000-0000-0000-0000-000000000002';"

# 4. Circulation, Fine & Notification DB: làm sạch toàn bộ giao dịch & idempotency
docker exec postgres psql -U circulation_user -d circulation_db \
  -c "TRUNCATE TABLE loans, idempotency_keys;"
docker exec postgres psql -U fine_user -d fine_db \
  -c "TRUNCATE TABLE fines, processed_events;"
docker exec postgres psql -U notification_user -d notification_db \
  -c "TRUNCATE TABLE notifications, processed_events;"
```

**Cách 2 — Reset toàn bộ volume Docker (khởi tạo lại sạch cả PostgreSQL & Kafka):**

```bash
$COMPOSE down -v && $COMPOSE up -d
```

---

## 3. Thiết Lập Biến Môi Trường

```bash
export BASE_URL="http://localhost:8080/api/v1"
export BOOK_1="10000000-0000-0000-0000-000000000001"        # Clean Architecture (1 bản sao: CA-001)
export BOOK_2="10000000-0000-0000-0000-000000000002"        # Effective Java (3 bản sao: EJ-001..003)
export MEM_ACTIVE="20000000-0000-0000-0000-000000000001"    # MEM-001 (ACTIVE, max 5)
export MEM_SUSPENDED="20000000-0000-0000-0000-000000000002" # MEM-002 (SUSPENDED, max 5)
```

---

## 4. Bảng Tóm Tắt 24 Test Cases

| Giai đoạn | Mã TC | Kịch bản kiểm thử | Kết quả kỳ vọng |
| :--- | :--- | :--- | :--- |
| **F1: Catalog & Inventory** | **TC-01** | Tìm kiếm & xem chi tiết sách seed (`GET /books`, `?q=Clean`, `/{id}`) | `200 OK`, `PagedResponse` đúng cấu trúc |
| | **TC-02** | Kiểm tra tồn kho seed (`BOOK_1`, `BOOK_2`) | `BOOK_1`: `1/1`, `BOOK_2`: `3/3` |
| | **TC-03** | Tạo sách mới + chặn trùng ISBN + thêm bản sao `DDIA-001` + chặn trùng `copyCode` | `201`, `409 duplicate-resource`, `201`, `409`, availability `1/1` |
| | **TC-04** | Xem sách không tồn tại & tạo sách thiếu trường | `404 resource-not-found`, `400 validation-error` |
| **F2: Member, Borrow & Lock** | **TC-05** | Tạo độc giả `MEM-003` (`maxActiveLoans: 2`), chặn trùng, đổi trạng thái thẻ `SUSPENDED` → `ACTIVE` | `201`, `409`, `200` |
| | **TC-06** | Mượn thiếu `Idempotency-Key`, `loanDays` sai biên, thẻ `SUSPENDED` | `400`, `400`, `422 business-rule-violation` |
| | **TC-07** | Mượn `BOOK_1` hợp lệ (`loanDays: 7`) | `201 Created`, echo `X-Correlation-Id`, `BOOK_1` về `0/1` |
| | **TC-08** | Replay `Idempotency-Key` & đổi payload cùng key | `201` (cùng `loanId`) & `409 idempotency-conflict` |
| | **TC-09** | Mượn `BOOK_1` lần 2 với key mới (đã hết bản sao) | `409 out-of-stock` |
| | **TC-10** | Chạm trần `maxActiveLoans=2` của `MEM-003` & Race condition song song trên `DDIA-001` | `422` khi mượn cuốn thứ 3; song song 2 request → đúng 1 `201` & 1 `409 out-of-stock` |
| | **TC-11** | Xem lịch sử phiếu mượn (`GET /loans?memberId=`) | `200 OK`, trả về 2 phiếu `ACTIVE` của `MEM_ACTIVE` |
| **F3: Loan Renewal** | **TC-12** | Gia hạn phiếu `BOOK_1` lần 1 | `200 OK`, `renewCount=1`, `+7 ngày` |
| | **TC-13** | Gia hạn phiếu `BOOK_1` lần 2 | `200 OK`, `renewCount=2`, `+14 ngày` |
| | **TC-14** | Gia hạn lần 3 & gia hạn `loanId` không tồn tại | `422 business-rule-violation` & `404 resource-not-found` |
| **F4: Return → Kafka → Fine** | **TC-15** | Trả `BOOK_1` giả lập trễ 3 ngày kèm `X-Correlation-Id: trace-e2e-return-late-01` | `200 OK`, `status=RETURNED`, `BOOK_1` về `1/1` |
| | **TC-16** | Xác minh `fine-service` & `notification-service` qua Kafka + `processed_events` | `fines`: `overdueDays=3`, `15000.00`, `UNPAID`; `notifications`: `FINE_CREATED`, `correlationId=trace-e2e-return-late-01` |
| | **TC-17** | Trả lại phiếu đã trả & gia hạn phiếu đã trả | `409 state-conflict` & `422 business-rule-violation` |
| | **TC-18** | Mượn & trả đúng hạn `BOOK_2` (`EJ-003`) | `200 OK`, không phát sinh thêm phí phạt |
| **F5: Pay Fine & Reminders** | **TC-19** | Thanh toán phí phạt mô phỏng (`POST /fines/{fineId}/pay`) | `200 OK`, `status=PAID`, `paidAt` khác `null` |
| | **TC-20** | Thanh toán trùng lần 2 & `fineId` không tồn tại | `409 state-conflict` & `404 resource-not-found` |
| | **TC-21** | Mượn `BOOK_2` (`EJ-003`) & kích hoạt nhắc hạn sắp đến hạn (`withinDays=14`) | `202 Accepted`, `dueSoonPublished=4`, thông báo `LOAN_DUE_SOON` đúng `trace-e2e-due-soon` |
| | **TC-22** | Backdate phiếu quá hạn, chặn gia hạn & kích hoạt nhắc hạn mặc định (`withinDays=2`) | Gia hạn `422`; trigger `202`, `overduePublished=1`, thông báo `LOAN_OVERDUE` đúng `trace-e2e-overdue` |
| | **TC-23** | Validation lỗi `400` cho `withinDays=-1`, thiếu `memberId` ở `/fines` & `/notifications` | Cả 3 trả `400 bad-request` chuẩn RFC 7807 |
| **Observability** | **TC-24** | Kiểm tra 4 custom Prometheus counters & hướng dẫn truy vết Kibana/Grafana | Cả 4 counters đều `>= 1.0` |

---

## 5. Chi Tiết Từng Test Case

### Giai đoạn 1 — Tính năng 1: Catalog & Inventory

#### TC-01: Tìm kiếm & xem chi tiết đầu sách seed

```bash
# Lấy danh sách không truyền q (đồng bộ smoke-test.sh)
curl -s "$BASE_URL/books" | jq

# Tìm kiếm có từ khóa & phân trang
curl -s "$BASE_URL/books?q=Clean&page=0&size=20" | jq

# Xem chi tiết theo ID
curl -s "$BASE_URL/books/$BOOK_1" | jq
```

* **Kỳ vọng**: HTTP `200 OK`; `PagedResponse` có đủ `content`, `page`, `size`, `totalElements`, `totalPages`.

#### TC-02: Kiểm tra tồn kho bản sao seed

```bash
curl -s "$BASE_URL/inventory/books/$BOOK_1/availability" | jq
curl -s "$BASE_URL/inventory/books/$BOOK_2/availability" | jq
```

* **Kỳ vọng**: `BOOK_1` → `totalCopies: 1, availableCopies: 1`; `BOOK_2` → `totalCopies: 3, availableCopies: 3`.

#### TC-03: Tạo sách mới, thêm bản sao & kiểm tra chặn trùng

```bash
NEW_BOOK_ID=$(curl -s -X POST "$BASE_URL/books" \
  -H "Content-Type: application/json" \
  -d '{
    "isbn": "978-1491973899",
    "title": "Designing Data-Intensive Applications",
    "author": "Martin Kleppmann",
    "category": "Distributed Systems",
    "publishedYear": 2017
  }' | tee /dev/stderr | jq -r '.id')
echo "NEW_BOOK_ID=$NEW_BOOK_ID"

# Trùng ISBN -> 409 Conflict
curl -i -X POST "$BASE_URL/books" \
  -H "Content-Type: application/json" \
  -d '{
    "isbn": "978-1491973899",
    "title": "Duplicate ISBN Book",
    "author": "Martin Kleppmann",
    "category": "Distributed Systems",
    "publishedYear": 2017
  }'

# Nhập 1 bản sao DDIA-001 cho sách mới -> 201 Created
curl -i -X POST "$BASE_URL/inventory/copies" \
  -H "Content-Type: application/json" \
  -d "{\"bookId\":\"$NEW_BOOK_ID\",\"copyCode\":\"DDIA-001\"}"

# Trùng copyCode -> 409 Conflict
curl -i -X POST "$BASE_URL/inventory/copies" \
  -H "Content-Type: application/json" \
  -d "{\"bookId\":\"$NEW_BOOK_ID\",\"copyCode\":\"DDIA-001\"}"

# Xác nhận tồn kho 1/1
curl -s "$BASE_URL/inventory/books/$NEW_BOOK_ID/availability" | jq
```

* **Kỳ vọng**: Tạo sách & bản sao `201 Created`; trùng ISBN / `copyCode` trả `409 Conflict` (`duplicate-resource`); availability là `1/1`.

#### TC-04: Xử lý lỗi `404` & validation `400` trên Catalog

```bash
curl -i "$BASE_URL/books/99999999-9999-9999-9999-999999999999"
curl -i -X POST "$BASE_URL/books" \
  -H "Content-Type: application/json" \
  -d '{"isbn":"","title":""}'
```

* **Kỳ vọng**: Lần 1 `404 Not Found` (`resource-not-found`); lần 2 `400 Bad Request` (`validation-error`, có map `errors`).

---

### Giai đoạn 2 — Tính năng 2: Member, Borrow, Idempotency & Concurrency Locking

#### TC-05: Tạo độc giả `MEM-003` (`maxActiveLoans: 2`) & đổi trạng thái thẻ

```bash
NEW_MEM_ID=$(curl -s -X POST "$BASE_URL/members" \
  -H "Content-Type: application/json" \
  -d '{
    "memberCode": "MEM-003",
    "fullName": "Lê Văn C",
    "email": "levanc@library.local",
    "maxActiveLoans": 2
  }' | tee /dev/stderr | jq -r '.id')
echo "NEW_MEM_ID=$NEW_MEM_ID"

# Trùng memberCode/email -> 409 Conflict
curl -i -X POST "$BASE_URL/members" \
  -H "Content-Type: application/json" \
  -d '{
    "memberCode": "MEM-003",
    "fullName": "Dup",
    "email": "levanc@library.local",
    "maxActiveLoans": 2
  }'

# Khóa rồi mở lại thẻ
curl -s -X PATCH "$BASE_URL/members/$NEW_MEM_ID/status" \
  -H "Content-Type: application/json" \
  -d '{"cardStatus":"SUSPENDED"}' | jq
curl -s -X PATCH "$BASE_URL/members/$NEW_MEM_ID/status" \
  -H "Content-Type: application/json" \
  -d '{"cardStatus":"ACTIVE"}' | jq
```

* **Kỳ vọng**: Tạo `201`, trùng `409`, đổi trạng thái `200 OK` về lại `ACTIVE`.

#### TC-06: Chặn thiếu `Idempotency-Key`, `loanDays` sai & thẻ `SUSPENDED`

```bash
# Thiếu Idempotency-Key -> 400
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"

# loanDays > 30 -> 400 validation-error
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-invalid-days" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":99}"

# Thẻ SUSPENDED -> 422 business-rule-violation
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-suspended-01" \
  -d "{\"memberId\":\"$MEM_SUSPENDED\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"
```

* **Kỳ vọng**: `400`, `400`, `422 Unprocessable Entity` chuẩn RFC 7807.

#### TC-07: Mượn `BOOK_1` hợp lệ (`loanDays: 7`)

```bash
LOAN_B1_ID=$(curl -s -D - -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-loan-b1-01" \
  -H "X-Correlation-Id: trace-e2e-borrow-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}" \
  | tee /dev/stderr | tail -n 1 | jq -r '.loanId')
echo "LOAN_B1_ID=$LOAN_B1_ID"

curl -s "$BASE_URL/inventory/books/$BOOK_1/availability" | jq
```

* **Kỳ vọng**: HTTP `201 Created`, response header echo `X-Correlation-Id: trace-e2e-borrow-01`, `BOOK_1` còn `availableCopies: 0`.

#### TC-08: Kiểm thử `Idempotency-Key` (Replay & Conflict)

```bash
# 1. Gửi lặp đúng key + đúng payload -> replay 201 với đúng LOAN_B1_ID cũ
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-loan-b1-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"

# 2. Gửi trùng key nhưng đổi loanDays=14 -> 409 idempotency-conflict
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-loan-b1-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":14}"
```

* **Kỳ vọng**: Request 1 trả `201 Created` (không tạo phiếu mới); Request 2 trả `409 Conflict` (`https://library.local/errors/idempotency-conflict`).

#### TC-09: Mượn `BOOK_1` khi đã hết bản sao

```bash
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-loan-b1-02" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}"
```

* **Kỳ vọng**: HTTP `409 Conflict` (`https://library.local/errors/out-of-stock`).

#### TC-10: Giới hạn `maxActiveLoans=2` & Race condition song song (`FOR UPDATE SKIP LOCKED`)

```bash
# 1. MEM-003 (max 2) mượn 2 bản sao Book 2 (loanDays=14 để không lẫn vào withinDays=2 ở TC-22)
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-m3-loan-1" \
  -d "{\"memberId\":\"$NEW_MEM_ID\",\"bookId\":\"$BOOK_2\",\"loanDays\":14}"

curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-m3-loan-2" \
  -d "{\"memberId\":\"$NEW_MEM_ID\",\"bookId\":\"$BOOK_2\",\"loanDays\":14}"

# Mượn cuốn thứ 3 bằng MEM-003 -> 422 (vượt hạn mức; bản sao EJ-003 vẫn còn AVAILABLE)
curl -i -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-m3-loan-3" \
  -d "{\"memberId\":\"$NEW_MEM_ID\",\"bookId\":\"$BOOK_2\",\"loanDays\":14}"

# 2. Race condition: 2 request song song cùng mượn sách mới (chỉ có 1 bản sao DDIA-001)
curl -s -o /tmp/race1.json -w "REQ1 HTTP=%{http_code}\n" -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-race-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$NEW_BOOK_ID\",\"loanDays\":14}" &
curl -s -o /tmp/race2.json -w "REQ2 HTTP=%{http_code}\n" -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-race-02" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$NEW_BOOK_ID\",\"loanDays\":14}" &
wait
cat /tmp/race1.json; echo
cat /tmp/race2.json; echo
rm -f /tmp/race1.json /tmp/race2.json
```

* **Kỳ vọng**:
  * `MEM-003` mượn 2 lần đầu `201`, lần 3 `422 business-rule-violation`.
  * Hai request song song vào `NEW_BOOK_ID`: **đúng 1 request `201`** và **đúng 1 request `409`** (`out-of-stock`).

#### TC-11: Xem lịch sử phiếu mượn

```bash
curl -s "$BASE_URL/loans?memberId=$MEM_ACTIVE" | jq
```

* **Kỳ vọng**: HTTP `200 OK`, có đúng 2 phiếu `ACTIVE` (`BOOK_1` và `NEW_BOOK_ID`).

---

### Giai đoạn 3 — Tính năng 3: Gia Hạn Phiếu Mượn

#### TC-12: Gia hạn `LOAN_B1_ID` lần 1

```bash
curl -i -X PUT "$BASE_URL/loans/$LOAN_B1_ID/renew" \
  -H "X-Correlation-Id: trace-e2e-renew-01"
```

* **Kỳ vọng**: HTTP `200 OK`, echo `X-Correlation-Id: trace-e2e-renew-01`, `renewCount: 1`, `dueDate` tăng thêm 7 ngày.

#### TC-13: Gia hạn `LOAN_B1_ID` lần 2

```bash
LOAN_B1_DUE_DATE=$(curl -s -X PUT "$BASE_URL/loans/$LOAN_B1_ID/renew" \
  | tee /dev/stderr | jq -r '.dueDate')
echo "LOAN_B1_DUE_DATE=$LOAN_B1_DUE_DATE"
```

* **Kỳ vọng**: HTTP `200 OK`, `renewCount: 2`, `dueDate` tăng tổng cộng 14 ngày so với ban đầu.

#### TC-14: Gia hạn lần 3 & phiếu không tồn tại

```bash
curl -i -X PUT "$BASE_URL/loans/$LOAN_B1_ID/renew"
curl -i -X PUT "$BASE_URL/loans/99999999-9999-9999-9999-999999999999/renew"
```

* **Kỳ vọng**: Lần 1 `422 Unprocessable Entity` (`business-rule-violation`); lần 2 `404 Not Found` (`resource-not-found`).

---

### Giai đoạn 4 — Tính năng 4: Trả Sách Quá Hạn → Kafka → Tính Phạt → Thông Báo

#### TC-15: Trả `LOAN_B1_ID` giả lập trễ 3 ngày

```bash
LATE_RETURN=$(date -u -d "$LOAN_B1_DUE_DATE + 3 days" +"%Y-%m-%dT%H:%M:%SZ")
curl -i -X POST "$BASE_URL/loans/$LOAN_B1_ID/return" \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: trace-e2e-return-late-01" \
  -d "{\"simulatedReturnedAt\":\"$LATE_RETURN\"}"

# Kiểm tra bản sao Book 1 đã về AVAILABLE (1/1)
curl -s "$BASE_URL/inventory/books/$BOOK_1/availability" | jq
```

* **Kỳ vọng**: HTTP `200 OK`, echo `X-Correlation-Id: trace-e2e-return-late-01`, `status: "RETURNED"`; `BOOK_1` về `availableCopies: 1`.

#### TC-16: Xác minh Kafka End-to-End (`fine-service` + `notification-service`)

```bash
sleep 2
curl -s "$BASE_URL/fines?memberId=$MEM_ACTIVE" | jq
FINE_ID=$(curl -s "$BASE_URL/fines?memberId=$MEM_ACTIVE" | jq -r '.[0].id')
echo "FINE_ID=$FINE_ID"

curl -s "$BASE_URL/notifications?memberId=$MEM_ACTIVE" | jq

# Xác nhận processed_events đã ghi ở cả 2 service (chống xử lý trùng)
docker exec postgres psql -U fine_user -d fine_db -c "SELECT count(*) FROM processed_events;"
docker exec postgres psql -U notification_user -d notification_db -c "SELECT count(*) FROM processed_events;"
```

* **Kỳ vọng**:
  * `/fines` có 1 dòng: `overdueDays: 3`, `amount: 15000.00`, `status: "UNPAID"`, `paidAt: null`.
  * `/notifications` có 1 dòng: `type: "FINE_CREATED"`, `referenceId: "$FINE_ID"`, `status: "SENT"`, `correlationId: "trace-e2e-return-late-01"`.
  * `processed_events` ở cả `fine_db` và `notification_db` đều có `count >= 1`.

#### TC-17: Chặn trả trùng & gia hạn phiếu đã trả

```bash
curl -i -X POST "$BASE_URL/loans/$LOAN_B1_ID/return"
curl -i -X PUT "$BASE_URL/loans/$LOAN_B1_ID/renew"
```

* **Kỳ vọng**: Lần 1 `409 Conflict` (`state-conflict`); lần 2 `422 Unprocessable Entity` (`business-rule-violation`).

#### TC-18: Mượn & trả đúng hạn `BOOK_2` (`EJ-003`)

```bash
ONTIME_LOAN_ID=$(curl -s -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-ontime-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}" | jq -r '.loanId')

curl -i -X POST "$BASE_URL/loans/$ONTIME_LOAN_ID/return"
sleep 2

# Số lượng phí phạt của MEM_ACTIVE vẫn phải là 1
curl -s "$BASE_URL/fines?memberId=$MEM_ACTIVE" | jq 'length'
```

* **Kỳ vọng**: HTTP `200 OK`, số dòng phạt của `MEM_ACTIVE` vẫn là `1`.

---

### Giai đoạn 5 — Tính năng 5: Thanh Toán Phạt, Nhắc Hạn & Xem Thông Báo

#### TC-19: Thanh toán phí phạt mô phỏng

```bash
curl -i -X POST "$BASE_URL/fines/$FINE_ID/pay" \
  -H "X-Correlation-Id: trace-e2e-pay-01"
```

* **Kỳ vọng**: HTTP `200 OK`, echo `X-Correlation-Id: trace-e2e-pay-01`, `status: "PAID"`, `paidAt` khác `null`.

#### TC-20: Chặn thanh toán trùng & `fineId` không tồn tại

```bash
curl -i -X POST "$BASE_URL/fines/$FINE_ID/pay"
curl -i -X POST "$BASE_URL/fines/99999999-9999-9999-9999-999999999999/pay"
```

* **Kỳ vọng**: Lần 1 `409 Conflict` (`state-conflict`); lần 2 `404 Not Found` (`resource-not-found`).

#### TC-21: Kích hoạt nhắc hạn sắp đến hạn (`library.loan.due-soon`)

```bash
REMINDER_LOAN_ID=$(curl -s -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: e2e-reminder-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}" | jq -r '.loanId')
echo "REMINDER_LOAN_ID=$REMINDER_LOAN_ID"

curl -i -X POST "$BASE_URL/loans/trigger-due-reminders?withinDays=14" \
  -H "X-Correlation-Id: trace-e2e-due-soon"

sleep 2
curl -s "$BASE_URL/notifications?memberId=$MEM_ACTIVE" \
  | jq ".[] | select(.correlationId==\"trace-e2e-due-soon\" and .referenceId==\"$REMINDER_LOAN_ID\")"
```

* **Kỳ vọng**: HTTP `202 Accepted`, `dueSoonPublished: 4`, `overduePublished: 0`; thông báo trả về có `type: "LOAN_DUE_SOON"`, `status: "SENT"`, `correlationId: "trace-e2e-due-soon"`.

#### TC-22: Kích hoạt nhắc hạn quá hạn (`library.loan.overdue`) & chặn gia hạn quá hạn

```bash
# Giả lập phiếu REMINDER_LOAN_ID đã quá hạn 2 ngày
docker exec postgres psql -U circulation_user -d circulation_db \
  -c "UPDATE loans SET due_date = NOW() - INTERVAL '2 days' WHERE id = '$REMINDER_LOAN_ID';"

# Thử gia hạn phiếu quá hạn -> 422
curl -i -X PUT "$BASE_URL/loans/$REMINDER_LOAN_ID/renew"

# Gọi trigger với withinDays mặc định (2) -> chỉ khớp REMINDER_LOAN_ID
curl -i -X POST "$BASE_URL/loans/trigger-due-reminders" \
  -H "X-Correlation-Id: trace-e2e-overdue"

sleep 2
curl -s "$BASE_URL/notifications?memberId=$MEM_ACTIVE" \
  | jq ".[] | select(.correlationId==\"trace-e2e-overdue\" and .referenceId==\"$REMINDER_LOAN_ID\")"
```

* **Kỳ vọng**: Gia hạn trả `422`; trigger trả `202 Accepted` với `overduePublished: 1`, `dueSoonPublished: 0`; thông báo có `type: "LOAN_OVERDUE"`, `status: "SENT"`, `correlationId: "trace-e2e-overdue"`.

#### TC-23: Kiểm tra validation `400 Bad Request`

```bash
curl -i -X POST "$BASE_URL/loans/trigger-due-reminders?withinDays=-1"
curl -i "$BASE_URL/fines"
curl -i "$BASE_URL/notifications"
```

* **Kỳ vọng**: Cả 3 trả `400 Bad Request` chuẩn RFC 7807 (`https://library.local/errors/bad-request`).

---

### Giai đoạn 6 — Observability & Custom Prometheus Metrics

#### TC-24: Kiểm tra 4 Custom Metrics bắt buộc

```bash
docker exec circulation-service curl -fsS http://localhost:8083/actuator/prometheus | grep library_loans_created_total
docker exec circulation-service curl -fsS http://localhost:8083/actuator/prometheus | grep library_loans_returned_total
docker exec inventory-service curl -fsS http://localhost:8084/actuator/prometheus | grep library_inventory_reserve_conflicts_total
docker exec fine-service curl -fsS http://localhost:8085/actuator/prometheus | grep library_fines_calculated_total
```

* **Kỳ vọng** (chạy từ trạng thái container vừa khởi động / reset sạch):
  * `library_loans_created_total >= 6.0`
  * `library_loans_returned_total >= 2.0`
  * `library_inventory_reserve_conflicts_total >= 2.0`
  * `library_fines_calculated_total >= 1.0`
* *(Nếu bật thêm profile `--profile monitoring --profile logging`)*:
  * **Grafana** (`http://localhost:3000`): mở dashboard `Library Overview` xem đủ 4 counter nhảy số.
  * **Kibana** (`http://localhost:5601`): lọc `correlationId : "trace-e2e-return-late-01"` để xem chuỗi log xuyên 5 thành phần Gateway → Circulation → Inventory → Fine → Notification.
