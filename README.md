# Homestay

Hệ thống quản lý chuỗi homestay và đặt phòng trực tuyến, gồm quản lý cơ sở, phòng,
khách hàng, đặt phòng, vận hành lưu trú, dịch vụ, thanh toán và trợ lý Mochi.

README này hướng dẫn cài và sử dụng bản local trên Windows. Người phát triển
và triển khai hệ thống xem phần [Tài liệu kỹ thuật](#7-tài-liệu-kỹ-thuật).

**[Tải bộ cài Windows](https://github.com/DoDucDai/Homestay/raw/refs/heads/main/setup/Homestay-Setup-Windows.cmd)**
· [Chạy từ mã nguồn](installer/README.md)
· [Triển khai](DEPLOY.md)

## 1. Yêu cầu hệ thống

| Thành phần | Yêu cầu |
| --- | --- |
| Hệ điều hành | Windows 10 22H2 hoặc Windows 11 |
| Kiến trúc | Intel/AMD 64-bit, x64 |
| Bộ nhớ RAM | Từ 8 GB |
| Dung lượng trống | Tối thiểu 8 GB khi cài mới |
| Quyền sử dụng | Tài khoản Windows có quyền Administrator |
| Kết nối mạng | Internet để tải các thành phần ở lần cài đầu |

Bộ cài **2.0.1** tự chuẩn bị Java 25, Python portable và SQL Server 2022 Express. Người dùng
bản cài sẵn không cần chuẩn bị Git, Maven, Node.js hoặc VS Code.

Phiên bản bộ cài hiện tại dành cho Windows x64. Windows ARM và Windows Server
nằm ngoài phạm vi hỗ trợ của bộ cài này.

## 2. Cài đặt trên Windows

### Bước 1 — Tải file cài đặt

Tải **[Homestay-Setup-Windows.cmd](https://github.com/DoDucDai/Homestay/raw/refs/heads/main/setup/Homestay-Setup-Windows.cmd)**
về máy, dung lượng khoảng **82 MB**. Chỉ cần chuyển file này sang máy muốn cài.

Nếu mở file từ giao diện GitHub, chọn **Download raw file** để tải đúng file gốc.
Đuôi file cần giữ là `.cmd`.

Có thể đối chiếu SHA-256 với [setup/SHA256SUMS.txt](setup/SHA256SUMS.txt):

```powershell
Get-FileHash .\Homestay-Setup-Windows.cmd -Algorithm SHA256
```

### Bước 2 — Khởi chạy bộ cài

1. Nhấp đúp `Homestay-Setup-Windows.cmd`.
2. Xác nhận quyền Administrator khi Windows hiển thị yêu cầu.
3. Đọc thông tin thành phần và điều khoản trong hộp thoại của bộ cài, chọn đồng ý để tiếp tục.
4. Giữ cửa sổ cài đặt mở trong lúc tải và cấu hình môi trường.

Bộ cài thực hiện các bước sau:

- Chuẩn bị Java 25 và Python portable trong thư mục ứng dụng.
- Cài instance SQL Server Express riêng có tên `HOMESTAYLOCAL`.
- Tạo database `HomestayLocal`, tài khoản ứng dụng và dữ liệu mẫu.
- Tạo shortcut mở web, dừng web, xem tài khoản và kiểm tra môi trường trên Desktop.
- Kiểm tra web, Mochi và kết nối database trước khi mở trình duyệt.

Nếu SQL Server yêu cầu khởi động lại Windows, lưu công việc rồi khởi động lại máy.
Bộ cài đăng ký tiếp tục ở lần đăng nhập kế tiếp và có thể yêu cầu quyền Administrator lần nữa.

### Bước 3 — Đăng nhập vào hệ thống

Chỉ khi kiểm tra web, Mochi và database thành công, bộ cài báo màu xanh
**CAI DAT HOAN TAT**, mở trang web và file thông tin đăng nhập bằng Notepad.
Nếu có lỗi, cửa sổ hiển thị bước bị lỗi và đường dẫn log; chạy lại bộ cài mới để tiếp tục.

| Tài khoản | Tên đăng nhập | Nơi xem mật khẩu |
| --- | --- | --- |
| Quản trị viên | `admin` | Shortcut **Homestay - Tai khoan** |
| Khách hàng demo | `khach` | Shortcut **Homestay - Tai khoan** |

Mật khẩu được tạo ngẫu nhiên riêng trên từng máy. Thông tin đăng nhập và địa chỉ
web cũng nằm trong `%LOCALAPPDATA%\HomestayLocal\DANG-NHAP.txt`.

Địa chỉ thường dùng là `http://localhost:8080`. Khi cổng này đã có ứng dụng khác
sử dụng lúc cài, địa chỉ được chọn sẽ được ghi trong file `DANG-NHAP.txt`.

### Bước 4 — Kiểm tra sau cài đặt

- Trang chủ hiển thị danh sách phòng mẫu.
- Đăng nhập bằng tài khoản được cung cấp, mở được khu vực tương ứng với quyền tài khoản.
- Tài khoản quản trị xem được danh sách phòng và khách hàng.
- Mở **Homestay - Kiem tra**: Java/Python/Application là `Present`, SQL Server là
  `Running`, Web + database và Mochi là `Ready` khi web đang chạy.

Có thể kiểm tra bằng PowerShell:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$env:LOCALAPPDATA\HomestayLocal\diagnose.ps1"
```

Database mới có **5 phòng** và **2 dịch vụ demo**. Các thông tin này phục vụ kiểm tra
và làm quen với hệ thống, có thể quản lý tiếp trong giao diện quản trị.

## 3. Sử dụng hằng ngày

| Shortcut trên Desktop | Chức năng |
| --- | --- |
| **Homestay - Mo web** | Khởi động dịch vụ ứng dụng và mở trình duyệt |
| **Homestay - Dung web** | Dừng Java và Mochi, giữ lại database |
| **Homestay - Tai khoan** | Mở thông tin tài khoản và địa chỉ web |
| **Homestay - Kiem tra** | Kiểm tra môi trường, kết nối web/database và xem vị trí log |

Đóng tab trình duyệt không dừng các dịch vụ nền. Dùng shortcut **Homestay - Dung web**
khi muốn dừng ứng dụng. Dịch vụ SQL Server riêng vẫn được giữ lại và khởi động cùng Windows.

## 4. Dữ liệu và cấu hình

Thư mục cài đặt mặc định:

```text
%LOCALAPPDATA%\HomestayLocal
```

| Vị trí / thành phần | Nội dung |
| --- | --- |
| `DANG-NHAP.txt` | Tài khoản và địa chỉ web của máy hiện tại |
| `settings.json` | Cấu hình và secret được bảo vệ theo tài khoản Windows cài ứng dụng |
| `logs\` | Log khởi động và lỗi ứng dụng |
| `logs\setup.log` | Nhật ký các bước cài đặt và thông báo lỗi |
| `install-status.json` | Trạng thái lần cài gần nhất: `installing`, `reboot_required`, `failed`, `cancelled`, `ready` |
| `data\assistant.sqlite3` | Tài liệu Mochi và dữ liệu hỗ trợ cục bộ |
| Instance `HOMESTAYLOCAL`, database `HomestayLocal` | Tài khoản, phòng, khách hàng và nghiệp vụ lưu trú |

**Mỗi máy dùng database độc lập.** Tài khoản và đơn đặt phòng tạo trên máy local
không tự đồng bộ với website triển khai hoặc máy khác.

Chạy lại bộ cài giữ cấu hình, tài khoản và dữ liệu đã tạo, đồng thời có thể cập nhật
các file ứng dụng. Phiên bản thay đổi schema cần có hướng dẫn nâng cấp tương ứng.
Giữ `settings.json` khi cài lại trên cùng máy và tài khoản Windows.

Trước khi gỡ SQL Server hoặc chuyển dữ liệu sang máy khác, sao lưu database SQL Server
và thư mục dữ liệu Mochi. File `DANG-NHAP.txt` chứa mật khẩu, chỉ chia sẻ cho người được phép sử dụng.

## 5. Phạm vi bản local

| Nhóm chức năng | Cách hoạt động |
| --- | --- |
| Cơ sở, phòng và khách hàng | Sử dụng SQL Server trên máy cài |
| Đặt phòng, nhận/trả phòng và dịch vụ | Thực hiện trên dữ liệu local |
| Thanh toán | Bật chế độ giả lập để kiểm tra luồng nghiệp vụ |
| Mochi | Khởi động cùng ứng dụng. Tra lịch theo giờ hoặc qua đêm và trả lời câu hỏi thường gặp bằng dữ liệu Homestay, dùng được khi khóa OpenRouter để trống. |
| Gửi email và mô hình AI online | Chưa bật trong launcher bản cài, cần cấu hình riêng khi chạy từ mã nguồn |

Các giao dịch trong chế độ giả lập không thu hoặc hoàn tiền thật.
Hướng dẫn cấu hình email nằm trong [EMAIL_SETUP.md](EMAIL_SETUP.md), phần Mochi
nằm trong [ai-rag/README.md](ai-rag/README.md).

Bộ cài đã qua kiểm tra build, cấu trúc gói, checksum và cú pháp PowerShell.
Quy trình cài toàn bộ trên máy Windows sạch chưa được nghiệm thu.

## 6. Xử lý sự cố

| Hiện tượng | Cách kiểm tra / xử lý |
| --- | --- |
| Tải về một trang HTML thay vì file cài | Tải lại bằng nút **Download raw file** trên GitHub |
| Bộ cài báo thiếu RAM, dung lượng hoặc sai kiến trúc | Đối chiếu bảng yêu cầu hệ thống trước khi chạy lại |
| Tải môi trường thất bại | Kiểm tra Internet và thông báo trong cửa sổ, sau đó chạy lại cùng file cài |
| `Cannot overwrite variable HOME` hoặc Python báo `SyntaxError` ở bộ cài cũ | Tải lại bộ cài 2.0.1 và chạy trên cùng tài khoản Windows; giữ nguyên thư mục HomestayLocal |
| `Keyword not supported: 'DataSource'` | Tải bộ cài 2.0.1 và chạy lại, không xóa dữ liệu hoặc cài lại SQL Server |
| SQL Server yêu cầu khởi động lại | Lưu công việc, khởi động lại Windows và cho phép bộ cài tiếp tục |
| Không biết tài khoản hoặc địa chỉ web | Mở shortcut **Homestay - Tai khoan** |
| Trình duyệt không mở được web | Chạy **Homestay - Mo web**, kiểm tra địa chỉ trong `DANG-NHAP.txt` |
| Báo cổng đang được sử dụng | Kiểm tra ứng dụng đang dùng cổng web hoặc cổng Mochi `8091`, dừng đúng ứng dụng rồi mở lại Homestay |
| Báo instance/database không thuộc bộ cài | Giữ dữ liệu hiện tại, kiểm tra nguồn instance `HOMESTAYLOCAL` trước khi cấu hình tiếp |
| Web dừng khi khởi động | Đọc `logs\web.err.log`, `logs\web.out.log` và các file `logs\mochi.*.log` |
| Bộ cài báo chưa hoàn tất | Mở `logs\setup.log` và log của bước tương ứng như `python-probe.log`, `sql-setup.log`, `database-pricing.log`, `startup-check.log` |

Log cài SQL Server thường nằm tại:

```text
C:\Program Files\Microsoft SQL Server\160\Setup Bootstrap\Log\Summary.txt
```

Khi báo lỗi, ghi lại bước đang thực hiện và thông báo lỗi liên quan. Ẩn mật khẩu,
secret và thông tin khách hàng trước khi gửi log.

## 7. Tài liệu kỹ thuật

| Tài liệu | Nội dung |
| --- | --- |
| [installer/README.md](installer/README.md) | Chạy từ mã nguồn, build, kiểm thử và đóng gói bộ cài |
| [installer/windows/HUONG-DAN.txt](installer/windows/HUONG-DAN.txt) | Hướng dẫn sử dụng bản cài |
| [DEPLOY.md](DEPLOY.md) | Cấu hình Docker, Render và Vercel |
| [EMAIL_SETUP.md](EMAIL_SETUP.md) | Cấu hình dịch vụ gửi email |
| [ai-rag/README.md](ai-rag/README.md) | Khởi chạy và cấu hình Mochi |

Công nghệ chính: **Java 25 · Spring Boot · SQL Server · HTML/CSS/JavaScript · Python**.

| Thư mục | Vai trò |
| --- | --- |
| `backend/` | API, bảo mật và nghiệp vụ Java |
| `frontend/` | Giao diện, font và ảnh phòng |
| `database/` | Schema, migration và SQL mẫu |
| `ai-rag/` | Dịch vụ Mochi và giao diện trợ lý |
| `installer/` | Mã nguồn bộ cài và hướng dẫn kỹ thuật |
| `setup/` | File cài Windows đã đóng gói |
| `scripts/`, `docker/` | Công cụ chạy, build, kiểm thử và triển khai |

File cấu hình thật, backup, dữ liệu vận hành và tài liệu nội bộ được giữ ngoài Git.
Các file `.env.example` chỉ là mẫu cấu hình.
