# Homestay

Hệ thống quản lý chuỗi homestay và đặt phòng trực tuyến, gồm quản lý cơ sở, phòng,
khách hàng, đặt phòng, vận hành lưu trú, dịch vụ, thanh toán và trợ lý Mochi.

[Demo luồng đặt phòng](docs/guides/DEMO.md) · [Chạy từ mã nguồn](#3-chạy-từ-mã-nguồn) · [Kiểm thử](scripts/README.md#kiểm-thử) · [Sửa lỗi và thêm tính năng](#6-sửa-lỗi-và-thêm-tính-năng) · [Triển khai](docs/guides/DEPLOY.md)

## Mở dự án khi bảo vệ

Từ thư mục gốc, chạy `code Homestay.code-workspace` để mở chế độ trình bày.
Nhấn **Ctrl+P**, nhập `DEMO.md` rồi **Ctrl+Shift+V** để xem hướng dẫn và mở từng file qua liên kết.
Mở lại bằng `code .` để xem đầy đủ công cụ, cấu hình và kiểm thử.

## 1. Chuẩn bị môi trường phát triển

| Thành phần | Yêu cầu |
| --- | --- |
| Java | **JDK 25**, gồm `java` và `javac` |
| Maven | Maven 3.9.x hoặc Maven Wrapper trong `backend/` |
| Python | Python 3.11 trở lên, `python3` trên Ubuntu hoặc `python` trên Windows |
| Node.js | Dùng để kiểm thử JavaScript, cũng được kiểm tra bởi launcher Ubuntu |
| SQL Server | SQL Server 2022, kiểm thử tích hợp cần quyền tạo/xóa database thử |
| Git | Dùng để lấy và quản lý mã nguồn |

```bash
git clone https://github.com/DoDucDai/Homestay.git
cd Homestay
```

## 2. Cấu hình database và ứng dụng

### Tạo môi trường local mới

1. Chuẩn bị SQL Server local.
2. Với **môi trường mới chưa có `HomestayDB`**, thực thi `database/schema.sql` từ
   database `master` bằng công cụ SQL Server đang sử dụng. Script tạo `HomestayDB`.
3. Thực thi `database/seed_data.sql` để thêm dữ liệu mẫu.
4. Sao chép `.env.example` thành `.env` ở thư mục gốc dự án.
5. Điền cấu hình kết nối và tạo secret riêng cho môi trường local.

Ubuntu:

```bash
cp -n .env.example .env
```

| Biến | Ý nghĩa |
| --- | --- |
| `DB_HOST`, `DB_PORT` | Máy chủ và cổng SQL Server local |
| `DB_NAME` | Database phát triển, mặc định schema mẫu là `HomestayDB` |
| `DB_USER`, `DB_PASSWORD` | Tài khoản SQL được cấp quyền trên database này |
| `DB_ENCRYPT`, `DB_TRUST_SERVER_CERTIFICATE` | Thiết lập TLS theo môi trường; mẫu local tin chứng chỉ SQL cục bộ |
| `SPRING_PROFILES_ACTIVE` | Dùng `dev` khi phát triển local |
| `SERVER_PORT` | Mặc định `8080`, khác cổng Mochi `8091` |
| `AUTH_TOKEN_SECRET` | Secret ngẫu nhiên riêng, tối thiểu 32 ký tự |
| `APP_PUBLIC_URL` | URL dùng để truy cập ứng dụng local |

Chỉ áp dụng `schema.sql` và `seed_data.sql` cho môi trường mới. Với database có dữ liệu,
sao lưu và xem các migration phù hợp trước khi cập nhật. Các tài khoản trong
`seed_data.sql` chỉ dành cho local/demo.

### Bật luồng đặt phòng giả lập khi phát triển

Thêm vào `.env` nếu cần kiểm tra đặt phòng và thanh toán local:

```dotenv
HOMESTAY_GUEST_BOOKING_ENABLED=true
HOMESTAY_PAYMENT_SIMULATOR_ENABLED=true
HOMESTAY_PAYMENT_SIMULATOR_SECRET=replace_with_a_random_secret_at_least_32_characters
```

Thay placeholder bằng secret riêng trước khi chạy. Các cờ này mặc định tắt trong
mã nguồn.

## 3. Chạy từ mã nguồn

### Ubuntu

Sau khi cài JDK 25, Maven, Python và Node.js, kiểm tra môi trường:

```bash
python3 ubuntu.py doctor
```

**Chỉ với database phát triển mới vừa tạo**, lần đầu chạy bật migration:

```bash
HOMESTAY_DATABASE_MIGRATE_ON_STARTUP=true python3 ubuntu.py start
```

Những lần sau:

```bash
python3 ubuntu.py start
```

Launcher build ứng dụng, chạy Java và Mochi. Dùng `Ctrl+C` để dừng cả hai.
Có thể dùng `--no-build` khi chủ động muốn chạy lại JAR đã có.

Mở http://localhost:8080 nếu dùng cổng mặc định. Khi chỉnh sửa mã nguồn, dùng
`python3 ubuntu.py dev` để tự tải lại dịch vụ.

## 4. Build và kiểm thử

Build bằng Maven:

```bash
mvn -f backend/pom.xml package
```

Artifact được tạo tại `backend/target/homestay-backend-1.0.0.jar`.

Kiểm thử Python và JavaScript trên Ubuntu:

```bash
node --test backend/src/test/js/*.test.cjs
python3 -m unittest discover -s ai-rag/tests -v
python3 -m unittest discover -s docker/tests -v
```

Để kiểm thử tích hợp, dùng SQL Server local có quyền tạo và xóa database tạm.
Xem [hướng dẫn kiểm thử](scripts/README.md#kiểm-thử) trước khi chạy.

## 5. Tài liệu kỹ thuật

| Tài liệu | Nội dung |
| --- | --- |
| [scripts/README.md](scripts/README.md) | Chạy dự án và kiểm thử |
| [contributions/README.md](contributions/README.md) | Dữ liệu demo cục bộ |
| [DEPLOY.md](docs/guides/DEPLOY.md) | Cấu hình Docker, Render và Vercel |
| [EMAIL_SETUP.md](docs/guides/EMAIL_SETUP.md) | Cấu hình dịch vụ gửi email |
| [ai-rag/README.md](ai-rag/README.md) | Khởi chạy và cấu hình Mochi |

Công nghệ chính: **Java 25 · Spring Boot · SQL Server · HTML/CSS/JavaScript · Python**.

| Thư mục | Vai trò |
| --- | --- |
| `backend/` | API, bảo mật và nghiệp vụ Java |
| `frontend/` | Giao diện, font và ảnh phòng |
| `database/` | Schema, migration và SQL mẫu |
| `ai-rag/` | Dịch vụ Mochi và giao diện trợ lý |
| `scripts/`, `docker/` | Công cụ chạy, build, kiểm thử và triển khai |

File cấu hình thật, backup, dữ liệu vận hành và tài liệu nội bộ được giữ ngoài Git.
Các file `.env.example` chỉ là mẫu cấu hình.

## 6. Sửa lỗi và thêm tính năng

Từ tab Network trong trình duyệt, lấy đường dẫn và phương thức HTTP của yêu cầu gặp lỗi.
Tìm phần cuối đường dẫn trong `frontend/js/` và `backend/src/main/java/com/homestay/controller/`.
Spring ghép đường dẫn ở lớp với đường dẫn ở phương thức. Ví dụ, `GET /api/public/rooms/search`
gồm `@RequestMapping("/api/public/rooms")` và `@GetMapping("/search")`.

| Nghiệp vụ | Điểm vào giao diện | Lớp Java nên đọc trước | Nhóm kiểm thử |
| --- | --- | --- | --- |
| Tìm phòng | [guest-room-search.js](frontend/js/guest-room-search.js) | [GuestRoomSearchController](backend/src/main/java/com/homestay/controller/GuestRoomSearchController.java) → GuestRoomSearch | `alternatives`, `public-room-search-http` |
| Báo giá và ngày lễ | [guest-quotes.js](frontend/js/guest-quotes.js) | [GuestQuoteService](backend/src/main/java/com/homestay/controller/GuestQuoteService.java) → NightlyPricing, HolidayPricing | `nightly-prices`, `guest-quotes-http` |
| Đặt phòng tại quầy | [bookings.js](frontend/js/bookings.js) | [BookingController](backend/src/main/java/com/homestay/controller/BookingController.java) → RoomSchedule, StayTiming | `booking-lifecycle-http` |
| Thanh toán | [payment-ledger.js](frontend/js/payment-ledger.js) | [PaymentLedgerController](backend/src/main/java/com/homestay/controller/PaymentLedgerController.java) → PaymentLedger | `payment-ledger-http` |
| Quyền truy cập | [api.js](frontend/js/api.js) | [SecurityConfig](backend/src/main/java/com/homestay/security/SecurityConfig.java) | `security-http`, `account-policy` |

Đặt kiểm thử Java trong `backend/src/test/java/` theo cùng package với lớp cần kiểm tra.
Kiểm thử giao diện nằm ở `backend/src/test/js/`, kiểm thử Mochi ở `ai-rag/tests/`.
Khi thay đổi cấu trúc dữ liệu, cập nhật cả `database/schema.sql` cho bản cài mới và
migration có số tiếp theo trong `database/migrations/` cho bản nâng cấp.
Kiểm tra thứ tự chạy trong [HourlyPricingStartup](backend/src/main/java/com/homestay/HourlyPricingStartup.java).

Chạy từ thư mục gốc. Ví dụ khi sửa tìm phòng và báo giá, chạy hai nhóm liên quan trước,
sau đó chạy tất cả kiểm thử ngoại tuyến.

```bash
python3 scripts/test_phase13.py --offline --suite alternatives --suite nightly-prices
python3 scripts/test_phase13.py --offline
```

Các nhóm có đuôi `-http` cần SQL Server thử nghiệm. Xem [lệnh tích hợp và vị trí log](scripts/README.md#kiểm-thử).
