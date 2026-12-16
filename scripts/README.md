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

Ví dụ:

```bash
python3 scripts/ubuntu.py dev
python3 scripts/ubuntu.py build
```

## Kiểm thử

### Hồi quy và kiểm tra công cụ

| File | Mục đích và điều kiện |
| --- | --- |
| [`test_phase13.py`](test_phase13.py) | 14 nhóm ngoại tuyến hoặc 24 nhóm khi chạy tích hợp với SQL Server cục bộ |
| [`test_demo_proxy.py`](test_demo_proxy.py) | Unit test proxy và cấu hình dev; không ghi dữ liệu online |
| [`test_shared_demo_rehearsal.py`](test_shared_demo_rehearsal.py) | Unit test kiểm tra an toàn của công cụ diễn tập; không cần SQL/Docker |

### Trình duyệt và dữ liệu thử

| File | Mục đích và điều kiện |
| --- | --- |
| [`preview_lifecycle.py`](preview_lifecycle.py) | Khởi động backend với database thử dùng một lần ở cổng 18081; `--demo` dùng 18082 |
| [`test_lifecycle_browser.py`](test_lifecycle_browser.py) | Kiểm thử vòng đời đặt phòng trên fixture 18081 |
| [`test_upgrade_browser.py`](test_upgrade_browser.py) | Mở ví, sự cố, kho, chính sách và báo cáo trên 4 kích thước màn hình. So sánh báo cáo 30 ngày với CSV trên fixture 18081 |
| [`test_stay_operations_browser.py`](test_stay_operations_browser.py) | Kiểm thử nhận sớm, chuyển phòng và giao diện trên fixture 18081 |
| [`test_issue_regressions_browser.py`](test_issue_regressions_browser.py) | Kiểm thử hồi quy trình duyệt trên fixture 18081 |
| [`test_booking_plan_browser.py`](test_booking_plan_browser.py) | Kiểm thử tìm và đặt phòng trên cổng 18081. Truyền `--baseline-jar <JAR-cũ>` để so sánh dung lượng ảnh |
| [`audit_internship_flow.py`](audit_internship_flow.py) | Chạy kịch bản bảo vệ với fixture 5 phòng ở cổng 18082; cung cấp hàm dùng chung |
| [`test_front_desk_recovery.py`](test_front_desk_recovery.py) | Kiểm thử phục hồi thao tác lễ tân sau kịch bản demo; import `audit_internship_flow.py` |

### Nâng cấp dữ liệu

| File | Mục đích và điều kiện |
| --- | --- |
| [`rehearse_shared_demo.py`](rehearse_shared_demo.py) | Diễn tập nâng cấp trên bản khôi phục tạm; đọc manifest và bản sao lưu tại `database/backups/shared-demo-20261130/`, ghi kết quả vào `backend/target/shared-demo-20261130/` |

### Lệnh kiểm thử

Chạy unit test công cụ:

```bash
PYTHONPATH=scripts python3 -m unittest discover -s scripts -p 'test_demo_proxy.py' -v
PYTHONPATH=scripts python3 -m unittest discover -s scripts -p 'test_shared_demo_rehearsal.py' -v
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

## Dùng cùng bản dựng cho kiểm thử tích hợp và ngoại tuyến

Sau khi chạy bộ tích hợp, các lệnh sau dùng lại JAR, lớp ứng dụng và lớp kiểm thử từ thư mục Maven vừa tạo. Chạy lại bước build nếu đã sửa mã. Kiểm tra `jarSha256` trong hai tệp kết quả trước khi so sánh. JavaScript và Python được chạy trực tiếp từ cây mã nguồn.

```bash
export HOMESTAY_BUILD_DIR=backend/target/phase13/build
python3 scripts/test_phase13.py --offline --reuse-build "$HOMESTAY_BUILD_DIR"
```

Để kiểm tra giao diện, chạy `python3 scripts/preview_lifecycle.py --skip-build` trên máy có SQL Server thử nghiệm. Khi fixture báo sẵn sàng, chạy `python3 scripts/test_upgrade_browser.py` trong môi trường có Chrome và Playwright. Ảnh và kết quả lưu tại `backend/target/phase13/ui/`. Dừng fixture bằng Ctrl+C ở cửa sổ khởi chạy để dọn cơ sở dữ liệu tạm.
