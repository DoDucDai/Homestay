# Chạy Homestay trên Ubuntu với SQL Server local

## Demo dùng chung dữ liệu online và chế độ dev

Chạy trong terminal trên máy:

```bash
python3 scripts/ubuntu.py demo
```

Mở `http://localhost:8080`. Nếu đang chạy dev ở cổng này, dùng
`python3 scripts/ubuntu.py demo --port 8082` rồi mở `http://localhost:8082`.
Demo chuyển tiếp toàn bộ giao diện và API tới bản Vercel đang triển khai,
dùng cùng backend Render, tài khoản, mật khẩu và trạng thái email online.
Những thay đổi chỉ có trong source local sẽ xuất hiện trong demo sau khi deploy.
Thao tác ghi trong demo sẽ thay đổi dữ liệu online dùng chung.

Hai tài khoản kiểm thử dùng chung là `admindemo` (quản trị viên) và `khachdemo`
(khách hàng). Đây là cùng tài khoản trong database online, không phải hai bản sao
được đồng bộ mật khẩu. Không tạo lại hoặc đặt lại mật khẩu khi proxy khởi động.
Backend chỉ cho ngoại lệ mật khẩu mặc định trên hai tên/vai trò này khi bật
`DEMO_ACCOUNTS_ENABLED=true` và cấu hình `DEMO_ACCOUNT_PASSWORD` khớp hash hiện có.
Không bật chế độ tài khoản demo khi dùng hệ thống cho dữ liệu thực.

Demo chỉ cần Python 3, không đọc `.env`, không chạy Java, SQL Server, migration
hoặc seed. Phiên đăng nhập demo có cookie riêng, không đè cookie của dev.
Proxy chỉ nghe ở loopback, giữ CSRF và thuộc tính bảo mật cookie. Mất kết nối
online sẽ báo lỗi; không tự đổi sang dữ liệu local.

Nếu trình duyệt cần HTTPS localhost để lưu cookie Secure, dùng chứng chỉ
localhost được máy tin cậy với hai tùy chọn `--tls-cert` và `--tls-key`.
Không bỏ kiểm tra chứng chỉ upstream hoặc bỏ thuộc tính Secure.

Lệnh `python3 scripts/ubuntu.py dev` vẫn dùng database local riêng và tự tải lại
code như trước. Dev từ chối SQL host online, ép URL backend về local và tắt
migration tự chạy. Mật khẩu trong database dev có thể khác tài khoản online.
Lệnh `start` cũ vẫn được giữ để tương thích.

Tiến độ và các bước còn chờ: [kế hoạch dùng chung dữ liệu](docs/KE_HOACH_DUNG_CHUNG_DU_LIEU.md).

Để chạy bài bảo vệ với 5 phòng mẫu, xem [hướng dẫn DEMO và cách tạo lại dữ liệu](docs/BAO_VE_THUC_TAP.md).

SSMS là phần mềm quản lý, còn dữ liệu của dự án nằm trong Microsoft SQL Server.
Ngày 15/11/2026, đã tạo SQL Server 2022 Developer trong Docker và khôi phục bản backup
`homestaymochi_autobackup_673993_2026-11-13T10-32-26.BAK` thành database `HomestayDB`.
Ứng dụng dùng database local này; dữ liệu Somee không bị sửa. Bản local là dữ liệu tại
thời điểm backup, không tự đồng bộ với Somee. Quản lý và chạy T-SQL bằng extension
**SQL Server (mssql)** trong VS Code.

## Cấu hình trên máy hiện tại

- GitHub `DoDucDai/Homestay` và bản local đã được đối chiếu cùng commit
  `13478e3cb032499a732ff9e7b8a054b6b37b8ead` trước khi thêm hỗ trợ Ubuntu.
- Build và chạy ứng dụng cần OpenJDK 25 LTS, Maven, Python 3, Node.js và VS Code.
- Database: `HomestayDB`, máy chủ `127.0.0.1`, cổng 1433; SQL login `homestay_local`.
- Container: `homestay-sqlserver`; cấu hình trong `compose.sqlserver.yaml`.
  Volume `homestay-sqlserver-data` giữ dữ liệu qua các lần dừng/tạo lại container;
  container tự khởi động lại khi Docker khởi động. Không xóa volume nếu cần giữ dữ liệu.
- Khôi phục được 3 cơ sở, 93 phòng, 17 dịch vụ và 3 tài khoản. Bản backup này không có
  khách lưu trú, booking hoặc hóa đơn. Không tạo thêm tài khoản hay đổi mật khẩu website.
- `.env` riêng trên máy chứa thông tin kết nối, cấu hình Mochi và secret local.
  File được bỏ qua bởi Git và chỉ chủ tài khoản đọc/ghi được (quyền 0600).
- Profile `Homestay Local` đã được thêm vào cấu hình VS Code của workspace.
  Khi kết nối bằng MSSQL, dùng `DB_PASSWORD` trong `.env`; mật khẩu không nằm trong settings.
  Dùng SQL Server Authentication, bật Encrypt và Trust server certificate cho server local.
- Cấu hình Somee cũ được giữ tại `.env.somee.local`; profile `Homestay Somee` vẫn còn.
  Mật khẩu quản trị SQL Server local nằm tại `.env.sqlserver.local`; mật khẩu ứng dụng
  nằm tại `.env`. Các file này có quyền 0600 và bị Git bỏ qua.
- Đã bỏ giới hạn dung lượng 30 MB từ Somee cho file dữ liệu local, cấu hình tăng file
  64 MB và recovery SIMPLE. Bản backup local đã kiểm tra nằm tại
  `database/backups/HomestayDB-local-20261115.bak` (Git bỏ qua).

## Chạy bằng terminal

### DEV nhanh: sửa code và kiểm tra ngay

Tại thư mục dự án, chạy:

```bash
python3 scripts/ubuntu.py dev
```

- Tự khởi động SQL Server trong `compose.sqlserver.yaml` nếu cần, chờ healthy;
  không tạo lại container hiện có, không reset/seed/migrate SQL.
- Yêu cầu cấu hình SQL local (`localhost` hoặc `127.0.0.1`, cổng `1433`)
  trong `.env`, database nghiệp vụ đã có schema. Không nhận database từ xa.
- Lần đầu mỗi phiên build bản DEV riêng tại `backend/target/dev`, không ghi đè
  JAR của lệnh `start --no-build` hoặc lớp đang được VS Code biên dịch.
- Mở **http://localhost:8080** (hoặc `SERVER_PORT` đã cấu hình).
- Sửa `frontend/` hoặc `ai-rag/web/`: lưu rồi refresh trình duyệt, không build Java.
- Sửa Java/resources/SQL migration: tự compile rồi restart backend sau khoảng
  1,5 giây không có thay đổi mới. Migration được copy làm tài nguyên nhưng **không chạy**.
- Sửa `ai-rag/app/`: tự restart Mochi. Thay đổi `.env` hoặc script launcher cần dừng/chạy lại.
- Lỗi compile: backend dừng, sửa và lưu lại để tự thử tiếp; không chạy code biên dịch dở.
- Restart backend làm mất phiên đăng nhập trong bộ nhớ; đăng nhập lại nếu cần.
- **Ctrl+C** dừng ứng dụng do lệnh này tạo; SQL Server và volume vẫn giữ nguyên.
  Nếu ứng dụng khác đang dùng cổng, lệnh báo lỗi, không tự dừng ứng dụng đó.

DEV luôn ép profile `dev`, chỉ lắng nghe loopback, tắt migration tự động (kể cả
bước 024 riêng của lệnh `start`). Không dùng DEV để deploy Render. Nếu schema thiếu,
dừng lại để xem xét migration riêng, không tự chạy schema/seed trên dữ liệu hiện có.
SQLite Mochi hiện có không được nhập lại kiến thức khi khởi động DEV; chỉ khởi tạo
và nhập bundle khi file SQLite chưa tồn tại. Thao tác trên website vẫn ghi dữ liệu
DEV như bình thường. Cần SQLite đã được khởi tạo với cấu trúc tương thích.

Watcher dùng Python chuẩn, không cài thêm thư viện hay DevTools. Mặc định heap tối đa
Java và Maven mỗi tiến trình 512 MB (RAM thực tế có thể cao hơn heap).
Thời gian compile được in bằng `DEV build OK (...s)` để đo trên máy thực tế.

### Chạy bản JAR như trước

Mở terminal tại thư mục dự án:

```bash
cd /home/ducdai/Project/Homestay
docker compose -f compose.sqlserver.yaml up -d
python3 scripts/ubuntu.py doctor
python3 scripts/ubuntu.py check-db
python3 scripts/ubuntu.py start
```

`check-db` chỉ chạy công cụ kiểm tra JDBC: mở rồi đóng kết nối, không khởi động Spring
hay chạy migration. `start` build JAR rồi chạy Java và Mochi cùng lúc.
Mở **http://localhost:8080**. Nhấn **Ctrl+C** để dừng cả hai tiến trình.

Nếu đã build và chưa sửa Java/frontend/resources, có thể dùng:

```bash
python3 scripts/ubuntu.py start --no-build
```

Trong VS Code, chọn **Terminal → Run Task** và chọn `Homestay: Run on Ubuntu`,
`Homestay: Check SQL Server connection` hoặc `Homestay: Build`.

Không cần PowerShell, `.cmd`, Live Server hoặc cài thư viện Python bổ sung để chạy
luồng này. Spring Boot phục vụ luôn HTML/CSS/JavaScript; frontend và API cùng cổng 8080.
Tài liệu và Support của Mochi được lưu riêng ở `ai-rag/data/assistant.sqlite3` trên máy local.

## Nâng cấp cấu trúc database khi khởi động

Mã gốc tự chạy các migration giá/phòng/tài khoản lúc Spring khởi động.
Đã thêm tùy chọn:

```dotenv
HOMESTAY_DATABASE_MIGRATE_ON_STARTUP=false
```

Script Ubuntu mặc định tắt migration; `.env` hiện tại cũng đặt `false`.
Các cách triển khai cũ giữ mặc định `true` khi không đặt biến này.
Chức năng kiểm tra định dạng tài khoản hiện có vẫn chỉ đọc SQL như trước.
Khi chạy `start` với cấu hình `dev` và `HomestayDB` trên máy local, script áp dụng riêng
các migration 024–026 cho bảng không đến, chỉ mục đọc vận hành và ngày sinh người lưu trú. Bước này giữ dữ liệu nghiệp vụ hiện có.

Các thao tác đặt phòng, sửa phòng, thanh toán hoặc tài khoản trong giao diện ghi vào
database local đang cấu hình trong `.env`. Không chạy lại `schema.sql` hoặc `seed_data.sql`
trên database đã khôi phục. Đã kiểm tra cấu trúc phù hợp với backend nên giữ migration tắt.
SQL login `homestay_local` có quyền quản lý trong `HomestayDB`, không có quyền quản trị
toàn SQL Server. Khởi động lại Java sau khi thay đổi thông tin kết nối.

## Chứng chỉ SQL trên Somee (cấu hình trước khi chuyển local)

Ngày 14/11/2026, JDBC từ máy này báo chứng chỉ SQL Server trên Somee đã hết hạn
lúc 20:05:25 ngày 13/11/2026 (UTC+7). Cấu hình Somee được giữ tại `.env.somee.local` dùng:

```dotenv
DB_ENCRYPT=true
DB_TRUST_SERVER_CERTIFICATE=true
```

**Đây là cách khắc phục tạm cho local:** kết nối vẫn được mã hóa nhưng không xác minh
chứng chỉ máy chủ. Sau khi Somee gia hạn chứng chỉ, đổi biến thứ hai về `false`
trong cấu hình Somee và bỏ chọn `Trust server certificate` trong profile `Homestay Somee`.
SQL Server local dùng chứng chỉ tự ký nên profile `Homestay Local` vẫn giữ tùy chọn này.
Production vẫn yêu cầu chứng chỉ hợp lệ; cấu hình production không được nới lỏng.

Đã gửi yêu cầu Somee xử lý chứng chỉ máy chủ SQL ngày 14/11/2026,
ticket **TTID4834848**. Nội dung và đường dẫn theo dõi nằm trong
[SOMEE_TLS_REQUEST.txt](SOMEE_TLS_REQUEST.txt). Đang chờ phản hồi; chưa xác nhận gia hạn thành công.

## Extension đã cài

| Phần dự án | Extension chính |
| --- | --- |
| Java 25, Maven, debug, test | `vscjava.vscode-java-pack` |
| Spring Boot | `vmware.vscode-boot-dev-pack` |
| Python/Mochi | `ms-python.python` (kèm Pylance và debugger) |
| SQL Server và T-SQL | `ms-mssql.mssql` |
| Dockerfile, Compose | `ms-azuretools.vscode-containers` |
| YAML | `redhat.vscode-yaml` |
| XML/POM | `redhat.vscode-xml` |
| Các script `.ps1` có sẵn | `ms-vscode.powershell` |

HTML, CSS, JavaScript, JSON, Markdown và Git đã có hỗ trợ tích hợp trong VS Code.
Extension PowerShell phục vụ các file cũ; script chạy Ubuntu không phụ thuộc `pwsh`.
Language server Java đi kèm runtime riêng, còn dự án build và chạy bằng JDK 25.
Các file `.vscode` chỉ dành cho máy này và đang được Git bỏ qua theo cấu hình của repo.

## Kết quả kiểm tra ngày 14/11/2026

Build JAR bằng Java 17/Maven thành công. JDBC đăng nhập được database Somee.
Backend `/api/health`, Mochi `/health`, trang landing và API `/api/public/rooms`
đều trả HTTP 200; API danh mục đọc được 93 phòng. Migration bị tắt trong lần chạy thử.
18 kiểm thử Mochi và 4 kiểm thử khởi tạo môi trường đều đạt.
Chưa chạy thử thao tác ghi nghiệp vụ hoặc gọi model AI thật.

Một kiểm thử cũ dùng cố định số tài liệu của bộ kiến thức trước đây; đã sửa để
đối chiếu đủ các slug trong bundle hiện tại và giữ kiểm tra bảo toàn chỉnh sửa/xóa của admin.

## Chạy khi không có Internet

SQL Server local đã được tạo bằng image có sẵn trên máy, lưu dữ liệu trong named volume.
Database và các chức năng quản lý không cần kết nối Somee. Chức năng AI hoặc gửi email
vẫn cần Internet khi gọi dịch vụ bên ngoài. Dừng riêng database bằng:

```bash
docker compose -f compose.sqlserver.yaml stop
```

## Kiểm tra sau khi tạo database local ngày 15/11/2026

`RESTORE VERIFYONLY` xác nhận backup nguồn hợp lệ; `DBCC CHECKDB` không báo lỗi.
Kết nối JDBC bằng tài khoản `homestay_local` thành công. Thao tác thêm/đọc dữ liệu trong
giao dịch rồi rollback thành công, không giữ lại dòng kiểm thử. Backend build offline
thành công; kiểm tra HTTP `/api/health`, trang landing và danh mục 93 phòng dùng database
local. Đã tạo backup local với checksum và xác nhận backup hợp lệ bằng `RESTORE VERIFYONLY`.

## Tài liệu chính thức

- [MSSQL cho VS Code](https://learn.microsoft.com/en-us/sql/tools/visual-studio-code-extensions/mssql/mssql-extension-visual-studio-code)
- [Java trong VS Code](https://code.visualstudio.com/docs/java/java-tutorial)
- [SQL Server trong Docker](https://learn.microsoft.com/en-us/sql/linux/install-upgrade/quickstart-install-docker)
- [Mã hóa và xác minh chứng chỉ JDBC](https://learn.microsoft.com/en-us/sql/connect/jdbc/connecting-with-ssl-encryption)
