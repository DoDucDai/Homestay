# Theo dõi triển khai Homestay dùng chung dữ liệu

Cập nhật ngày 01/12/2026. Mục tiêu: Vercel và demo local dùng cùng backend
Render và database Somee; dev và kiểm thử giữ database riêng.

## Trạng thái hiện tại

**Chưa deploy.** Khôi phục backup, diễn tập migration và 14 nhóm kiểm thử đã đạt.
Người dùng chốt hai tài khoản demo dùng chung: `admindemo` (admin) và `khachdemo`
(customer), yêu cầu mật khẩu test dễ nhớ. Bản mới giữ ngoại lệ demo có cấu hình
của bản online hiện tại, chỉ đúng hai tên/vai trò và đúng mật khẩu demo được cấu hình.
Không tự seed, không reset khi khởi động, không đổi tài khoản `admin` còn lại.
Bước đặt lại mật khẩu hai tài khoản demo được chuẩn bị riêng để chủ tài khoản tự thực hiện.

| Phần | Kết quả | Trạng thái |
| --- | --- | --- |
| Mã phát hành | Gồm giao diện tài khoản mới, FE/BE và migration 025–026, supervisor dev hiện có | Đã chuẩn bị, chưa push |
| Render hiện tại | Commit `2f0660b7bd6a8fe1a9b7cea464639a9e86c801fd`, deploy `dep-dc55uom1egvs73an57ug` | Chưa thay đổi |
| Health hiện tại | `/api/health` trả ready khi kiểm tra qua Chrome | Chỉ xác nhận trạng thái Spring |
| Backup Somee | `homestay_shared_20261201_1796100670240.bak`, 5.986.816 byte | VERIFYONLY và khôi phục thật đạt |
| Migration | Chạy đúng chuỗi Java hai lần trên bản sao độc lập | Hai lần đạt; 14 bảng gốc giữ nguyên dữ liệu cũ |
| Toàn vẹn database thử | DBCC CHECKDB | Đạt; đã dọn database thử |
| Kiểm thử tích hợp | `scripts/test_phase13.py` trên SQL local, database thử riêng | 14/14 nhóm đạt |
| Điều kiện tài khoản prod | Ngoại lệ demo tường minh cho đúng tên/vai trò; tài khoản khác vẫn chặn mật khẩu mặc định | 19 ca bảo vệ và kiểm tra bản sao SQL đạt |
| Email hiện có | Render dùng Brevo, EMAIL_VERIFICATION_ENABLED=true; SQL có 1 email đã xác thực | Chưa nghiệm thu gửi OTP thật trên bản mới |
| Demo local | `python3 scripts/ubuntu.py demo` chuyển toàn bộ UI/API qua Vercel | 21 test bảo vệ đạt; chờ trình duyệt thật |
| Dev | Database local và supervisor hiện có; chặn SQL online | Test bảo vệ đạt |
| Readiness mới | `/api/health/readiness` kiểm tra SQL SELECT 1, timeout, cache 5 giây | Build và kiểm thử JDBC giả lập đạt; chưa deploy |

## Bằng chứng kiểm thử

- `backend/target/shared-demo-20261130/rehearsal-998aff171777/result.json`:
  backup khôi phục thật, migration hai lần, đối chiếu 14 bảng gốc, CHECKDB và dọn database thử đều đạt.
- `before.json`, `after-1.json`, `after-2.json` trong cùng thư mục:
  số dòng và SHA-256 của toàn bộ cột cũ trong từng bảng giống nhau. Bao gồm mật khẩu,
  trạng thái email, giá phòng và chứng từ có trong backup; không xuất giá trị từng dòng.
- `backend/target/phase13/results.json`: 14/14 nhóm exit 0, gồm giao diện, Mochi,
  bảo mật, tài khoản, sở hữu booking, giá giờ/đêm, thời gian ở, tìm phòng,
  báo giá, xác nhận, dịch vụ, sổ thanh toán và vòng đời booking.
- Kiểm thử tài khoản tích hợp dùng mail giả lập; không chứng minh Brevo đã gửi thư thật.
- `backend/target/shared-demo-20261130/rehearsal-fec2bf5425d4/result.json`:
  kiểm tra prod thất bại với thông báo chứa demo credentials. Khôi phục thành công,
  đã dọn database thử; không chạy migration trong lần kiểm tra này.
- `backend/target/shared-demo-20261130/verification-summary.json`: tổng hợp các kết quả và cổng kiểm tra còn chặn.
- `python3 -m unittest discover -s scripts -p test_demo_proxy.py -v`: 21 kiểm tra đạt.
- `python3 -m unittest discover -s scripts -p test_shared_demo_rehearsal.py -v`: 11 kiểm tra bảo vệ đạt.
- Build Java 25/Maven offline và `DatabaseReadinessChecks` đạt.

Bản online hiện tại đã bật DEMO_ACCOUNTS_ENABLED và có mật khẩu demo cấu hình.
Bản phát hành giữ chính sách demo tương đương, mặc định tắt khi không có cấu hình.
Chỉ `admindemo/admin` và `khachdemo/customer` được ngoại lệ; sai tên, sai vai trò,
sai mật khẩu cấu hình, thiếu mật khẩu cấu hình hoặc hash không hợp lệ đều bị chặn.
Các tài khoản khác vẫn không được dùng mật khẩu mặc định trong prod. Không có
bước tạo lại hoặc đặt lại mật khẩu tự động. Chế độ này chỉ dành cho bản demo.

Đã chuẩn bị `backend/target/shared-demo-20261130/reset-demo-accounts-owner.sql`
để chủ tài khoản tự xem và thực hiện bước thay đổi thông tin đăng nhập trên Somee.
SQL kiểm tra đúng database, đúng user_id/tên/vai trò/phiên bản vừa đối chiếu;
transaction chỉ đổi hash, scheme và auth_version của hai tài khoản demo,
vô hiệu mã đang chờ của hai tài khoản. Giữ nguyên email, trạng thái xác thực,
liên kết khách và tài khoản admin khác. Script dùng hash PBKDF2 được tạo bằng
chính PasswordHashing của ứng dụng; không kết nối SQL trong bước chuẩn bị.
**Chưa thực hiện thay đổi mật khẩu online.**

## Dữ liệu và cấu hình đã ghi nhận

Schema online trước nâng cấp: 14 bảng, 115 cột, 25 chỉ mục, 74 ràng buộc,
43 định nghĩa CHECK/DEFAULT. Có 3 tài khoản, 1 email đã xác thực, 3 cơ sở,
93 phòng, 17 dịch vụ; bảng booking/thanh toán gốc chưa có dòng.
Đây là mốc chụp trước nâng cấp, không phải số liệu online liên tục cập nhật.

SHA-256 backup mới: `f5d60cfd9d54d7cfb1b70c96d074788029c53fd00b2c82c5bf59aa5f544babf2`.
Backup 30/11 cũ vẫn giữ riêng; bản mới đã VERIFYONLY, khôi phục, chạy migration
hai lần, kiểm tra prod theo cấu hình named-demo và CHECKDB thành công.
Database thử `HomestaySharedDemoTest_998aff171777` đã được dọn.
Backup nằm riêng trong `backend/target/shared-demo-20261130/backups/`.

Các cấu hình không bí mật đã kiểm tra trên Render:
APP_PUBLIC_URL trỏ Vercel, COOKIE_SECURE=true, MAIL_PROVIDER=brevo,
EMAIL_VERIFICATION_ENABLED=true, DEMO_ACCOUNTS_ENABLED=true trên bản cũ.
Không đọc/copy MAIL_API_KEY, DB_PASSWORD hoặc khóa ký token từ Render.

Bằng chứng riêng: `online-schema-before.json`, `auth-before.json`,
`schema-audit.sql`, `render-nonsecret-config-before.json`, `release-manifest.json`
trong thư mục target ở trên. Không đưa backup, thông tin đăng nhập,
URL quản trị có token, hash mật khẩu, OTP hoặc dữ liệu riêng vào Git.

## Các bước tiếp theo

1. Chủ tài khoản thực hiện SQL đặt lại hai tài khoản demo đã chuẩn bị;
   kiểm tra tăng auth_version, giữ nguyên email và đăng nhập lại cả hai tài khoản.
2. Hoàn tất chạy lại ba nhóm security-http, customer-accounts-http và
   booking-ownership-http sau thay đổi chính sách demo; lưu kết quả mới.
   Đối chiếu mốc backup 01/12 và dữ liệu phát sinh trước cửa sổ triển khai.
3. Chốt nhánh phát hành, kiểm tra bundle và push đúng commit; giữ working tree
   hiện tại của người dùng. Không dùng bản bundle cũ trước các sửa lỗi runner.
4. Nâng Render bằng commit cụ thể sau khi các cổng kiểm tra đạt. Giữ nguyên
   cấu hình mail bí mật, TLS và cookie an toàn. Không seed/reset tài khoản.
   Chạy đúng chuỗi migration đã diễn tập trong lần triển khai có kiểm soát;
   sau khi thành công tắt migration tự chạy cho các lần khởi động tiếp theo.
5. Kiểm tra `/api/health/readiness`, đối chiếu dữ liệu và trạng thái email,
   nghiệm thu OTP/quên mật khẩu thật, phân quyền và nghiệp vụ bằng bản ghi thử.
6. Chạy proxy trong terminal trên máy và nghiệm thu T01–T09 qua Vercel lẫn demo
   local. Không phát sinh giao dịch tiền thật. Ghi commit/config rollback.

## Cách chạy bộ diễn tập

```bash
python3 scripts/rehearse_shared_demo.py --prepare-only
python3 scripts/rehearse_shared_demo.py
python3 scripts/rehearse_shared_demo.py --production-check-only
python3 scripts/rehearse_shared_demo.py --demo-accounts
```

Prepare-only chỉ kiểm tra backup/phạm vi, không chạy Docker hoặc SQL.
Lệnh đầy đủ khôi phục vào database mới `HomestaySharedDemoTest_` có mã ngẫu nhiên,
chạy migration hai lần, kiểm tra tài khoản prod, so sánh dữ liệu gốc và CHECKDB.
Production-check-only chỉ kiểm tra tài khoản trên bản sao, không chạy migration.
Mặc định dọn đúng database thử đã tạo; không dùng REPLACE hoặc ghi vào Somee/HomestayDB.
Chỉ chấp nhận container Microsoft SQL Server đang chạy, gắn cổng 127.0.0.1:1433.

Phiên chạy lệnh của trợ lý bị chặn Docker và SQL local. Chính sách phê duyệt tự động
đã từ chối nâng quyền; các lần diễn tập và integration thành công ở trên do người dùng
chạy lệnh cụ thể trong terminal trên máy, trợ lý đọc lại bằng chứng được lưu.
Chrome và phiên đăng nhập dịch vụ vẫn sử dụng được. Tiến trình proxy thử trong
môi trường thực thi không truy cập được từ Chrome; đã dừng, chưa nghiệm thu demo local.

Tham khảo timeout JDBC: https://learn.microsoft.com/en-us/sql/connect/jdbc/understand-timeouts

`--demo-accounts` chỉ bật chính sách named-demo trên database thử độc lập.
Không có tùy chọn này, runner ép kiểm tra strict-production, không tự kế thừa
ngoại lệ từ môi trường terminal. Nó không sửa cấu hình Render hoặc tài khoản online.
