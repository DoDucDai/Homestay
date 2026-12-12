# Công cụ Homestay

Chạy các lệnh bên dưới từ thư mục gốc dự án.

## Chạy, build và đóng gói

| File | Mục đích |
| --- | --- |
| `ubuntu.py` | Điểm vào cho `doctor`, `build`, `check-db`, `start`, `dev` và `demo` |
| `ubuntu_dev.py` | Theo dõi thay đổi và tải lại dịch vụ trong chế độ dev; được `ubuntu.py` gọi |
| `demo_proxy.py` | Proxy loopback tới bản demo online; được `ubuntu.py demo` gọi |
| `java_runtime.py` | Chọn JDK đúng phiên bản trong `backend/pom.xml` cho các công cụ Python |
| `build_vercel.mjs` | Đóng gói trang public và tài nguyên cho Vercel; được `vercel.json` gọi |
| `build_windows_installer.py` | Tạo bộ cài Windows từ danh sách file được phép đóng gói |

Ví dụ:

```bash
python3 scripts/ubuntu.py dev
python3 scripts/ubuntu.py build
python3 scripts/build_windows_installer.py
```

Chi tiết cấu hình và đóng gói: [installer/README.md](../installer/README.md).

## Kiểm thử

| File | Mục đích / điều kiện |
| --- | --- |
| `test_phase13.py` | 14 nhóm ngoại tuyến hoặc 24 nhóm khi chạy tích hợp với SQL Server cục bộ |
| `test_phase1.py` | Bộ chạy dùng chung được `test_phase13.py` import; vẫn phải giữ |
| `preview_lifecycle.py` | Khởi động backend với database thử dùng một lần ở cổng 18081; `--demo` dùng 18082 |
| `test_lifecycle_browser.py` | Kiểm thử vòng đời đặt phòng trên fixture 18081 |
| `test_upgrade_browser.py` | Mở ví, sự cố, kho, chính sách và báo cáo trên 4 kích thước màn hình. So sánh báo cáo 30 ngày với CSV trên fixture 18081 |
| `test_stay_operations_browser.py` | Kiểm thử nhận sớm, chuyển phòng và giao diện trên fixture 18081 |
| `test_issue_regressions_browser.py` | Kiểm thử hồi quy trình duyệt trên fixture 18081 |
| `test_booking_plan_browser.py` | Kiểm thử kế hoạch đặt phòng trên fixture 18081 |
| `audit_internship_flow.py` | Chạy kịch bản bảo vệ với fixture 5 phòng ở cổng 18082; cung cấp hàm dùng chung |
| `test_front_desk_recovery.py` | Kiểm thử phục hồi thao tác lễ tân sau kịch bản demo; import `audit_internship_flow.py` |
| `test_booking_plan_migration.py` | Diễn tập migration 024 trên bản khôi phục tạm từ backup local trước migration |
| `rehearse_shared_demo.py` | Diễn tập nâng cấp trên bản khôi phục tạm; cần manifest và backup local của đợt shared-demo-20261130 |
| `test_demo_proxy.py` | Unit test proxy và cấu hình dev; không ghi dữ liệu online |
| `test_shared_demo_rehearsal.py` | Unit test kiểm tra an toàn của công cụ diễn tập; không cần SQL/Docker |
| `test_windows_installer.py` | Kiểm tra gói bộ cài đã build trong `backend/target/windows-installer` |

Chạy unit test công cụ:

```bash
PYTHONPATH=scripts python3 -m unittest discover -s scripts -p 'test_demo_proxy.py' -v
PYTHONPATH=scripts python3 -m unittest discover -s scripts -p 'test_shared_demo_rehearsal.py' -v
python3 -m unittest scripts/test_windows_installer.py -v
```

Không dùng `unittest discover` với toàn bộ `scripts/`: một số script trình duyệt
thực thi ngay khi import và cần fixture riêng. Các bài trình duyệt cần Playwright/Chrome.

Khi máy chưa có SQL Server hoặc không mở được cổng, chạy 12 nhóm Java độc lập, các tệp kiểm thử JavaScript và bộ Mochi bằng JDK 25, Maven với thư viện đã lưu, Node.js và Python.

```bash
python3 scripts/test_phase13.py --offline
```

Chế độ này đưa yêu cầu HTTP qua bộ xử lý Mochi trong bộ nhớ. Nó không kiểm tra kết nối mạng, giao dịch SQL hay nâng cấp dữ liệu. Kết quả nằm ở `backend/target/phase13/offline/results.json`.

Chạy bộ hồi quy tích hợp trên SQL Server cục bộ dành riêng cho kiểm thử bằng lệnh sau.

```bash
python3 scripts/test_phase13.py --sql-env .env.sqlserver.local --port 1433
```

Dùng cấu hình SQL kiểm thử có quyền tạo và xóa database tạm. Kết quả đầy đủ nằm ở `backend/target/phase13/results.json`. Mỗi dòng có chế độ chạy và SHA-256 của JAR. Tùy chọn `--suite` có thể lặp lại để chọn nhóm, ví dụ `--suite public-room-search-http --suite booking-lifecycle-http`. Lượt chạy chọn nhóm ghi riêng vào `selected-results.json` và thư mục `selected/` của từng chế độ.

## Dùng cùng bản dựng cho kiểm thử và đóng gói

Sau khi chạy bộ tích hợp, các lệnh sau dùng lại JAR, lớp ứng dụng và lớp kiểm thử từ thư mục Maven vừa tạo. Chạy lại bước build nếu đã sửa mã. Kiểm tra `jarSha256` trong hai tệp kết quả trước khi so sánh. JavaScript và Python được chạy trực tiếp từ cây mã nguồn.

```bash
export HOMESTAY_BUILD_DIR=backend/target/phase13/build
export HOMESTAY_INSTALLER_DIR=backend/target/qa-release/windows
python3 scripts/test_phase13.py --offline --reuse-build "$HOMESTAY_BUILD_DIR"
python3 scripts/build_windows_installer.py --build-dir "$HOMESTAY_BUILD_DIR" --output "$HOMESTAY_INSTALLER_DIR"
python3 scripts/test_windows_installer.py -v
(cd "$HOMESTAY_INSTALLER_DIR" && sha256sum --check SHA256SUMS.txt)
```

Bản cài thử nằm trong `backend/target/qa-release/windows`. Bộ kiểm tra đọc nội dung gói và đối chiếu migration 032–037, schema, JAR và các tệp giao diện. Cài mới và nâng cấp trên Windows cần chạy riêng.

Để kiểm tra giao diện, chạy `python3 scripts/preview_lifecycle.py --skip-build` trên máy có SQL Server thử nghiệm. Khi fixture báo sẵn sàng, chạy `python3 scripts/test_upgrade_browser.py` trong môi trường có Chrome và Playwright. Ảnh và kết quả lưu tại `backend/target/phase13/ui/`. Dừng fixture bằng Ctrl+C ở cửa sổ khởi chạy để dọn cơ sở dữ liệu tạm.

## Các script đã được thay thế

- `test_phase2.py` đến `test_phase8.py`: chỉ chọn các tập con của bộ
  `test_phase13.py`, không có ca kiểm thử riêng nên đã bỏ.
- `apply_phase5_local.py`, `apply_phase6_local.py`, `apply_phase7_local.py`,
  `apply_phase13_local.py`: công cụ nâng cấp từng đợt cũ, gắn với JAR và báo cáo
  trong `backend/target/phase*`, đã bỏ khỏi bộ công cụ hiện hành. Đây không phải
  các file SQL migration; schema và migration trong `database/` vẫn được giữ.
- Các wrapper PowerShell `test-core01.ps1`, `test-core02.ps1`, `test-core03.ps1`,
  `test-fix03.ps1`, `test-sec01.ps1`, `test-release.ps1` trong `backend/scripts/`
  đã được bao phủ bởi `test-all.ps1`. Chạy riêng một lớp bằng
  `test-fix02.ps1 -TestMainClass com.homestay.controller.BookingScheduleSqlServerIT`.

Mã cũ vẫn có thể xem lại trong lịch sử Git. Tài liệu nghiệm thu cũ có thể nhắc
tới các tên script đã bỏ vì chúng ghi nhận lần chạy tại thời điểm đó.
