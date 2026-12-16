# Demo Homestay trong 5 phút

Mở [trang tìm phòng](../../frontend/pages/explore.html) trong trình soạn thảo và [website](https://homestay-mochi-demo.vercel.app/) trong trình duyệt. Chọn ngày ở, số khách và một phòng còn trống. Giữ nguyên lựa chọn này khi chuyển từ giao diện sang mã nguồn.

## 1. Tìm phòng · 1 phút

Trong [guest-room-search.js](../../frontend/js/guest-room-search.js), tìm `/api/public/rooms/search`. Mở thẻ Network của trình duyệt, lọc theo `rooms/search` và thay đổi số khách. Chỉ ra tham số thay đổi trong yêu cầu và danh sách phòng trả về.

[GuestRoomSearchController](../../backend/src/main/java/com/homestay/controller/GuestRoomSearchController.java) tiếp nhận yêu cầu. Mở [GuestRoomSearch](../../backend/src/main/java/com/homestay/controller/GuestRoomSearch.java) để giải thích cách lọc. Kết quả tìm kiếm cho biết tình trạng phòng tại thời điểm tra cứu. Khách vẫn có thể mất phòng trước khi xác nhận.

## 2. Báo giá · 1 phút

Đăng nhập bằng tài khoản khách demo rồi chọn thời gian lưu trú. Trong [guest-quotes.js](../../frontend/js/guest-quotes.js), tìm `apiPost('/guest/quotes'`. Theo yêu cầu này tới [GuestQuoteController](../../backend/src/main/java/com/homestay/controller/GuestQuoteController.java) và [GuestQuoteService](../../backend/src/main/java/com/homestay/controller/GuestQuoteService.java).

Chỉ ra mã báo giá và phiên bản mà giao diện gửi lại khi kiểm tra giá. Nếu giảng viên hỏi về giá cuối tuần, mở [NightlyPricing](../../backend/src/main/java/com/homestay/controller/NightlyPricing.java).

## 3. Hai khách cùng chọn một phòng · 2 phút

Mở [guest-confirmation.js](../../frontend/js/guest-confirmation.js), tìm `attempt.key` rồi mở [GuestConfirmationController](../../backend/src/main/java/com/homestay/controller/GuestConfirmationController.java). Theo phương thức `confirm` tới [GuestConfirmationService](../../backend/src/main/java/com/homestay/controller/GuestConfirmationService.java).

| Tình huống | Đoạn mã cần chỉ | Ý nghĩa |
| --- | --- | --- |
| Khách gửi lại cùng yêu cầu | `replay` | Kiểm tra khóa yêu cầu để tránh tạo đơn lặp. |
| Hai khách chọn trùng lịch | [RoomSchedule.lockRoom](../../backend/src/main/java/com/homestay/controller/RoomSchedule.java) và [StayTiming.requireAvailable](../../backend/src/main/java/com/homestay/controller/StayTiming.java) | SQL Server khóa bản ghi phòng bằng `XLOCK,HOLDLOCK`. Sau khi lấy khóa, hệ thống kiểm tra lại lịch trước khi ghi đơn. |
| Ghi đơn xong nhưng ghi chi tiết thất bại | `transaction` trong GuestConfirmationService | Hoàn tác giao dịch khi có lỗi để tránh lưu đơn dở dang. |

Trong [schema.sql](../../database/schema.sql), tìm `GuestBookingReservations`. Giải thích mối liên hệ giữa báo giá, đơn đặt phòng và thông tin đã chấp nhận. Trên dữ liệu dùng chung, có thể dừng trước nút xác nhận và trình bày phần ghi đơn bằng mã nguồn.

## 4. Minh họa kiểm thử · 1 phút

Mở [kiểm thử xác nhận](../../backend/src/test/js/guest-confirmation.test.cjs) và chạy từ thư mục gốc.

```bash
node --test backend/src/test/js/guest-confirmation.test.cjs
```

Đây là kiểm thử hành vi giao diện. Để kiểm chứng giao dịch đồng thời cần chạy [kiểm thử tích hợp](../../scripts/README.md#kiểm-thử) trên SQL Server thử nghiệm.

## Chuẩn bị trước buổi trình bày

- Dùng `python3 ubuntu.py` để build và chạy local với môi trường đã [cấu hình](../../README.md#2-cấu-hình-database-và-ứng-dụng). Mở [localhost:8080](http://localhost:8080) nếu giữ cổng mặc định.
- Dùng `python3 ubuntu.py demo --port 8082` nếu muốn truy cập bản online qua [localhost:8082](http://localhost:8082). Chế độ này cần Internet và dùng dữ liệu online.
- Mở trước trang web để máy chủ có thời gian khởi động. Đóng tab chứa thông tin đăng nhập, cấu hình và log trước khi chia sẻ màn hình. Chế độ trình bày chỉ thu gọn danh sách file.
