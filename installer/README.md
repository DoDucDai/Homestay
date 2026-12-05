# Cài Homestay Local

## Windows 10/11 x64

Chạy `setup/Homestay-Setup-Windows.cmd`, đồng ý quyền Administrator và điều khoản
các thành phần. Bộ cài tự tải Java 25, Python portable và SQL Server 2022 Express,
tạo database riêng cùng dữ liệu mẫu rồi mở web và thông tin đăng nhập.

Yêu cầu máy Intel/AMD x64, Windows 10 22H2 hoặc Windows 11, RAM từ 8 GB,
ổ trống 8 GB lúc cài và Internet. Windows có thể yêu cầu khởi động lại.

Hướng dẫn sử dụng: [windows/HUONG-DAN.txt](windows/HUONG-DAN.txt).
Mã bộ cài: `installer/windows/`. Script đóng gói: `scripts/build_windows_installer.py`.

```bash
python3 scripts/ubuntu.py build
python3 scripts/build_windows_installer.py
python3 -m unittest scripts/test_windows_installer.py
```

File build nằm tại `backend/target/windows-installer/Homestay-Setup-Windows.cmd`.
Khi cập nhật bản cài được phân phối, sao chép file build này vào `setup/`.

Database trên từng máy là độc lập. Thanh toán local dùng giả lập. Email thật và
mô hình AI online cần cấu hình key riêng. Bộ cài không chứa key của người build.

Bộ cài đã qua kiểm tra build, cấu trúc gói và cú pháp PowerShell. Việc cài toàn bộ
trên máy Windows sạch chưa được xác nhận.

## Ubuntu chạy từ mã nguồn

Cần JDK 25, Maven, Python 3 và SQL Server. Tạo `.env` từ `.env.example` và cấu hình
database local, khởi tạo database mới bằng `database/schema.sql` và dữ liệu mẫu
`database/seed_data.sql`. Chỉ với database mới này, lần đầu chạy bật migration:

```bash
HOMESTAY_DATABASE_MIGRATE_ON_STARTUP=true python3 scripts/ubuntu.py start
```

Những lần sau dùng `python3 scripts/ubuntu.py start`. Mở `http://localhost:8080`.
Các tài khoản từ `seed_data.sql` chỉ dành cho local/demo. Node.js dùng cho các bài kiểm thử JavaScript.
Các tệp `.env`, dữ liệu vận hành, báo cáo kiểm thử và build nằm trên máy cục bộ.
