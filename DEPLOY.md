# Triển khai Homestay và Mochi

## Docker local

1. Tạo `.env.docker` theo `.env.docker.example`, điền SQL Server và cấu hình AI.
2. Chạy từ thư mục dự án:

```powershell
docker compose up --build -d
```

Web chạy tại `http://localhost:8080`. Compose dùng volume `rag-data` để lưu SQLite.
SQL Server được cấu hình riêng; Dockerfile không tự tạo database nghiệp vụ.

## Render

- Cấu hình dịch vụ nằm trong `render.yaml`; build bằng `Dockerfile` ở root dự án.
- Khai báo `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` và
  `OPENROUTER_API_KEY` trong biến môi trường của dịch vụ.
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

## Kiểm tra sau triển khai

Kiểm tra health, danh mục và ảnh phòng, đăng nhập, lọc cơ sở và Mochi.
Kiểm thử nghiệp vụ ghi dữ liệu trên môi trường riêng trước khi triển khai.

Không đưa `.env`, SQLite, mật khẩu hoặc khóa API vào Git hay Docker image.
