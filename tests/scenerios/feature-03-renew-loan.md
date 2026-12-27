# Kịch Bản Kiểm Thử — Tính Năng 3: Gia Hạn Phiếu Mượn

Tài liệu này tổng hợp bộ kịch bản test thủ công cho **Tính năng 3** (`PUT /api/v1/loans/{loanId}/renew` tại `circulation-service`), chạy xuyên qua API Gateway (`http://localhost:8080/api/v1`) trên PostgreSQL 16 thật.

---

## 1. Điều kiện tiên quyết & Chuẩn bị biến

### 1.1. Kiểm tra cụm đang chạy và sẵn sàng (`UP`)

```bash
curl -fsS http://localhost:8080/actuator/health/readiness | jq
docker exec member-service curl -fsS http://localhost:8082/actuator/health/readiness | jq
docker exec circulation-service curl -fsS http://localhost:8083/actuator/health/readiness | jq
docker exec inventory-service curl -fsS http://localhost:8084/actuator/health/readiness | jq
```

*(Lưu ý)* Nếu vừa cập nhật code `circulation-service`, hãy rebuild và bật lại riêng container này:

```bash
docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml build circulation-service

docker compose --env-file .env \
  -f infra/docker/docker-compose.base.yml \
  -f infra/docker/docker-compose.local.yml up -d --no-deps circulation-service
```

### 1.2. Thiết lập biến môi trường

```bash
export BASE_URL="http://localhost:8080/api/v1"
export BOOK_2="10000000-0000-0000-0000-000000000002"    # Effective Java (3 bản sao: EJ-001..003)
export MEM_ACTIVE="20000000-0000-0000-0000-000000000001"    # MEM-001 (ACTIVE, max 5)
```

---

## 2. Bảng tóm tắt 7 Test Cases

| Mã TC | Kịch bản kiểm thử | Kết quả kỳ vọng |
| :--- | :--- | :--- |
| **TC-01** | Tạo phiếu mượn mới (`loanDays: 7`) để chuẩn bị gia hạn | `201 Created`, `renewCount=0` |
| **TC-02** | Gia hạn lần 1 phiếu `ACTIVE` chưa quá hạn | `200 OK`, `renewCount=1`, `dueDate` +7 ngày, echo `X-Correlation-Id` |
| **TC-03** | Gia hạn lần 2 phiếu `ACTIVE` chưa quá hạn | `200 OK`, `renewCount=2`, `dueDate` +14 ngày so với ban đầu |
| **TC-04** | Gia hạn lần 3 (vượt giới hạn tối đa 2 lần) | `422 Unprocessable Content` (`business-rule-violation`) |
| **TC-05** | Gia hạn phiếu đã quá hạn (`due_date < NOW()`) | `422 Unprocessable Content` (`business-rule-violation`) |
| **TC-06** | Gia hạn `loanId` không tồn tại / UUID sai định dạng | `404` (`resource-not-found`) / `400` (`bad-request`) |
| **TC-07** | Kiểm tra lại lịch sử phiếu mượn (`GET /api/v1/loans`) | `200 OK`, `dueDate` & `renewCount=2` khớp với lần gia hạn cuối |

---

## 3. Chi tiết từng Test Case

### TC-01: Tạo phiếu mượn mới làm dữ liệu đầu vào
* **Mục tiêu**: Tạo 1 phiếu mượn `ACTIVE` thời hạn 7 ngày và lưu `LOAN_ID`.

```bash
LOAN_ID=$(curl -s -X POST "$BASE_URL/loans" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: tc-renew-seed-01" \
  -d "{\"memberId\":\"$MEM_ACTIVE\",\"bookId\":\"$BOOK_2\",\"loanDays\":7}" \
  | tee /dev/stderr | jq -r '.loanId')
echo "LOAN_ID=$LOAN_ID"
```

* **Kỳ vọng**: HTTP `201 Created`, `status: "ACTIVE"`, `renewCount: 0`. Ghi lại giá trị `dueDate` ban đầu.

### TC-02: Gia hạn lần 1 phiếu `ACTIVE`
* **Mục tiêu**: Xác minh `dueDate` cộng đúng 7 ngày, `renewCount` tăng `0 -> 1`, echo `X-Correlation-Id`.

```bash
curl -s -i -X PUT "$BASE_URL/loans/$LOAN_ID/renew" \
  -H "X-Correlation-Id: corr-renew-01"
```

* **Kỳ vọng**: HTTP `200 OK`, header `X-Correlation-Id: corr-renew-01`, `renewCount: 1`, `dueDate` tăng đúng 7 ngày so với TC-01.

### TC-03: Gia hạn lần 2 phiếu `ACTIVE`
* **Mục tiêu**: Xác minh gia hạn lần cuối hợp lệ (`renewCount: 1 -> 2`).

```bash
curl -s -i -X PUT "$BASE_URL/loans/$LOAN_ID/renew" \
  -H "X-Correlation-Id: corr-renew-02"
```

* **Kỳ vọng**: HTTP `200 OK`, header `X-Correlation-Id: corr-renew-02`, `renewCount: 2`, `dueDate` tăng thêm 7 ngày (tổng +14 ngày so với ban đầu).

### TC-04: Gia hạn lần 3 (vượt giới hạn tối đa 2 lần)
* **Mục tiêu**: Đảm bảo hệ thống chặn gia hạn quá 2 lần.

```bash
curl -i -X PUT "$BASE_URL/loans/$LOAN_ID/renew" \
  -H "X-Correlation-Id: corr-renew-03"
```

* **Kỳ vọng**: HTTP `422 Unprocessable Content`, `type: "https://library.local/errors/business-rule-violation"`, `detail` báo đã đạt giới hạn tối đa `(2)`.

### TC-05: Gia hạn phiếu đã quá hạn
* **Mục tiêu**: Xác minh không cho phép gia hạn khi `NOW() > due_date`.

```bash
# Chỉnh thử due_date của 1 phiếu test về quá khứ trực tiếp trong DB local
docker exec postgres psql -U circulation_user -d circulation_db \
  -c "UPDATE loans SET due_date = NOW() - INTERVAL '1 day', renew_count = 0 WHERE id = '$LOAN_ID';"

curl -i -X PUT "$BASE_URL/loans/$LOAN_ID/renew"
```

* **Kỳ vọng**: HTTP `422 Unprocessable Content`, `type: "https://library.local/errors/business-rule-violation"`, `detail` báo phiếu đã quá hạn (`already overdue`).

### TC-06: Gia hạn `loanId` không tồn tại / UUID sai định dạng
* **Mục tiêu**: Xác minh mapping lỗi `404` và `400` chuẩn RFC 7807.

```bash
# Không tồn tại -> 404
curl -i -X PUT "$BASE_URL/loans/99999999-9999-9999-9999-999999999999/renew"

# Sai định dạng UUID -> 400
curl -i -X PUT "$BASE_URL/loans/invalid-uuid/renew"
```

* **Kỳ vọng**: Request 1 trả `404 Not Found` (`resource-not-found`); Request 2 trả `400 Bad Request` (`bad-request`).

### TC-07: Kiểm tra lại lịch sử phiếu mượn (`circulation-service` là nguồn chân lý)
* **Mục tiêu**: Xác minh `GET /api/v1/loans?memberId=...` phản ánh đúng `dueDate` và `renewCount` mới nhất sau gia hạn.

```bash
# (Tùy chọn) Khôi phục due_date nếu vừa test TC-05
curl -s "$BASE_URL/loans?memberId=$MEM_ACTIVE" | jq
```

* **Kỳ vọng**: HTTP `200 OK`, trả về danh sách phiếu mượn của `MEM-001` với `dueDate` và `renewCount` lưu bền vững trong `circulation_db`.
