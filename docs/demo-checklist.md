# Checklist 6 Kịch Bản Demo Bắt Buộc — 05_Library_Management

Dùng checklist này để diễn tập và chuẩn bị minh chứng trước buổi bảo vệ.

- [ ] **Kịch bản 1 — CI chặn lỗi test**
  - Tạo nhánh `feature/demo-ci-gate`, cố ý sửa sai assert trong một unit test (ví dụ `services/catalog-service/src/test/java/org/example/catalogservice/api/BookStubControllerTest.java` hoặc test nghiệp vụ tương ứng).
  - Mở PR vào `develop`, xác nhận workflow `CI - Build, Test & Security Scan` (`ci-gate`) báo đỏ, chặn nút Merge và tải được test report artifact.
  - Sửa lại assert đúng → push → CI xanh → Merge vào `develop`.

- [ ] **Kịch bản 2 — CD push GHCR & Deploy tự động lên Staging VPS**
  - Sau khi PR merge vào `develop`, theo dõi workflow `CD - Push GHCR & Deploy to Staging`.
  - Xác nhận image tag bất biến `sha-<7chars>` xuất hiện trên GHCR.
  - Xác nhận `deploy.sh` SSH triển khai thành công lên Staging VPS và `smoke-test.sh` báo `PASS`.

- [ ] **Kịch bản 3 — Quan sát Metrics thực trên Grafana**
  - Chạy bộ `tests/postman/library-e2e.postman_collection.json` (50–100 request).
  - Mở Grafana (`http://<host>:3000`) → dashboard **Library System Overview** và **Library Service Detail** (`$application`).
  - Xác nhận RPS, p50/p95/p99 latency và custom metrics (`library_loans_created_total`, `library_loans_returned_total`, `library_fines_calculated_total`) tăng thực.

- [ ] **Kịch bản 4 — Truy vết Correlation ID trên Kibana**
  - Lấy giá trị `X-Correlation-Id` từ header trả về của Postman/curl.
  - Mở Kibana Discover (`http://<host>:5601`), chọn index `library-logs-*`, lọc: `correlationId : "<UUID>"`.
  - Xác nhận thấy chuỗi log theo đúng thứ tự thời gian xuyên các service.

- [ ] **Kịch bản 5 — Mô phỏng Service Down, Cảnh báo & Khôi phục**
  - Chạy `./infra/scripts/simulate-incident.sh stop inventory-service`.
  - Đợi ~30s, xác nhận cảnh báo `ServiceDown` bắn trong Prometheus/Alertmanager, Grafana báo đỏ `inventory-service` và log lỗi xuất hiện trên Kibana.
  - Chạy `./infra/scripts/simulate-incident.sh start inventory-service` và xác nhận cảnh báo tự chuyển `RESOLVED`.

- [ ] **Kịch bản 6 — Deploy bản lỗi & Rollback**
  - Triển khai có kiểm soát một bản dựng làm `/actuator/health/readiness` trả lỗi (hoặc smoke test fail).
  - Xác nhận `deploy.sh` tự động gọi `rollback.sh` đưa hệ thống về `.previous_tag` (hoặc kích hoạt `.github/workflows/rollback.yml` qua `workflow_dispatch`) và `smoke-test.sh` PASS trở lại.
