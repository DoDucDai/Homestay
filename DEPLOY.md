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

## Quản lý cơ sở và ảnh phòng

- Sao lưu SQL Server trước khi nâng cấp và kiểm tra dung lượng còn trống. Nếu tắt tự nâng cấp, áp dụng `database/migrations/032_property_room_photos.sql` trên đúng database sau bản 031 và trước khi chạy backend mới. Tài khoản nâng cấp cần quyền tạo bảng, sequence và sửa bảng. Các cơ sở hiện có tiếp tục nhận đơn.
- Quản trị viên vào **Cơ sở → Thêm cơ sở**. Chỉ nhập điện thoại và email dành cho khách vì hai trường này xuất hiện trên trang chi tiết phòng. Chọn **Quản lý phòng → Thêm phòng**, đặt mã duy nhất toàn chuỗi, sau đó mở phòng để xác nhận sức chứa và tiện nghi.
- Mở **Quản lý ảnh phòng** trong cửa sổ chi tiết. Tải lên và gỡ từng ảnh có hiệu lực ngay. Chọn ảnh bìa, chỉnh thứ tự và mô tả rồi bấm **Lưu thứ tự và mô tả**. Ảnh đầu tiên là bìa. Nếu tải một loạt bị gián đoạn, kiểm tra lại danh sách trước khi gửi tiếp.
- Tối đa 10 ảnh mỗi phòng, 5 MB mỗi tệp. Trình duyệt đọc JPEG, PNG, WebP và gửi JPEG. API quản trị nhận từng ảnh JPEG hoặc PNG dạng nhị phân có CSRF. Máy chủ giải mã, tạo JPEG mới tối đa 1600 px và bản nhỏ tối đa 480 px theo cạnh dài, bỏ metadata. Bản demo lưu cả hai trong `dbo.RoomPhotos` cùng bản sao lưu SQL Server. Giữ ảnh gốc riêng. Theo dõi dung lượng trước khi tải số lượng lớn.
- Kiểm tra trên SQL Server thử nghiệm bằng `python3 scripts/test_phase13.py --sql-env .env.sqlserver.local --port 1433`. Mở lại sau khi khởi động lại dịch vụ để kiểm tra đúng ảnh bìa và thứ tự. Tạm dừng cơ sở, thử tạo đơn ở web và quầy, kiểm tra đơn đã giữ còn hạn vẫn thanh toán được và đơn cũ vẫn trả phòng được. Mở lại cơ sở để kiểm tra phòng xuất hiện trong tìm kiếm.

## Đánh giá, yêu thích và so sánh phòng

- Nâng cấp trên bản sao SQL Server trước khi phát hành. Bản 033 chạy sau bản 032 trong chuỗi nâng cấp backend. Nếu tắt tự nâng cấp, áp dụng `database/migrations/033_room_reviews_favorites.sql` trước khi chạy backend mới. Bản này tạo `RoomReviews`, `RoomReviewModeration` và `FavoriteRooms`. Không cần tạo dữ liệu đánh giá mẫu.
- **Đặt phòng của tôi** hiển thị chỉ đường theo địa chỉ cơ sở. Sau khi trả phòng, tài khoản khách đứng tên đơn có thể gửi một đánh giá 1–5 sao kèm nhận xét. Nội dung hợp lệ hiển thị công khai ngay. Không đưa dữ liệu nhận dạng vào nội dung nhận xét hoặc phản hồi.
- **Quản trị → Đánh giá phòng** hỗ trợ lọc theo cơ sở và trạng thái, phản hồi, ẩn và khôi phục. Lý do thay đổi chỉ dùng nội bộ. Kiểm tra rằng đánh giá ẩn không còn góp vào điểm số và chủ đơn vẫn xem được đánh giá đã gửi.
- **Khám phá phòng** và **Đặt phòng** có danh sách yêu thích theo tài khoản. Thử lưu trước đăng nhập, quay về phòng đã chọn, đăng nhập tài khoản khác để kiểm tra danh sách độc lập. Phòng tạm dừng vẫn được giữ trong danh sách và có thể bỏ lưu.
- **So sánh** dùng chung số khách, lịch qua đêm hoặc theo giờ cho 2–3 phòng. Đổi ngày, giờ, số khách và kiểm tra tổng tiền phòng cả kỳ, tình trạng trống, sức chứa, tiện nghi. Giá chưa bao gồm dịch vụ và thao tác so sánh không giữ phòng.
- Bộ kiểm thử tích hợp `public-room-search-http` trong `scripts/test_phase13.py` dùng SQL Server local riêng. Kiểm tra hai yêu cầu đánh giá đồng thời, quyền sở hữu đơn, phân quyền quản trị, thay đổi trạng thái công khai và danh sách yêu thích trước khi nâng cấp bản demo dùng chung.

## Mã giảm giá cho đặt phòng trực tuyến

- Trên bản sao SQL Server, chạy nâng cấp backend đến bản 034 sau bản 033. Nếu tắt tự nâng cấp, dùng `database/migrations/034_vouchers.sql`. Chạy lại để kiểm tra dữ liệu vẫn giữ nguyên. Không tạo sẵn mã ưu đãi.
- Trong **Quản trị → Mã giảm giá**, chọn một hoặc tất cả cơ sở. Mã bắt đầu có hiệu lực đúng phút bắt đầu và hết hiệu lực ngay tại phút kết thúc theo giờ Việt Nam. Mã toàn hệ thống dùng chung hạn mức. Tạm dừng mã sẽ chặn lượt giữ mới, các đơn đã giữ vẫn theo giá đã chốt.
- Khách nhập mã trước khi bấm **Xem giá cho lịch này**. Tiền phòng gốc nằm ở `roomSubtotal`, số tiền giảm là `discountAmount`. Giá phòng sau giảm nằm ở `roomTotal`, bao gồm cả gia hạn và phụ thu nếu có ở bước trả phòng. Dịch vụ tính riêng. Mã giảm theo phần trăm làm tròn xuống đến đồng trước khi áp trần.
- Báo giá không trừ lượt. Xác nhận giữ phòng tạo một lượt giữ. Hết hạn hoặc hủy giữ chỗ chưa thanh toán sẽ trả lượt. Thu đủ sẽ chốt lượt dùng. Đổi lịch giữ mức giảm ban đầu giới hạn bởi giá phòng mới. Hủy sau khi thanh toán giữ nguyên lượt đã dùng và đối soát theo tiền thực thu.
- Trước khi phát hành, chạy `python3 scripts/test_phase13.py --sql-env .env.sqlserver.local --port 1433` trên SQL Server thử nghiệm. Kiểm tra các nhóm `vouchers`, `guest-confirmations-http`, `payment-ledger-http` và `booking-lifecycle-http`. Thử cả hai khách cùng giành lượt cuối, gửi lại sau mất kết nối, đổi giá trước xác nhận, hết hạn và hủy có hoàn tiền.
- Trên VNPay Sandbox, đối chiếu tổng tiền với sổ thu và chứng từ. Với phòng 1.200.000đ, dịch vụ 200.000đ, mã 10% trần 100.000đ, số tiền phải là 1.300.000đ. Gửi lại thông báo thanh toán để kiểm tra chỉ ghi thu một lần. Khoản thu đến sau hạn phải chuyển đối soát và giữ đơn ở trạng thái hết hạn.

## Đợt 5–7 · QR, chi phí vận hành và Mochi

### Nâng cấp và kiểm thử

1. Chạy trên bản sao SQL Server. Sau bản 034, chuỗi nâng cấp backend chạy `035_arrival_codes.sql` và `036_operating_performance.sql`. Nếu tắt tự nâng cấp, dùng hai tệp tương ứng trong `database/migrations` theo thứ tự đó. Kiểm tra chạy lần hai không làm mất dữ liệu. Tài khoản ứng dụng cần đọc và ghi các bảng mới.
2. Chạy `python3 scripts/test_phase13.py --sql-env .env.sqlserver.local --port 1433` với SQL Server thử nghiệm riêng. Kiểm tra các nhóm `arrival-performance`, `public-room-search-http` và `booking-lifecycle-http`. Chạy `node --test --test-concurrency=2 backend/src/test/js/*.test.cjs` và `python3 -B -m unittest discover -s ai-rag/tests`.
3. Cập nhật backend và dịch vụ Mochi cùng phiên bản trước khi thử giao diện mới. Kiểm tra trang công khai và trang sau đăng nhập trên điện thoại và máy tính. Không đưa lên tên miền chính nếu QR bỏ qua xác minh tại quầy, số tiền không khớp hoặc trợ lý báo còn phòng khi tra cứu thất bại.

### Nhận phòng

- Khách mở **Đặt phòng của tôi → Xem chi tiết → Hiện mã nhận phòng** trên đơn đã xác nhận. Tạo lại làm mất hiệu lực mã trước. QR chỉ chứa 128 bit ngẫu nhiên. Máy chủ lưu mã băm và kiểm tra hạn 2 phút, chủ đơn, cơ sở, phòng và phiên bản đơn.
- Lễ tân mở **Vận hành phòng → Quét QR hoặc nhập mã nhận phòng**. Camera cần HTTPS hoặc localhost, quyền camera và hỗ trợ BarcodeDetector cho QR. Nếu không có, nhập mã BK hoặc HS. Sau khi mở hồ sơ, đối chiếu giấy tờ và xác nhận nhận phòng như cũ.
- Thử quét đồng thời hai lần, sai cơ sở, mã hết hạn, đổi phòng, hủy và quét khi đã nhận phòng. Chỉ một yêu cầu quét đúng mã được mở hồ sơ. Kiểm tra việc quét không đổi trạng thái đơn và camera dừng khi đóng khung hoặc rời trang.

### Đối soát theo tháng

- Trong **Thống kê → Chi phí và báo cáo theo tháng & năm**, chọn cơ sở và kỳ rồi bấm **Xem tháng**. Admin có thể thêm, sửa, xem lịch sử và hủy khoản chi. Hủy giữ nguyên lịch sử. CSV vận hành ghi rõ các dòng đã hủy để loại khỏi tổng.
- Thu ròng theo thời điểm ghi sổ bằng tiền thu trừ tiền hoàn. Kết quả vận hành ước tính dùng tổng bảng kê đã trả phòng sau giảm giá, trừ phần hoàn làm giảm giá trị lưu trú và chi phí trong tháng. Hoàn phần đã thu dư chỉ giảm dòng tiền. Đơn hủy, phí hủy, khách không đến và giao dịch thử không cộng vào kết quả này. Chi phí là dữ liệu thực.
- Đối chiếu một cơ sở với hai cơ sở gộp, giao dịch không xác định cơ sở, tháng trống và khoản hoàn sang tháng sau. Cơ sở của bảng kê mới lấy tại lúc trả phòng. Bảng kê cũ thiếu thông tin này dùng cơ sở hiện tại của phòng. Dòng tiền theo cơ sở ghi trên phiếu thu hoặc hoàn.
- Các chỉ số đếm lượt theo tháng Việt Nam từ khi cài bản 036. Một lượt tìm ở trang đầu tính theo mã yêu cầu, kể cả khi Mochi tra cùng lúc ba mã phòng. Báo giá đầu tiên tính theo tài khoản và mã gửi lại hoặc mã báo giá nếu không có khóa. Lượt giữ và lượt thu đủ tính một lần theo đơn. Hủy sau đó vẫn bảo toàn sự kiện. Tỷ lệ dùng số lượt của từng bước trong cùng kỳ, có thể vượt 100% khi khách chuyển kỳ. Lượt tìm không chọn cơ sở chỉ có trong tổng chuỗi.

### Mochi

- Thử “So sánh phòng 101, 102 và 103 cho 2 người” rồi bổ sung “Ngày mai qua đêm”. Thử thêm “Mai 14h đến 17h, 2 người, dưới 400k, có máy chiếu” và “Ngày lễ 30/4 đến 1/5, dưới 2 triệu”.
- Đối chiếu giá cả kỳ với trang đặt phòng cùng bộ lọc. Kiểm tra lịch gần nhất khi hết phòng, đăng ký báo trống và trường hợp dịch vụ không phản hồi. Chỉ hiển thị sức chứa và tiện nghi đã xác minh. Khách tự lấy báo giá, xác nhận điều kiện và thanh toán.

## Đợt 8–12 · Nâng cấp 037

1. Sao lưu trước khi nâng cấp. Thử trên bản sao SQL Server riêng. Sau bản 036, backend nạp `037_guest_operations.sql` qua `BookingDeskMigration`. Nếu tắt tự nâng cấp, chạy `database/migrations/037_guest_operations.sql` trước khi dùng backend mới. Bản cài mới đã có phần này trong `database/schema.sql`.
2. Chạy lại nâng cấp hai lần. Đối chiếu đơn cũ, tiền đã thu, số dư điểm, ảnh, nhật ký kho và lịch sử giá. Chạy `python3 scripts/test_phase13.py --sql-env .env.sqlserver.local --port 1433` trên máy thử nghiệm. Chế độ `--offline` chỉ kiểm tra các phần độc lập.
3. `HOMESTAY_UPGRADE_ENABLED` mặc định là `true`. Đặt `false` rồi khởi động lại backend để tắt các API mở rộng và ẩn bảng thao tác tương ứng. Giữ nguyên bảng 037 vì mã đã cấp và liên kết khoản chi cần được bảo toàn. Kiểm tra lại đăng nhập, đọc đơn cũ, chứng từ và mã đã cấp sau khi tắt.
4. Chính sách điểm ban đầu ở trạng thái tạm dừng. Quản trị viên duyệt mức quy đổi, ngưỡng hạng, hạn dùng và quy tắc hết hạn trước khi mở ở trang Mã giảm giá. Điểm được đối soát khi mở ví hoặc đổi mã theo chính sách lúc trả phòng. Hoàn tiền sau đổi mã có thể làm số dư âm.
5. Thử đặt lại khi phòng kín, báo sự cố và chuyển quyền lễ tân giữa hai cơ sở. Xác nhận ảnh đánh giá chỉ xuất hiện sau duyệt và biến mất khi ẩn nhận xét. Đối chiếu báo cáo 7 và 30 ngày với sổ tiền. Thử duyệt giá khi còn báo giá hiệu lực, khi đã tiêu thụ báo giá và khi khôi phục đêm vừa duyệt.
