# Homestay

Ứng dụng quản lý chuỗi homestay: phòng, khách hàng, đặt theo giờ/đêm,
nhận/trả phòng, dịch vụ, hóa đơn, báo cáo và trợ lý Mochi.

## Cấu trúc

- `backend/src/main`: Java 25 LTS, Spring Boot, JDBC và bảo mật.
- `frontend`: giao diện HTML/CSS/JavaScript, font và ảnh phòng.
- `database`: schema, migration và truy vấn SQL Server.
- `ai-rag`: dịch vụ Python, dữ liệu kiến thức và giao diện Mochi.
- `backend/src/test`, `ai-rag/tests`, `docker/tests`: mã kiểm thử.
- `backend/scripts`: build, chạy, kiểm thử và nhập dữ liệu demo.
- `installer`, `setup`: mã bộ cài và file cài Windows.
- `scripts`: công cụ phát triển, đóng gói và kiểm thử.
- `docker`, `Dockerfile`, `compose.yaml`, `render.yaml`, `vercel.json`: triển khai.

## Chạy local

**Windows 10/11 x64:** tải và chạy
[Homestay-Setup-Windows.cmd](setup/Homestay-Setup-Windows.cmd).
Bộ cài chuẩn bị Java, Python, SQL Server Express và database mẫu, sau đó mở web.
Xem [hướng dẫn cài đặt](installer/README.md) để biết yêu cầu máy và cách sử dụng.

**Ubuntu hoặc chạy từ mã nguồn:** cần cấu hình SQL Server riêng. Các ghi chú về
máy cá nhân và dữ liệu cũ được giữ cục bộ.

Cần JDK 25, SQL Server và Python 3.10 trở lên. Node.js dùng cho kiểm thử JavaScript.

1. Tạo `.env` theo `.env.example` và điền cấu hình SQL Server.
2. Khởi tạo database mới bằng `database/schema.sql`; với database hiện có,
   xem các migration trong `database/migrations` trước khi áp dụng.
3. Từ thư mục `backend`, chạy:

```powershell
.\mvnw.cmd spring-boot:run
```

4. Từ thư mục dự án, chạy `start-mochi.cmd` trong cửa sổ khác.
5. Mở `http://localhost:8080`. Mochi dùng cổng nội bộ 8091.

## Build và kiểm thử

```powershell
# Từ backend
.\mvnw.cmd package

# Từ thư mục dự án
powershell -File backend/scripts/build-release.ps1
python -m unittest discover -s ai-rag/tests -v
```

Kiểm thử backend tích hợp dùng SQL Server và database kiểm thử riêng.
Các script trong `backend/scripts` quản lý những nhóm kiểm thử tương ứng.

Hướng dẫn triển khai: [DEPLOY.md](DEPLOY.md).
Đăng ký khách hàng, xác thực email và khôi phục mật khẩu: [cấu hình Brevo](EMAIL_SETUP.md).
Thông tin chạy Mochi: [ai-rag/README.md](ai-rag/README.md).

Không commit `.env`, khóa API, mật khẩu, SQLite hoặc bản sao dữ liệu cá nhân.

## Chức năng

Website có hai quyền `admin`, `customer`; quyền và sở hữu đơn được kiểm ở backend.
Đã có tìm phòng giờ/đêm, báo giá, giữ chỗ, thanh toán giả lập, dịch vụ, đổi/hủy/hoàn,
gia hạn, nhận/trả phòng, dọn phòng và chứng từ in PDF.

Giữ chỗ và simulator mặc định tắt trong mã nguồn. Môi trường dev local bật riêng
`HOMESTAY_GUEST_BOOKING_ENABLED=true`, `HOMESTAY_PAYMENT_SIMULATOR_ENABLED=true` và
secret ngẫu nhiên tối thiểu 32 ký tự ở `HOMESTAY_PAYMENT_SIMULATOR_SECRET`, dùng profile
`dev`. Chứng từ và màn hình phải ghi rõ giả lập.

Báo cáo nội bộ, tài liệu thực tập, bản sao dữ liệu và CSV đóng góp được giữ trên
máy và bỏ qua bằng `.gitignore`. Dữ liệu mẫu cho bộ cài nằm trong mã SQL của bộ cài;
công cụ nhập bộ CSV cũ cần dữ liệu cục bộ tương ứng, xem [contributions/README.md](contributions/README.md).
