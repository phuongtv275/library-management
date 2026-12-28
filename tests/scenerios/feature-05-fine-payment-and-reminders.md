# Kịch Bản Kiểm Thử — Tính Năng 5: Tra Cứu/Thanh Toán Phạt, Xem Thông Báo & Nhắc Hạn

Tài liệu này hướng dẫn kiểm thử end-to-end **Tính năng 5**:
- Tra cứu & thanh toán phí phạt mô phỏng tại `fine-service` (`GET /api/v1/fines`, `POST /api/v1/fines/{fineId}/pay`)
- Kích hoạt nhắc hạn thủ công tại `circulation-service` (`POST /api/v1/loans/trigger-due-reminders?withinDays=2`) → **Kafka (`library.loan.due-soon` / `library.loan.overdue`)** → `notification-service`
- Xem lịch sử thông báo tại `notification-service` (`GET /api/v1/notifications?memberId=...`)

---

## 1. Build & khởi chạy cụm local

```bash
export COMPOSE="docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml"

# Build tuần tự các service có thay đổi ở Tính năng 5
$COMPOSE build circulation-service
$COMPOSE build fine-service
$COMPOSE build notification-service

# Khởi động / cập nhật stack
$COMPOSE up -d
```

Kiểm tra health readiness:

```bash
curl -fsS http://localhost:8080/actuator/health/readiness | jq
docker exec circulation-service curl -fsS http://localhost:8083/actuator/health/readiness | jq
docker exec fine-service curl -fsS http://localhost:8085/actuator/health/readiness | jq
docker exec notification-service curl -fsS http://localhost:8086/actuator/health/readiness | jq
```

### 1.2. Reset dữ liệu sạch trước khi test Tính năng 5

**Cách 1 — Reset nhanh bằng SQL (giữ nguyên seed data):**

```bash
docker exec postgres psql -U inventory_user -d inventory_db \
  -c "UPDATE book_copies SET status = 'AVAILABLE', updated_at = NOW(); DELETE FROM book_copies WHERE copy_code NOT IN ('CA-001','EJ-001','EJ-002','EJ-003');"
docker exec postgres psql -U circulation_user -d circulation_db \
  -c "TRUNCATE TABLE loans, idempotency_keys;"
docker exec postgres psql -U fine_user -d fine_db \
  -c "TRUNCATE TABLE fines, processed_events;"
docker exec postgres psql -U notification_user -d notification_db \
  -c "TRUNCATE TABLE notifications, processed_events;"
docker exec postgres psql -U member_user -d member_db \
  -c "UPDATE members SET card_status = 'ACTIVE' WHERE id = '20000000-0000-0000-0000-000000000001';"
```

**Cách 2 — Reset toàn bộ volume Docker:**

```bash
$COMPOSE down -v && $COMPOSE up -d
```

---

## 2. Thiết lập biến môi trường

```bash
export BASE_URL="http://localhost:8080/api/v1"
export BOOK_1="10000000-0000-0000-0000-000000000001"    # Clean Architecture (CA-001)
export BOOK_2="10000000-0000-0000-0000-000000000002"    # Effective Java (EJ-001..003)
export MEM_ACTIVE="20000000-0000-0000-0000-000000000001"
```

---

## 3. Bảng tóm tắt 6 Test Cases

| Mã TC | Kịch bản kiểm thử | Kết quả kỳ vọng |
| :--- | :--- | :--- |
| **TC-01** | Tra cứu phí phạt sau khi trả trễ hạn (`GET /api/v1/fines?memberId=`) | `200 OK`, có 1 dòng `UNPAID`, `amount=15000.00` |
| **TC-02** | Thanh toán phí phạt mô phỏng (`POST /api/v1/fines/{fineId}/pay`) | `200 OK`, `status=PAID`, `paidAt` khác `null` |
| **TC-03** | Thanh toán trùng lần 2 & `fineId` không tồn tại | `409 Conflict` (`state-conflict`) & `404 Not Found` (`resource-not-found`) |
| **TC-04** | Kích hoạt nhắc hạn sắp đến hạn (`withinDays=14`) | `202 Accepted`, `dueSoonPublished=1`, `GET /notifications` có `LOAN_DUE_SOON` đúng `trace-f5-due-soon` |
| **TC-05** | Kích hoạt nhắc hạn quá hạn (mặc định `withinDays=2`) | `202 Accepted`, `overduePublished=1`, `GET /notifications` có `LOAN_OVERDUE` đúng `trace-f5-overdue` |
| **TC-06** | Kiểm tra lỗi validation `400 Bad Request` | `withinDays=-1` và thiếu `memberId` trên `/fines`, `/notifications` trả `400` chuẩn RFC 7807 |

---

## 4. Chi tiết từng Test Case

### TC-01: Tạo phí phạt quá hạn & tra cứu qua API

```bash
# Mượn & trả trễ 3 ngày Book 1
LOAN_ID=$(curl -s -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-f5-loan-fine-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}" | jq -r '.loanId')

DUE_DATE=$(curl -s "$BASE_URL/loans?memberId=$MEM_ACTIVE" | jq -r ".[] | select(.loanId==\"$LOAN_ID\") | .dueDate")
LATE_RETURN=$(date -u -d "$DUE_DATE + 3 days" +"%Y-%m-%dT%H:%M:%SZ")

curl -s -X POST "$BASE_URL/loans/$LOAN_ID/return" \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: trace-f5-fine-01" \
  -d "{\"simulatedReturnedAt\":\"$LATE_RETURN\"}" | jq

sleep 2
curl -s "$BASE_URL/fines?memberId=$MEM_ACTIVE" | jq
FINE_ID=$(curl -s "$BASE_URL/fines?memberId=$MEM_ACTIVE" | jq -r '.[0].id')
echo "FINE_ID=$FINE_ID"
```

* **Kỳ vọng**: HTTP `200 OK`, trả về mảng có 1 phiếu phạt `overdueDays: 3`, `amount: 15000.00`, `status: "UNPAID"`, `paidAt: null`.

### TC-02: Thanh toán phí phạt mô phỏng

```bash
curl -i -X POST "$BASE_URL/fines/$FINE_ID/pay" \
  -H "X-Correlation-Id: trace-f5-pay-01"
```

* **Kỳ vọng**: HTTP `200 OK`, echo `X-Correlation-Id: trace-f5-pay-01`, `status: "PAID"`, `paidAt` có timestamp ISO-8601.

### TC-03: Chặn thanh toán trùng & `fineId` không tồn tại

```bash
# Thanh toán lại lần 2 -> 409 Conflict
curl -i -X POST "$BASE_URL/fines/$FINE_ID/pay"

# ID không tồn tại -> 404 Not Found
curl -i -X POST "$BASE_URL/fines/99999999-9999-9999-9999-999999999999/pay"
```

* **Kỳ vọng**: Lần 1 trả `409 Conflict` (`https://library.local/errors/state-conflict`); lần 2 trả `404 Not Found` (`https://library.local/errors/resource-not-found`).

### TC-04: Kích hoạt nhắc hạn sắp đến hạn (`library.loan.due-soon`)

```bash
# Mượn Book 2 hạn 7 ngày (còn ACTIVE)
DUE_SOON_LOAN_ID=$(curl -s -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-f5-due-soon-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}" | jq -r '.loanId')
echo "DUE_SOON_LOAN_ID=$DUE_SOON_LOAN_ID"

# Kích hoạt nhắc hạn trong 14 ngày
curl -i -X POST "$BASE_URL/loans/trigger-due-reminders?withinDays=14" \
  -H "X-Correlation-Id: trace-f5-due-soon"

sleep 2
curl -s "$BASE_URL/notifications?memberId=$MEM_ACTIVE" | jq
```

* **Kỳ vọng**: HTTP `202 Accepted`, `dueSoonPublished: 1`, `overduePublished: 0`; trong `/notifications` có bản ghi `type: "LOAN_DUE_SOON"`, `referenceId: "$DUE_SOON_LOAN_ID"`, `correlationId: "trace-f5-due-soon"`, `status: "SENT"`.

### TC-05: Kích hoạt nhắc hạn quá hạn (`library.loan.overdue`)

```bash
# Giả lập phiếu vừa mượn đã quá hạn 2 ngày trong circulation_db
docker exec postgres psql -U circulation_user -d circulation_db \
  -c "UPDATE loans SET due_date = NOW() - INTERVAL '2 days' WHERE id = '$DUE_SOON_LOAN_ID';"

# Gọi trigger với withinDays mặc định (2)
curl -i -X POST "$BASE_URL/loans/trigger-due-reminders" \
  -H "X-Correlation-Id: trace-f5-overdue"

sleep 2
curl -s "$BASE_URL/notifications?memberId=$MEM_ACTIVE" | jq
```

* **Kỳ vọng**: HTTP `202 Accepted`, `overduePublished: 1`, `dueSoonPublished: 0`; trong `/notifications` có bản ghi `type: "LOAN_OVERDUE"`, `referenceId: "$DUE_SOON_LOAN_ID"`, `correlationId: "trace-f5-overdue"`, `status: "SENT"`.

### TC-06: Kiểm tra validation `400 Bad Request`

```bash
curl -i -X POST "$BASE_URL/loans/trigger-due-reminders?withinDays=-1"
curl -i "$BASE_URL/fines"
curl -i "$BASE_URL/notifications"
```

* **Kỳ vọng**: Cả 3 request đều trả HTTP `400 Bad Request` chuẩn RFC 7807 (`type: "https://library.local/errors/bad-request"`).
