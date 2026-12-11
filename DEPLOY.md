# Triển khai Homestay và Mochi

## Docker local

1. Tạo `.env.docker` theo `.env.docker.example`, điền cấu hình SQL Server.
2. Chạy từ thư mục dự án:

```powershell
docker compose up --build -d
```

Web chạy tại `http://localhost:8080`. Compose dùng volume `rag-data` để lưu SQLite.
SQL Server được cấu hình riêng; Dockerfile không tự tạo database nghiệp vụ.

## Render

- Cấu hình dịch vụ nằm trong `render.yaml`; build bằng `Dockerfile` ở root dự án.
- Khai báo `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` và `DB_PASSWORD`. Mochi tra phòng và FAQ qua API nội bộ. Biến `OPENROUTER_API_KEY` chỉ dùng cho tuyến chat cũ nếu có tích hợp cần giữ.
- Giữ các cấu hình TLS, cookie và profile `prod` theo `render.yaml`.
- Health check: `/api/health`.
- Tài khoản khách hàng dùng Brevo HTTPS API; khai báo các biến email theo [EMAIL_SETUP.md](EMAIL_SETUP.md) trước khi kiểm tra gửi mã/khôi phục mật khẩu thật.
- `docker/start.py` khởi động Java và Python, nạp `ai-rag/knowledge/published.json`.
- Nếu dùng filesystem tạm, thay đổi SQLite không được giữ sau khi tạo lại container.
  Cần lưu bền vững hoặc sao lưu nếu muốn giữ chỉnh sửa tài liệu và yêu cầu Support.

## Vercel

Chạy `node scripts/build_vercel.mjs` để đóng gói các trang công khai và tài nguyên tĩnh
vào `backend/target/vercel-public`. Vercel phục vụ các tệp này và chuyển API cùng các
trang cần đăng nhập tới Render. Ảnh, font, CSS và JS trên trang công khai dùng
đường dẫn có phiên bản để trình duyệt tái sử dụng sau lần tải đầu.

Khi thay đổi API, triển khai backend trên Render trước, sau đó triển khai cùng commit
lên Vercel. Khi đổi origin Render, cập nhật địa chỉ rewrite trong `vercel.json`.

## Nhắc lịch, lễ tân và VNPay Sandbox

- Backend tự áp dụng migration khi khởi động nếu cấu hình migration đang bật. Kiểm tra nâng cấp trên một bản sao SQL Server trước khi dùng dữ liệu demo chung.
- Nhắc lịch trên web mặc định trước 120 phút khi nhận phòng và 30 phút khi trả phòng. Cấu hình hai mốc bằng `HOMESTAY_ARRIVAL_REMINDER_MINUTES` và `HOMESTAY_CHECKOUT_REMINDER_MINUTES`. Đặt `HOMESTAY_REMINDER_EMAIL_ENABLED=true` để gửi thêm đến email đã xác minh qua nhà cung cấp đã cấu hình.
- Trong **Vận hành phòng → Phân công lễ tân**, quản trị viên nhập tên đăng nhập đã tạo và chọn cơ sở. Lễ tân đăng nhập lại để nhận quyền. Quản lý đối soát hoặc ghi nhận tiền trước khi lễ tân trả phòng nếu đơn còn phải thu.
- Để thử VNPay, bật `HOMESTAY_GUEST_BOOKING_ENABLED` và `HOMESTAY_VNPAY_SANDBOX_ENABLED` trong môi trường demo. Điền `HOMESTAY_VNPAY_SANDBOX_TMN_CODE`, `HOMESTAY_VNPAY_SANDBOX_HASH_SECRET` và `APP_PUBLIC_URL` là địa chỉ HTTPS của website demo. Đăng ký `<backend-https>/api/vnpay/ipn` với VNPay Sandbox. Trang quay về trên website dùng `/api/vnpay/return`.
- Chạy thử thành công, thất bại, callback lặp và callback đến sau khi hết hạn giữ chỗ. Kiểm tra kết quả trong sổ tiền. Bản tích hợp hiện xử lý thu thử và đối soát, với hoàn tiền Sandbox nằm ngoài phạm vi.

## Kiểm tra sau triển khai

Kiểm tra health, danh mục và ảnh phòng, đăng nhập, lọc cơ sở và Mochi. Khi kiểm tra demo với khóa mô hình để trống, dùng cả trang Mochi và widget để tra lịch theo giờ lẫn qua đêm. Thử một lịch kín, chọn phương án thay thế và xác minh lịch, giá trước khi lấy báo giá. Phân biệt danh mục đang khởi động, lỗi kết nối và kết quả không có phòng.

Dòng log `guest_search_funnel` cứ khoảng năm phút ghi tổng lượt tìm, lượt không có kết quả, lượt trả phương án, lượt mở chi tiết từ phương án và báo giá lập từ phương án. Mỗi lượt mở ghi theo yêu cầu tải trang, nên các tỷ lệ là số đo theo lượt, không phải theo khách duy nhất. So thời gian tải danh mục sau khi Render ngủ với lần truy cập tiếp theo trên cùng bản triển khai.
Kiểm thử nghiệp vụ ghi dữ liệu trên môi trường riêng trước khi triển khai.

Không đưa `.env`, SQLite, mật khẩu hoặc khóa API vào Git hay Docker image.
