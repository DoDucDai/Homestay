# Theo dõi triển khai Homestay dùng chung dữ liệu

Cập nhật ngày 01/12/2026. Mục tiêu: Vercel và demo local dùng cùng backend
Render và database Somee; dev và kiểm thử giữ database riêng.

## Trạng thái hiện tại

**Chưa deploy.** Khôi phục backup, diễn tập migration và 14 nhóm kiểm thử đã đạt.
Kiểm tra tài khoản theo điều kiện prod của bản mới phát hiện mật khẩu mặc định;
người dùng đã chọn đổi mật khẩu trên web online, giữ nguyên quy tắc chặn của bản mới.
Không đổi mật khẩu bằng SQL hoặc nới điều kiện khởi động để vượt kiểm tra.

| Phần | Kết quả | Trạng thái |
| --- | --- | --- |
| Mã phát hành | Gồm giao diện tài khoản mới, FE/BE và migration 025–026, supervisor dev hiện có | Đã chuẩn bị, chưa push |
| Render hiện tại | Commit `2f0660b7bd6a8fe1a9b7cea464639a9e86c801fd`, deploy `dep-dc55uom1egvs73an57ug` | Chưa thay đổi |
| Health hiện tại | `/api/health` trả ready khi kiểm tra qua Chrome | Chỉ xác nhận trạng thái Spring |
| Backup Somee | `homestay_pre_shared_20261130_1796057616433.bak`, 5.855.744 byte | VERIFYONLY và khôi phục thật đạt |
| Migration | Chạy đúng chuỗi Java hai lần trên bản sao độc lập | Hai lần đạt; 14 bảng gốc giữ nguyên dữ liệu cũ |
| Toàn vẹn database thử | DBCC CHECKDB | Đạt; đã dọn database thử |
| Kiểm thử tích hợp | `scripts/test_phase13.py` trên SQL local, database thử riêng | 14/14 nhóm đạt |
| Điều kiện tài khoản prod | Bản sao khôi phục có tài khoản dùng mật khẩu mặc định | Đang chặn deploy; người dùng chọn đổi mật khẩu |
| Email hiện có | Render dùng Brevo, EMAIL_VERIFICATION_ENABLED=true; SQL có 1 email đã xác thực | Chưa nghiệm thu gửi OTP thật trên bản mới |
| Demo local | `python3 scripts/ubuntu.py demo` chuyển toàn bộ UI/API qua Vercel | 21 test bảo vệ đạt; chờ trình duyệt thật |
| Dev | Database local và supervisor hiện có; chặn SQL online | Test bảo vệ đạt |
| Readiness mới | `/api/health/readiness` kiểm tra SQL SELECT 1, timeout, cache 5 giây | Build và kiểm thử JDBC giả lập đạt; chưa deploy |

## Bằng chứng kiểm thử

- `backend/target/shared-demo-20261130/rehearsal-6ab9287d638b/result.json`:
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
- `python3 -m unittest discover -s scripts -p test_shared_demo_rehearsal.py -v`: 10 kiểm tra bảo vệ đạt.
- Build Java 25/Maven offline và `DatabaseReadinessChecks` đạt.

Bản online cũ cho phép ngoại lệ có cấu hình cho tài khoản demo đúng vai trò;
bản mới chặn mật khẩu mặc định trong prod. Vì vậy các bộ nghiệp vụ đạt chưa đủ
để kết luận bản mới sẽ khởi động với tài khoản online. Người dùng đã chọn đổi
mật khẩu bị ảnh hưởng trên web hiện tại. Người dùng tự nhập và lưu mật khẩu mới;
không gửi mật khẩu qua chat và không lưu vào tài liệu hay Git.

## Dữ liệu và cấu hình đã ghi nhận

Schema online trước nâng cấp: 14 bảng, 115 cột, 25 chỉ mục, 74 ràng buộc,
43 định nghĩa CHECK/DEFAULT. Có 3 tài khoản, 1 email đã xác thực, 3 cơ sở,
93 phòng, 17 dịch vụ; bảng booking/thanh toán gốc chưa có dòng.
Đây là mốc chụp trước nâng cấp, không phải số liệu online liên tục cập nhật.

SHA-256 backup: `df4b8dc6d2c6355d185d8df33d36288757adcc88985c7fe137d4c9653de64569`.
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

1. Đổi mật khẩu mặc định trên web online và xác nhận đăng nhập lại.
2. Lấy backup mới sau khi đổi mật khẩu, cập nhật metadata và mốc đối chiếu.
   Chạy lại diễn tập trên chính backup mới; bản backup cũ vẫn chứa mật khẩu cũ
   nên không dùng nó để kết luận mật khẩu online đã được đổi.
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
