# Theo dõi triển khai Homestay dùng chung dữ liệu

Cập nhật ngày 01/12/2026 cho lượt triển khai bắt đầu 30/11. Mục tiêu: Vercel và demo local dùng cùng backend
Render và database Somee; dev và kiểm thử giữ database riêng.

## Kết quả thực hiện

| Phần | Kết quả | Trạng thái |
| --- | --- | --- |
| Mã local mới nhất | Đã đọc đầy đủ working tree, gồm migration 025–026 và supervisor dev chưa commit | Đã kiểm tra |
| Render | Commit đang live `2f0660b7bd6a8fe1a9b7cea464639a9e86c801fd`, deploy `dep-dc55uom1egvs73an57ug` | Đã xác nhận qua Chrome |
| Health online | `/api/health` trả `{"success":true,"status":"ready"}` sau khi Render thức dậy | Đạt trong lần kiểm tra này |
| Backup online | Somee báo thành công, file `homestay_pre_shared_20261130_1796057616433.bak`, 5.855.744 byte | Đã tải về máy, kiểm tra kích thước và lưu SHA-256; chưa khôi phục thử |
| Schema online | Đã đọc 14 bảng, 115 cột, 25 chỉ mục, 74 ràng buộc và 43 định nghĩa CHECK/DEFAULT | Đã lưu hiện trạng |
| Tài khoản | Có 3 tài khoản, 1 email đã xác thực; lưu SHA-256 đối chiếu mật khẩu và trạng thái email ngay trong SQL | Đã có mốc trước nâng cấp |
| Demo local | Đã thêm `python3 scripts/ubuntu.py demo`, chuyển tiếp toàn bộ UI/API/tài nguyên qua Vercel | Mã đã có trên máy; chờ nghiệm thu trình duyệt |
| Dev | Giữ supervisor tự tải lại code và database local, ép URL local, chặn SQL online | Kiểm thử bảo vệ đạt |

Mã đối chiếu tài khoản được tính trong SQL; kết quả lưu chỉ gồm digest,
không xuất mật khẩu, hash mật khẩu, địa chỉ email hoặc mã OTP ra báo cáo.
Không chạy migration, seed/reset tài khoản hoặc đổi mật khẩu trên online trong lượt này.

## Kiểm thử bản local hiện tại

- `python3 -m unittest discover -s scripts -p test_demo_proxy.py -v`: **21/21 đạt**.
- `node --test backend/src/test/js/*.test.cjs`: **29/29 tệp đạt**.
- Build Java 25/Maven offline, thư mục build riêng: **thành công**.
- `HourlyPricingChecks` và `NightlyPricingChecks`: **đạt** trên bản build mới.

Các test proxy dùng HTTP loopback với upstream giả lập. Đã kiểm tra cookie
riêng cho demo, logout, Secure/HttpOnly/SameSite, CSRF, idempotency, redirect,
chặn origin/Host không tin cậy, giới hạn body và lỗi 502/504 không dùng SQL local.
Dev vẫn dùng `HomestayDB` trên SQL local như trước; không áp quy tắc đổi tên
database làm gián đoạn môi trường phát triển đang có.

Chưa xác nhận các ca T01–T09 end-to-end, HTTPS localhost, OTP và tích hợp SQL
của bản phát hành. `/api/health` hiện chỉ đọc trạng thái Spring; chưa phải phép
kiểm tra SQL trực tiếp theo yêu cầu nghiệm thu.

## Bằng chứng trên máy

- `backend/target/shared-demo-20261130/online-schema-before.json`: schema và metadata backup.
- `backend/target/shared-demo-20261130/auth-before.json`: digest và số lượng tài khoản trước nâng cấp.
- `backend/target/shared-demo-20261130/schema-audit.sql`: truy vấn chỉ đọc đã dùng.
- `backend/target/shared-demo-20261130/backups/`: bản backup mới đã tải, có header TAPE và kích thước khớp Somee.
- `backend/target/shared-demo-20261130/shared-demo-release.bundle`: gói Git của nhánh phát hành chuẩn bị.
- `backend/target/shared-demo-20261130/release-manifest.json`: commit, nhánh và trạng thái chưa push/deploy.
- `backend/target/shared-demo-20261130/source-audit.json`: dấu mã nguồn và đối chiếu migration/API tĩnh.

File trong `backend/target` là bằng chứng vận hành riêng, không đưa vào bản phát hành.
Không lưu thông tin đăng nhập, URL quản trị có token hoặc backup SQL vào Git.

## Những điểm đang chặn

1. Phiên thực thi bị từ chối truy cập Docker socket. Chưa thể phục hồi backup
   vào SQL thử nghiệm hoặc chạy các bộ SQL integration.
2. Tiến trình demo khởi động được trong môi trường thực thi, nhưng Chrome trên
   máy trả `ERR_CONNECTION_REFUSED` khi truy cập cổng 8082. Đã dừng tiến trình
   thử này; chưa coi URL demo local là đã nghiệm thu. Cần chạy proxy trong
   terminal trên máy hoặc cấp quyền thực thi truy cập mạng local phù hợp.
3. Đã tải backup từ Somee về máy và lưu dưới thư mục bằng chứng ở trên. Kích thước
   5.855.744 byte khớp Somee; đã lưu SHA-256. Điều này chưa xác nhận backup khôi
   phục được. Ảnh bằng chứng chưa chụp được do Chrome timeout; thông báo thành
   công và đúng file đã được kiểm tra trực tiếp trong Backup file manager.
4. GitHub và Render đã đăng nhập qua Chrome. Việc hợp nhất/push và deploy chỉ
   thực hiện với bản mã đã chốt; chưa đổi deployment hoặc cấu hình online.

## Thứ tự tiếp tục

1. Khôi phục bản backup mới đã tải sang SQL thử riêng. Kiểm tra
   khả năng khôi phục trước khi thay đổi database online.
2. Đối chiếu schema thực tế với migration. Số 010 và 011 có nội dung khác
   giữa nhánh đang deploy và nhánh phát triển; không suy ra đã chạy theo số.
3. Chạy thử migration 010–026 cần thiết trên bản sao, kiểm tra lại digest
   tài khoản và số liệu nghiệp vụ. Không chạy schema/seed tạo lại dữ liệu demo.
4. Chạy SQL integration, đăng nhập, xác thực email, đặt phòng và thanh toán
   thử trên database riêng; hoàn thiện health kiểm tra SQL có timeout.
5. Chốt và push nhánh phát hành chứa đủ FE/BE cùng phiên bản, giữ giao diện
   tài khoản mới. Ghi lại commit/config cũ, migration đã thử và phương án rollback.
6. Nâng online có kiểm soát, tắt seed và migration tự chạy, kiểm tra lại qua
   Vercel. Sau đó chạy T01–T09 ở cả Vercel và demo local bằng bản ghi thử có đánh dấu.

Chưa có giai đoạn nào được nghiệm thu toàn bộ. Backup mới và các test đạt
ở trên không thay cho việc khôi phục thử hoặc nghiệm thu online.

## Quyền thực thi đang chờ áp dụng

Sau khi người dùng báo đã cập nhật quyền, kiểm tra lại vẫn nhận lỗi truy cập
Docker socket và không kết nối được SQL local từ tiến trình chạy lệnh. Yêu cầu
đọc trạng thái Docker bằng quyền cao hơn bị chính sách phê duyệt tự động từ chối
vì phiên không cho nâng quyền thực thi. Chưa khôi phục thử, chạy SQL integration,
push hoặc deploy bản chuẩn bị. Chrome và phiên đăng nhập các dịch vụ vẫn sử dụng được.
