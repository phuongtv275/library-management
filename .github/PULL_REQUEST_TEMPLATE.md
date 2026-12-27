## Mô tả thay đổi
- Tóm tắt ngắn gọn mục tiêu của PR và liên kết Issue (nếu có): Refs #<issue_id>

## Phạm vi ảnh hưởng
- [ ] api-gateway
- [ ] catalog-service / member-service / circulation-service / inventory-service / fine-service / notification-service
- [ ] libs/common-observability
- [ ] infra / CI-CD / Monitoring / Logging

## Cách kiểm thử
- Lệnh đã chạy local (ví dụ: `./gradlew :services:circulation-service:check`):
- Kết quả / minh chứng (nếu thay đổi API hoặc Dashboard):

## Checklist trước khi gửi Review
- [ ] Code tuân thủ Checkstyle và pass toàn bộ Unit/Integration Tests
- [ ] Không commit mật khẩu, token, file `.env` hay in dữ liệu nhạy cảm ra log
- [ ] API/Event mới có truyền `X-Correlation-Id` và không vi phạm ranh giới DB
- [ ] Đã cập nhật tài liệu (`docs/` hoặc `.env.example`) nếu có thay đổi cấu hình
