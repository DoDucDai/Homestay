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
- `contributions`: dữ liệu CSV dùng bởi công cụ nhập và kiểm thử.
- `docker`, `Dockerfile`, `compose.yaml`, `render.yaml`, `vercel.json`: triển khai.

## Chạy local

**Ubuntu/Linux:** xem [UBUNTU.md](UBUNTU.md). Máy hiện dùng SQL Server local trong Docker,
database `HomestayDB` được khôi phục từ backup Somee. Chạy Java và Mochi bằng
`python3 scripts/ubuntu.py start`.

Cần JDK 25, SQL Server và Python 3.10 trở lên. Node.js dùng cho kiểm thử JavaScript.

1. Tạo `.env` theo `.env.example` và điền cấu hình SQL Server.
2. Khởi tạo database mới bằng `database/schema.sql`; với database hiện có,
   xem các migration trong `database/migrations` trước khi áp dụng.
3. Từ thư mục `backend`, chạy:

```powershell
.\mvnw.cmd "-Dmaven.repo.local=D:\Thuctap\.maven-cache" spring-boot:run
```

4. Từ thư mục dự án, chạy `start-mochi.cmd` trong cửa sổ khác.
5. Mở `http://localhost:8080`. Mochi dùng cổng nội bộ 8091.

## Build và kiểm thử

```powershell
# Từ backend
.\mvnw.cmd "-Dmaven.repo.local=D:\Thuctap\.maven-cache" package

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

## Chức năng và tài liệu

Website có hai quyền `admin`, `customer`; quyền và sở hữu đơn được kiểm ở backend.
Đã có tìm phòng giờ/đêm, báo giá, giữ chỗ, thanh toán giả lập, dịch vụ, đổi/hủy/hoàn,
gia hạn, nhận/trả phòng, dọn phòng và chứng từ in PDF.

- Bắt đầu đọc từ [bộ tài liệu chính](docs/README.md).
- [Tổng quan hệ thống](docs/TONG_QUAN_HE_THONG.md): kiến trúc, nghiệp vụ và dữ liệu.
- [Kiểm thử và hiện trạng](docs/KIEM_THU_VA_HIEN_TRANG.md): cách chạy, kết quả và phần còn thiếu.
- [Demo và bảo vệ](docs/BAO_VE_THUC_TAP.md): hai kịch bản với dữ liệu mẫu.
- [Tài liệu tham khảo](docs/TAI_LIEU_THAM_KHAO.md): danh mục nguồn cho báo cáo.

Giữ chỗ và simulator mặc định tắt trong mã nguồn. Môi trường dev local bật riêng
`HOMESTAY_GUEST_BOOKING_ENABLED=true`, `HOMESTAY_PAYMENT_SIMULATOR_ENABLED=true` và
secret ngẫu nhiên tối thiểu 32 ký tự ở `HOMESTAY_PAYMENT_SIMULATOR_SECRET`, dùng profile
`dev`. Chứng từ và màn hình phải ghi rõ giả lập.

Tài liệu từng đợt, danh sách lỗi cũ và ảnh báo cáo đã được gom vào
[lưu trữ](docs/luu-tru/README.md). Kết quả của một đợt cũ không thay thế kiểm thử bản hiện tại.
