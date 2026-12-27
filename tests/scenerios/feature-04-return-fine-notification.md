# Kịch Bản Kiểm Thử — Tính Năng 4: Trả Sách Quá Hạn → Kafka → Tính Phạt → Thông Báo

Tài liệu này hướng dẫn kiểm thử end-to-end **Tính năng 4** xuyên 5 thành phần:
`api-gateway` → `circulation-service` → `inventory-service` → **Kafka (`library.loan.returned`)** → `fine-service` → **Kafka (`library.fine.created`)** → `notification-service`, kèm truy vết 1 `X-Correlation-Id`.

---

## 1. Khởi chạy cụm local kèm Kafka, Fine & Notification

```bash
export COMPOSE="docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml"

# Build tuần tự các service có thay đổi Kafka
$COMPOSE build circulation-service
$COMPOSE build fine-service
$COMPOSE build notification-service

# Bật full stack (PostgreSQL + Kafka + kafka-init + 6 services + API Gateway)
$COMPOSE up -d
```

Kiểm tra `kafka-init` đã tạo đủ 6 topic và các service đều `UP`:

```bash
docker exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list
curl -fsS http://localhost:8080/actuator/health/readiness | jq
docker exec circulation-service curl -fsS http://localhost:8083/actuator/health/readiness | jq
docker exec fine-service curl -fsS http://localhost:8085/actuator/health/readiness | jq
docker exec notification-service curl -fsS http://localhost:8086/actuator/health/readiness | jq
```

### 1.2. Reset dữ liệu sạch trước khi test Tính năng 4

Nếu đã chạy test Tính năng 2/3 trước đó, dữ liệu còn tồn (phiếu mượn `ACTIVE`, bản sao `BORROWED`, `idempotency_keys`, bản sao test thêm...) có thể làm lệch kết quả của Tính năng 4.

**Cách 1 — Reset nhanh bằng SQL (không cần restart, giữ nguyên seed data):**

```bash
# 1. Trả toàn bộ bản sao seed về AVAILABLE và xóa bản sao tạo thêm khi test
docker exec postgres psql -U inventory_user -d inventory_db \
  -c "UPDATE book_copies SET status = 'AVAILABLE', updated_at = NOW(); DELETE FROM book_copies WHERE copy_code NOT IN ('CA-001','EJ-001','EJ-002','EJ-003');"

# 2. Xóa toàn bộ phiếu mượn & idempotency keys
docker exec postgres psql -U circulation_user -d circulation_db \
  -c "TRUNCATE TABLE loans, idempotency_keys;"

# 3. Xóa toàn bộ phí phạt & processed events
docker exec postgres psql -U fine_user -d fine_db \
  -c "TRUNCATE TABLE fines, processed_events;"

# 4. Xóa toàn bộ thông báo & processed events
docker exec postgres psql -U notification_user -d notification_db \
  -c "TRUNCATE TABLE notifications, processed_events;"

# 5. Đảm bảo thành viên test vẫn ở trạng thái ACTIVE
docker exec postgres psql -U member_user -d member_db \
  -c "UPDATE members SET card_status = 'ACTIVE' WHERE id = '20000000-0000-0000-0000-000000000001';"
```

**Cách 2 — Reset toàn bộ volume Docker (khởi tạo lại từ đầu):**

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
| **TC-01** | Mượn Book 1 (`loanDays: 7`) rồi trả trễ 3 ngày với `X-Correlation-Id: trace-f4-001` | `200 OK`, `status=RETURNED`, echo `X-Correlation-Id`, Book 1 về `availableCopies: 1` |
| **TC-02** | Xác minh `fine-service` tự sinh phí phạt từ Kafka | Bảng `fines` có 1 dòng: `overdue_days=3`, `amount=15000.00`, `status=UNPAID` |
| **TC-03** | Xác minh `notification-service` tự lưu thông báo cùng `correlation_id` | Bảng `notifications` có 1 dòng: `type=FINE_CREATED`, `correlation_id=trace-f4-001`, `status=SENT` |
| **TC-04** | Trả lại đúng phiếu đó lần 2 | `409 Conflict` (`state-conflict`), không phát sinh phạt trùng |
| **TC-05** | Mượn & trả đúng hạn Book 2 | `200 OK`, không tạo dòng phạt mới trong `fines` |
| **TC-06** | Kiểm tra Prometheus counters thực tế | `library_loans_returned_total` & `library_fines_calculated_total` tăng |

---

## 4. Chi tiết từng Test Case

### TC-01: Mượn & trả sách quá hạn 3 ngày (`simulatedReturnedAt`)

```bash
# 1. Mượn Book 1 (7 ngày)
LOAN_ID=$(curl -s -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-f4-loan-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_1\",\"loanDays\":7}" \
  | tee /dev/stderr | jq -r '.loanId')

DUE_DATE=$(curl -s "$BASE_URL/loans?memberId=$MEM_ACTIVE" | jq -r ".[] | select(.loanId==\"$LOAN_ID\") | .dueDate")
echo "LOAN_ID=$LOAN_ID DUE_DATE=$DUE_DATE"

# 2. Tính mốc trễ 3 ngày và gọi trả sách
LATE_RETURN=$(date -u -d "$DUE_DATE + 3 days" +"%Y-%m-%dT%H:%M:%SZ")
curl -i -X POST "$BASE_URL/loans/$LOAN_ID/return" \
  -H "Content-Type: application/json" \
  -H "X-Correlation-Id: trace-f4-001" \
  -d "{\"simulatedReturnedAt\":\"$LATE_RETURN\"}"

# 3. Kiểm tra bản sao Book 1 đã về AVAILABLE (1/1)
curl -s "$BASE_URL/inventory/books/$BOOK_1/availability" | jq
```

* **Kỳ vọng**: HTTP `200 OK`, echo `X-Correlation-Id: trace-f4-001`, `status: "RETURNED"`; `availableCopies: 1`.

### TC-02: Kiểm tra phí phạt tự sinh trong `fine_db`

```bash
sleep 2
docker exec postgres psql -U fine_user -d fine_db \
  -c "SELECT id, loan_id, member_id, overdue_days, amount, status FROM fines WHERE loan_id = '$LOAN_ID';"
docker exec postgres psql -U fine_user -d fine_db \
  -c "SELECT count(*) FROM processed_events;"
```

* **Kỳ vọng**: `overdue_days = 3`, `amount = 15000.00`, `status = UNPAID`.

### TC-03: Kiểm tra thông báo & `correlation_id` trong `notification_db`

```bash
docker exec postgres psql -U notification_user -d notification_db \
  -c "SELECT id, member_id, type, reference_id, status, correlation_id, message FROM notifications WHERE correlation_id = 'trace-f4-001';"
```

* **Kỳ vọng**: có đúng 1 dòng với `type = FINE_CREATED`, `status = SENT`, `correlation_id = trace-f4-001`, nội dung chứa `15000.00 VND`.

*(Khi bật profile `--profile logging`, vào Kibana `http://localhost:5601` lọc `correlationId : "trace-f4-001"` sẽ thấy chuỗi log nối liền xuyên suốt từ Gateway → Circulation → Inventory → Fine → Notification.)*

### TC-04: Trả lại phiếu đã trả (chặn trùng `409 Conflict`)

```bash
curl -i -X POST "$BASE_URL/loans/$LOAN_ID/return" \
  -H "Content-Type: application/json"
```

* **Kỳ vọng**: HTTP `409 Conflict`, `type: "https://library.local/errors/state-conflict"`.

### TC-05: Trả đúng hạn không phát sinh phí phạt

```bash
ONTIME_LOAN_ID=$(curl -s -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-f4-ontime-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}" | jq -r '.loanId')

curl -i -X POST "$BASE_URL/loans/$ONTIME_LOAN_ID/return"
sleep 2

docker exec postgres psql -U fine_user -d fine_db \
  -c "SELECT count(*) FROM fines WHERE loan_id = '$ONTIME_LOAN_ID';"
```

* **Kỳ vọng**: HTTP `200 OK`, số dòng phạt của `ONTIME_LOAN_ID` là `0`.

### TC-06: Kiểm tra Custom Prometheus Metrics

```bash
docker exec circulation-service curl -fsS http://localhost:8083/actuator/prometheus | grep library_loans_returned_total
docker exec fine-service curl -fsS http://localhost:8085/actuator/prometheus | grep library_fines_calculated_total
```

* **Kỳ vọng**: `library_loans_returned_total >= 2.0`, `library_fines_calculated_total >= 1.0`.
