# Hướng dẫn kỹ thuật và đóng gói Homestay

Nếu chỉ cần cài và dùng web trên Windows, bắt đầu từ
[hướng dẫn cài đặt ở README](../README.md).

Tài liệu này dành cho người chạy mã nguồn, kiểm thử và tạo lại bộ cài.
Các lệnh được thực hiện từ thư mục gốc repository, trừ khi có ghi khác.

Danh sách công cụ hiện hành và các bộ kiểm thử: [scripts/README.md](../scripts/README.md).

## 1. Chuẩn bị môi trường phát triển

| Thành phần | Yêu cầu |
| --- | --- |
| Java | **JDK 25**, gồm `java` và `javac` |
| Maven | Maven 3.9.x hoặc Maven Wrapper trong `backend/` |
| Python | Python 3.11 trở lên, `python3` trên Ubuntu hoặc `python` trên Windows |
| Node.js | Dùng để kiểm thử JavaScript, cũng được kiểm tra bởi launcher Ubuntu |
| SQL Server | SQL Server 2022, kiểm thử tích hợp cần quyền tạo/xóa database thử |
| Git | Dùng để lấy và quản lý mã nguồn |

Bản cài Windows dùng JRE portable để chạy ứng dụng. Phát triển và biên dịch cần JDK riêng.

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
cp .env.example .env
```

Windows PowerShell:

```powershell
Copy-Item .env.example .env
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
mã nguồn. Bộ cài Windows tự cấu hình chúng cho môi trường demo của bộ cài.

## 3. Chạy từ mã nguồn

### Ubuntu

Sau khi cài JDK 25, Maven, Python và Node.js, kiểm tra môi trường:

```bash
python3 scripts/ubuntu.py doctor
```

**Chỉ với database phát triển mới vừa tạo**, lần đầu chạy bật migration:

```bash
HOMESTAY_DATABASE_MIGRATE_ON_STARTUP=true python3 scripts/ubuntu.py start
```

Những lần sau:

```bash
python3 scripts/ubuntu.py start
```

Launcher build ứng dụng, chạy Java và Mochi. Dùng `Ctrl+C` để dừng cả hai.
Có thể dùng `--no-build` khi chủ động muốn chạy lại JAR đã có.

### Windows PowerShell

Sau khi chuẩn bị `.env` và database phát triển mới, mở terminal thứ nhất:

```powershell
.\backend\mvnw.cmd -f backend/pom.xml -DskipTests package
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:HOMESTAY_DATABASE_MIGRATE_ON_STARTUP = 'true'
java -jar backend/target/homestay-backend-1.0.0.jar
```

Mở terminal thứ hai, cũng ở thư mục gốc dự án:

```powershell
python ai-rag/app/server.py
```

Java phục vụ web và API ở `http://localhost:8080`. Mochi nghe nội bộ trên
`127.0.0.1:8091`, giao diện trợ lý được truy cập qua web Java.

Các lệnh trên chạy mã nguồn với cấu hình do lập trình viên chuẩn bị. Launcher đi kèm
bộ cài Windows dùng cấu hình riêng trong `%LOCALAPPDATA%\HomestayLocal`.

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

Kiểm thử tích hợp Java/SQL có bộ chạy riêng trong `backend/scripts/`, ví dụ trên Windows:

```powershell
powershell -NoProfile -File backend/scripts/test-all.ps1
```

Chỉ chạy tích hợp với cấu hình SQL kiểm thử có quyền tạo database tạm. Các ca
SQL không được tự chạy chỉ vì Maven build thành công, cần gọi đúng bộ chạy tương ứng.
Các CSV đóng góp cũ không nằm trong Git; công cụ nhập cần dữ liệu local,
xem [contributions/README.md](../contributions/README.md).

## 5. Đóng gói bộ cài Windows

Script đóng gói hiện sử dụng môi trường **Ubuntu, JDK 25 và Python 3.11+**.
Thực hiện từ repository đã có môi trường phát triển:

```bash
python3 scripts/ubuntu.py build
python3 scripts/build_windows_installer.py
python3 -m unittest scripts/test_windows_installer.py -v
```

Kết quả nằm trong `backend/target/windows-installer/`:

| File / thư mục | Vai trò |
| --- | --- |
| `Homestay-Setup-Windows.cmd` | Bộ cài tự giải nén, chuyển một file sang máy Windows |
| `SHA256SUMS.txt` | SHA-256 của bộ cài được tạo ở lần build đó |
| `payload/` | Nội dung được đóng gói, dùng để kiểm tra khi phát triển |

Sau khi kiểm tra, cập nhật bộ cài phân phối trong repository:

```bash
cp backend/target/windows-installer/Homestay-Setup-Windows.cmd setup/Homestay-Setup-Windows.cmd
cp backend/target/windows-installer/SHA256SUMS.txt setup/SHA256SUMS.txt
```

Kiểm tra cú pháp và manifest bằng PowerShell, không cài phần mềm:

```powershell
powershell -NoProfile -File installer/windows/test-installer.ps1 -PackageDirectory backend/target/windows-installer/payload
```

Để kiểm tra trực tiếp Python, cách truyền tham số cho tiến trình ngoài, mã lỗi và
timeout, thêm `-PythonExecutable` với đường dẫn tuyệt đối tới Python đang có:

```powershell
powershell -NoProfile -File installer/windows/test-installer.ps1 -PythonExecutable (Get-Command python.exe).Source -PackageDirectory backend/target/windows-installer/payload
```

Bộ cài 2.0.1 kiểm tra runtime bằng file `runtime-probe.py`, ghi nhật ký cài vào
`logs\setup.log`, lưu trạng thái vào `install-status.json` và chỉ ghi `ready` sau
khi launcher xác nhận Java, Mochi cùng kết nối database hoạt động. `diagnose.ps1`
kiểm tra trạng thái hiện tại; không hiển thị mật khẩu. Bộ kiểm thử không cài SQL
Server lên máy chạy test và không thay thế nghiệm thu trên Windows sạch.

Bộ cài mang theo JAR, frontend, schema, SQL mẫu và kho tài liệu Mochi. Java, Python
và SQL Server được tải khi cài trên máy đích. Cấu hình `.env`, secret và dữ liệu
nghiệp vụ của người build không được đưa vào payload.

## 6. Dịch vụ tùy chọn

- **Email:** xem [EMAIL_SETUP.md](../EMAIL_SETUP.md) cho dịch vụ gửi email và cấu hình sender.
- **Mochi/AI online:** xem [ai-rag/README.md](../ai-rag/README.md) cho biến môi trường và cách chạy dịch vụ.
- **Docker, Render, Vercel:** xem [DEPLOY.md](../DEPLOY.md).

Launcher của bộ cài Windows chủ động tắt email và loại key AI online khỏi môi trường
tiến trình. Cấu hình dịch vụ tùy chọn theo hướng dẫn chạy mã nguồn; việc chỉ thêm
key vào môi trường Windows không bật được chúng qua launcher của bộ cài.

## 7. Kiểm tra trước khi phân phối

- Xác nhận JAR, file cài và checksum thuộc cùng một bản build.
- Kiểm tra nội dung payload và các bài kiểm thử liên quan.
- Nghiệm thu trên Windows sạch: cài mới, UAC, đăng nhập, mở/dừng web, khởi động lại
  và chạy lại bộ cài trên dữ liệu đã có.
- Chỉ công bố các nền tảng và bước đã xác minh.

Hiện đã xác minh build, cấu trúc gói, cú pháp PowerShell và khả năng tương thích
hash mật khẩu của bộ cài với ứng dụng. Cài toàn bộ trên Windows sạch chưa được nghiệm thu.
