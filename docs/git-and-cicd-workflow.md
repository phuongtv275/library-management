# Quy Trình Git, Git Convention & Luồng CI/CD — 05_Library_Management

Tài liệu này quy định thống nhất cách tổ chức nhánh Git, quy ước đặt tên nhánh/commit/Pull Request và chi tiết từng bước của hệ thống CI/CD cho dự án **Hệ thống quản lý thư viện (05_Library_Management)**.

---

## 1. Cách Tổ chức Git & Chiến lược Phân nhánh

Dự án sử dụng mô hình **Monorepo** kết hợp chiến lược phân nhánh **Environment-Based Gitflow tinh gọn** gồm 2 nhánh dài hạn (`main`, `develop`) và các nhánh ngắn hạn theo tác vụ (`feature/*`, `fix/*`, `ops/*`, `hotfix/*`).

### 1.1. Sơ đồ Luồng Phân nhánh

```mermaid
flowchart LR
    subgraph DevFlow["Luồng phát triển & Staging"]
        DEV1["develop (Integration/Staging)"] -->|"Tách nhánh"| FEAT["feature/circulation/loan-api"]
        DEV1 -->|"Tách nhánh"| OPS["ops/ci-trivy-scan"]
        FEAT -->|"PR + CI Gate + Self-Review (Squash Merge)"| DEV2["develop (Đã tích hợp)"]
        OPS -->|"PR + CI Gate + Self-Review (Squash Merge)"| DEV2
        DEV2 -->|"Auto CD (push, ignore docs)"| GHCR["GHCR (sha-7chars) -> Staging VPS"]
    end

    subgraph ProdFlow["Luồng phát hành Production"]
        DEV2 -->|"Release PR + Full CI + Self-Review (Merge Commit)"| MAIN["main (Production - CI only)"]
    end

    subgraph Emergency["Luồng sửa lỗi khẩn cấp"]
        MAIN -->|"Tách khẩn cấp"| HF["hotfix/inventory-copy-lock"]
        HF -->|"PR + CI Pass"| MAIN
        HF -.->|"Back-merge đồng bộ"| DEV2
    end
```

### 1.2. Vai trò và Quy tắc Từng Loại Nhánh

| Loại nhánh | Tách từ | Merge vào | Vòng đời | Mục đích & Kích hoạt CI/CD |
| :--- | :--- | :--- | :--- | :--- |
| `main` | Khởi tạo | Không xóa | Dài hạn | **Production**: Chỉ chứa mã nguồn đã kiểm thử ổn định. Hiện tại chạy full CI (`build-test-scan` cả 7 services + `common-observability`) khi merge `main` (chưa kích hoạt CD Production) |
| `develop` | `main` | `main` (qua Release PR) | Dài hạn | **Development / Staging Integration**: Nhánh tích hợp chính; mọi merge (`push`) vào `develop` (trừ `docs/**`, `**/*.md`) tự động chạy thẳng **`cd-deploy.yml` Deploy lên Staging VPS** với tag bất biến `sha-<7chars>` |
| `feature/<scope>/<mo-ta>` | `develop` | `develop` | Ngắn hạn (xóa sau merge) | Phát triển tính năng mới (ví dụ: `feature/circulation/loan-idempotency`) |
| `fix/<scope>/<mo-ta>` | `develop` | `develop` | Ngắn hạn (xóa sau merge) | Sửa lỗi phát hiện trong quá trình phát triển trên `develop` (ví dụ: `fix/fine/overdue-calc`) |
| `ops/<mo-ta>` | `develop` | `develop` | Ngắn hạn (xóa sau merge) | Thay đổi hạ tầng DevOps: Dockerfile, Compose, GitHub Actions, Prometheus, Grafana, EFK |
| `hotfix/<mo-ta>` | `main` | `main` và `develop` | Ngắn hạn (xóa sau merge) | Sửa lỗi nghiêm trọng trên Production cần phát hành gấp; sau khi merge `main` phải back-merge ngay về `develop` |

### 1.3. Cấu hình Branch Protection Rules (Bắt buộc trên GitHub)

Áp dụng cho cả hai nhánh `main` và `develop` trong **Settings → Branches → Branch protection rules**:

* **Cấm push trực tiếp**: Bật `Require a pull request before merging` (kể cả với Admin nếu muốn chứng minh kỷ luật tuyệt đối).
* **Self-Review (Solo Dev)**: Không yêu cầu reviewer bên ngoài approve (đặt `Required approvals = 0` trong Branch Protection vì GitHub không cho phép tác giả tự bấm Approve PR của chính mình; tắt `Require review from Code Owners`). Tác giả tự review diff và xác nhận checklist trước khi merge.
* **Bắt buộc CI Pass**: Bật `Require status checks to pass before merging` và chọn bắt buộc job tổng **`ci-gate`** (gom kết quả `build-test-scan`, Checkstyle, Unit/Integration Test, Trivy Scan và kiểm tra cú pháp `infra/` để tránh kẹt PR khi `dorny/paths-filter` skip matrix).
* **Cấm phá lịch sử**: Không cho phép `force push` và không cho phép xóa nhánh `main`/`develop`.
* **Quy tắc Merge**:
  * Merge `feature/*`, `fix/*`, `ops/*` vào `develop`: Dùng **Squash and Merge** để mỗi PR gọn thành 1 commit sạch trên `develop`.
  * Merge `develop` vào `main`: Dùng **Create a merge commit** để giữ rõ lịch sử phân kỳ và mốc phát hành giữa `develop` và `main`.

---

## 2. Git Convention (Nhánh, Commit, PR & Tag)

### 2.1. Quy ước Đặt tên Nhánh

Cú pháp bắt buộc: `<type>/<scope>/<short-kebab-description>` (hoặc `<type>/<short-kebab-description>` cho `ops`/`hotfix`).

* Chỉ dùng chữ thường (`a-z`), chữ số (`0-9`) và dấu gạch nối (`-`).
* Không dùng dấu tiếng Việt, khoảng trắng hay gạch dưới (`_`).
* Ví dụ chuẩn:
  * `feature/inventory/pessimistic-locking`
  * `feature/circulation/return-event-publisher`
  * `fix/fine/duplicate-event-idempotency`
  * `ops/grafana-service-dashboard`
  * `hotfix/gateway-correlation-header`

### 2.2. Quy ước Commit Message (Conventional Commits)

Mọi commit và tiêu đề PR bắt buộc tuân theo chuẩn **Conventional Commits**:

```text
<type>(<scope>): <mô tả ngắn gọn ở thì hiện tại, không chấm cuối câu>

[Body tùy chọn: giải thích TẠI SAO thay đổi, không chỉ lặp lại code]

[Footer tùy chọn: Refs: #14 hoặc BREAKING CHANGE: ...]
```

| `<type>` | Ý nghĩa | `<scope>` chuẩn trong Monorepo |
| :--- | :--- | :--- |
| `feat` | Thêm tính năng nghiệp vụ mới | `gateway`, `catalog`, `member`, `circulation`, `inventory`, `fine`, `notification` |
| `fix` | Sửa lỗi ứng dụng hoặc dữ liệu | Tên service bị ảnh hưởng hoặc `obs` (`common-observability`) |
| `ops` | Thay đổi Docker, Compose, Prometheus, Grafana, EFK, Scripts | `docker`, `monitoring`, `logging`, `infra`, `scripts` |
| `ci` | Thay đổi GitHub Actions workflows (`.github/workflows/*`) | `ci`, `cd`, `trivy`, `rollback` |
| `test` | Chỉ thêm hoặc sửa Unit Test / Integration Test / Postman | Tên service hoặc `e2e` |
| `refactor` | Tái cấu trúc code không đổi hành vi nghiệp vụ | Tên service hoặc `obs` |
| `docs` | Cập nhật `README.md`, `docs/*.md`, sơ đồ | `docs`, `readme`, `architecture` |
| `chore` | Cập nhật dependency Gradle, `.gitignore`, config phụ trợ | `gradle`, `repo` |

**Ví dụ Commit ĐÚNG vs. SAI:**

* **ĐÚNG**: `feat(inventory): add pessimistic lock on book copy reservation`
* **ĐÚNG**: `ops(monitoring): add ServiceDown and HighHttp5xxErrorRate alert rules`
* **ĐÚNG**: `ci(trivy): fail pipeline on CRITICAL container vulnerabilities`
* **SAI**: `update code`, `fix bug`, `sua loi muon sach`, `WIP`

### 2.3. Quy ước Pull Request (PR) & Code Review

* **Tiêu đề PR**: Phải đúng định dạng Conventional Commits (vì khi Squash Merge vào `develop`, GitHub sẽ dùng chính tiêu đề PR làm commit message).
* **Quy mô PR**: Giữ PR nhỏ gọn, chỉ giải quyết 1 mục tiêu duy nhất (khuyến nghị `< 400` dòng code logic, tách riêng PR hạ tầng `ops/*` với PR tính năng `feature/*`).
* **Mẫu mô tả PR chuẩn (`.github/PULL_REQUEST_TEMPLATE.md`)**:

```markdown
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
```

* **Trách nhiệm Self-Review (Solo Dev)**: Tự kiểm tra lại diff và logic nghiệp vụ (đặc biệt locking chống cấp trùng bản sao, idempotency tính phạt), xác nhận CI xanh hoàn toàn và đảm bảo không có secret/hardcode trong diff trước khi bấm **Merge**.

### 2.4. Quy ước Tag & Đánh phiên bản (Versioning)

* **Git Release Tag (trên `main`)**: Tuân theo Semantic Versioning `vMAJOR.MINOR.PATCH` (ví dụ `v1.0.0`, `v1.1.0`, `v1.1.1`) khi kết thúc một mốc phát hành lớn.
* **Docker Image Tag (trên GHCR)**: Bắt buộc dùng **Immutable Tag** gắn theo commit SHA (`sha-<7chars>`, ví dụ `ghcr.io/<owner>/library-circulation-service:sha-a1b2c3d`). Khi có Git Tag `vX.Y.Z`, gắn thêm tag `vX.Y.Z` cùng trỏ tới chính digest đó. Tuyệt đối không triển khai chỉ bằng `:latest`.

---

## 3. Chi tiết Các Step CI và CD

### 3.1. Ma trận Kích hoạt Pipeline theo Nhánh

| Sự kiện Git | Workflow chạy | Mục tiêu chính | Có Push GHCR? | Có Deploy Server? |
| :--- | :--- | :--- | :--- | :--- |
| Mở / cập nhật PR vào `develop` | `ci.yml` | `detect-changes` (`paths-filter` qua REST API), `common-lib-check`, `infra-lint`, `build-test-scan` (Checkstyle, Test, Trivy `CRITICAL`), `ci-gate` | Không | Không |
| Merge (`push`) vào `develop` | `cd-deploy.yml` | Chạy thẳng CD (không lặp CI; `paths-ignore: ['docs/**', '**/*.md']`, `concurrency: cd-staging`): push đồng bộ 7 image `sha-<7chars>`, `rsync infra/`, `deploy.sh` + auto-deploy observability | **Có** (`sha-<7chars>`) | **Có** (Staging VPS) |
| Mở PR từ `develop` (hoặc `hotfix/*`) vào `main` | `ci.yml` | Chạy kiểm tra chất lượng, test, Compose/scripts và bảo mật cho các module thay đổi (`ci-gate`) | Không | Không |
| Merge (`push`) vào `main` | `ci.yml` | Bỏ `paths-filter` (tương thích Git SHA-256), chạy full kiểm tra cả 7 services + `libs/common-observability` | Không | Không |
| Chạy thủ công `workflow_dispatch` | `rollback.yml` | Rollback Staging VPS về một `target_tag` hợp lệ (`sha-<7hex>` hoặc `vX.Y.Z`) trên GHCR | Không | **Có** (Rollback) |

### 3.2. Sơ đồ Các Step CI & CD End-to-End

```mermaid
flowchart TD
    subgraph CI["CI Pipeline (.github/workflows/ci.yml)"]
        C1["Step 1: Checkout v6 (SHA-256) & Path Filter (PR only)"] --> C2["Step 2: infra-lint & common-lib-check"]
        C1 --> C3["Step 3: Setup Java 21 + Gradle Cache"]
        C3 --> C4["Step 4: Checkstyle, Unit Test & JaCoCo"]
        C4 --> C5["Step 5: Upload Test & JaCoCo Artifacts (if: always)"]
        C4 -->|"Pass"| C6["Step 6: Docker Buildx (Multi-stage, Non-root, load local)"]
        C6 --> C7["Step 7: Trivy v0.36.0 Scan (Fail on CRITICAL)"]
        C2 --> CG["ci-gate (Required Status Check)"]
        C7 --> CG
    end

    subgraph CD["CD Pipeline (.github/workflows/cd-deploy.yml trên develop)"]
        D1["Step 1: Trigger push vào develop (ignore docs)"] --> D2["Step 2: Prepare tag sha-7chars & lowercase owner"]
        D2 --> D3["Step 3: Build & Push đồng bộ 7 Images lên GHCR"]
        D3 --> D4["Step 4: rsync infra/ lên Staging VPS qua SSH"]
        D4 --> D5["Step 5: deploy.sh (Backup PREVIOUS_TAG, pull & up -d)"]
        D5 --> D6["Step 6: smoke-test.sh (Readiness + Gateway + Prometheus)"]
        D6 -->|"PASS"| D7["Step 7a: Ghi .current_tag, auto-deploy Observability Profiles & reload Prometheus"]
        D6 -->|"FAIL"| D8["Step 7b: Auto-Rollback về PREVIOUS_TAG & Fail Job"]
    end

    CG -->|"Merge PR vào develop"| D1
```

### 3.3. Chi tiết Các Step trong CI Pipeline (`ci.yml`)

1. **Step 1 — Checkout & Path Filtering**:
   * Dùng **`actions/checkout@v6`** (bắt buộc để tương thích định dạng **Git SHA-256** 64 ký tự của repo).
   * Dùng `dorny/paths-filter@v3` **chỉ trên sự kiện `pull_request`** (vì action gọi GitHub REST API `pulls.listFiles`, tương thích SHA-256; cần quyền `pull-requests: read`). Trên sự kiện `push` (vào `main`) và `workflow_dispatch`, bỏ qua path-filter để luôn chạy kiểm tra full cả 7 services + `libs/common-observability`.
   * Nếu PR sửa `libs/**`, `build.gradle`, `settings.gradle`, `config/checkstyle/**`, `gradle/**` hoặc `gradlew`, tự động kích hoạt matrix cho toàn bộ 7 service + `common-lib-check`.
2. **Step 2 — `infra-lint` & `common-lib-check`**:
   * `infra-lint` luôn chạy: `bash -n` toàn bộ script Bash, `sh -n` script POSIX `init-ilm-kibana.sh`, `python3 -m json.tool` các dashboard Grafana và `docker compose --env-file .env.example config --quiet` cho cả 3 bộ (`local`, `prod`, `observability`).
   * `common-lib-check` chạy `./gradlew :libs:common-observability:check --no-daemon` khi thư viện dùng chung hoặc file Gradle gốc thay đổi.
3. **Step 3 — Setup Môi trường & Cache**:
   * Cài đặt `temurin` Java 21 (`actions/setup-java@v4`) kèm `cache: gradle` để rút ngắn thời gian build.
4. **Step 4 — Checkstyle, Automated Testing & JaCoCo**:
   * Chạy `./gradlew :services:<svc>:check --no-daemon`: thực thi đồng thời Checkstyle (`maxWarnings = 0`), JUnit 5 tests và báo cáo JaCoCo.
   * Nếu bất kỳ kiểm tra nào thất bại, `ci-gate` báo đỏ và khóa nút Merge PR.
5. **Step 5 — Lưu trữ Test & Coverage Artifacts**:
   * Dùng `actions/upload-artifact@v4` với điều kiện `if: always()` (`retention-days: 7`) để lưu `build/reports/tests/` và `build/reports/jacoco/`.
6. **Step 6 — Docker Image Build (Multi-stage)**:
   * Dùng `docker/build-push-action@v6` với `push: false`, `load: true`, cache `type=gha` để kiểm chứng `Dockerfile` build thành công (non-root `appuser`, JRE slim, có `HEALTHCHECK`).
7. **Step 7 — Container Security Scan (Trivy) & `ci-gate`**:
   * Chạy **`aquasecurity/trivy-action@v0.36.0`** quét image vừa build cục bộ với `severity: CRITICAL`, `exit-code: '1'`, `ignore-unfixed: true`.
   * Job tổng **`ci-gate`** (`if: always()`) gom trạng thái của tất cả các job; dùng làm **Required Status Check duy nhất** trên Branch Protection để tránh kẹt PR khi path-filter skip matrix.

### 3.4. Chi tiết Các Step trong CD Pipeline (`cd-deploy.yml`) & Rollback (`rollback.yml`)

Để tránh chạy CI trùng lặp 2 lần cho solo dev, CD kích hoạt trực tiếp khi merge (`push`) vào nhánh `develop` (đã được bảo vệ bởi Branch Protection + `ci-gate`), bỏ qua các thay đổi chỉ nằm trong `docs/**` hoặc `**/*.md`, và khóa `concurrency: cd-staging` (`cancel-in-progress: false`) để không bao giờ chạy đè deploy trên VPS:

1. **Step 1 — Prepare Release Metadata**:
   * Sinh biến bất biến `IMAGE_TAG=sha-${GITHUB_SHA:0:7}` và chuẩn hóa `ghcr_owner` về chữ thường theo yêu cầu GHCR.
2. **Step 2 — Xác thực GHCR & Build/Push Đồng bộ 7 Images**:
   * Đăng nhập `ghcr.io` bằng `GITHUB_TOKEN` (quyền `packages: write`).
   * Đẩy đồng bộ cả 7 image `ghcr.io/<owner>/library-<service>:<IMAGE_TAG>` (kèm Docker layer cache `type=gha`) để mọi tag phát hành luôn đồng nhất giữa 7 container trong `docker-compose.prod.yml`.
3. **Step 3 — Đồng bộ Hạ tầng sang Staging VPS**:
   * Dùng SSH deploy key từ GitHub Secrets (`SERVER_HOST`, `SERVER_USER`, `SERVER_SSH_KEY`) để `rsync -avz --delete infra/` sang `/opt/library-management/infra/`. Không ghi đè `/opt/library-management/.env`, `.env.release`, `.current_tag`, `.previous_tag` hay `.deploy_history`.
4. **Step 4 — Triển khai Có lưu Vết (`deploy.sh`)**:
   * Ghi nhận `.current_tag` → `.previous_tag` và cập nhật `IMAGE_TAG=<sha-tag>` trong `.env.release`.
   * Chạy `docker compose --env-file .env --env-file .env.release -f infra/docker/docker-compose.base.yml -f infra/docker/docker-compose.prod.yml pull && up -d --remove-orphans`.
5. **Step 5 — Post-Deploy Health Check & Smoke Test (`smoke-test.sh`)**:
   * Chờ tối đa 90 giây kiểm tra `/actuator/health/readiness` của cả 7 service trả `"status": "UP"`.
   * Gửi `GET http://127.0.0.1:8080/api/v1/books` kèm `X-Correlation-Id: smoke-<IMAGE_TAG>`, xác nhận HTTP `200`, echoed header và JSON hợp lệ.
   * Nếu Prometheus đang chạy, poll tối đa 30 giây kiểm tra toàn bộ target `library-microservices` ở trạng thái `up`.
6. **Step 6 — Cập nhật Observability hoặc Tự động Rollback**:
   * **Nếu Step 5 PASS**: Ghi `.current_tag` mới, append `DEPLOY <tag> SUCCESS` vào `.deploy_history`, đọc an toàn `OBSERVABILITY_PROFILES` từ `.env` (mặc định `monitoring,logging`) bằng `awk`, chạy idempotent `docker-compose.observability.yml up -d` và gọi `POST /-/reload` lên Prometheus nếu bật `monitoring`.
   * **Nếu Step 5 FAIL**: Append `DEPLOY <tag> FAILED`, tự động gọi `rollback.sh` khôi phục `.previous_tag`, chạy lại smoke test xác nhận và trả `exit 1` để GitHub Actions báo đỏ.
7. **Rollback thủ công (`rollback.yml`)**:
   * Vào tab **Actions → Manual Rollback - Staging VPS → Run workflow**, nhập `target_tag` (kiểm tra regex chặt chẽ `^(sha-[0-9a-f]{7}|v[0-9]+\.[0-9]+\.[0-9]+)$` chống command injection) để khôi phục nhanh về phiên bản ổn định bất kỳ mà không chạm vào cụm observability.

---

## 4. Quy trình Thao tác Git Hằng ngày cho Thành viên Team

```bash
# 1. Cập nhật nhánh develop mới nhất trước khi bắt đầu task
git checkout develop
git pull origin develop

# 2. Tạo nhánh làm việc đúng convention
git checkout -b feature/circulation/loan-idempotency

# 3. Code và chạy kiểm thử local trước khi commit
./gradlew :services:circulation-service:check

# 4. Commit theo chuẩn Conventional Commits
git add .
git commit -m "feat(circulation): enforce Idempotency-Key on loan creation"

# 5. Đẩy nhánh lên GitHub và mở Pull Request vào nhánh develop
git push -u origin feature/circulation/loan-idempotency
```

Sau khi PR vào `develop` được **CI pass** và đã hoàn tất **Self-Review**, bấm **Squash and Merge** và xóa nhánh `feature/*` — CD sẽ tự động triển khai bản mới lên **Staging VPS**. Khi sẵn sàng đóng mốc phát hành, tạo một **Release PR từ `develop` → `main`**, chờ full CI pass + self-review, rồi bấm **Merge Commit** (hiện tại `main` chỉ chạy CI, chưa tự động deploy Production).