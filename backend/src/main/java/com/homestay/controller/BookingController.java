package com.homestay.controller;

import com.homestay.db.DBConnection;
import com.homestay.api.*;
import com.homestay.booking.BookingOwnership;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

// NOTE API: API vận hành dành cho admin; dữ liệu riêng của khách dùng /api/guest.
// @...Mapping xác định phương thức HTTP và đường dẫn; @RequestBody đọc JSON,
// @PathVariable đọc ID trong URL, @RequestParam đọc tham số sau dấu ?. Quyền truy cập nằm trong SecurityConfig.
@RestController
@RequestMapping("/api")

public class BookingController {

    private final java.time.Clock clock;
    private final PaymentLedger ledger;

    public BookingController() { this(RoomSchedule.CLOCK); }
    BookingController(java.time.Clock clock) { this(clock,new PaymentLedger(clock,false)); }
    @Autowired
    BookingController(java.time.Clock clock,PaymentLedger ledger) { this.clock=clock;this.ledger=ledger; }

    // NOTE BACKEND: Dùng bộ quản lý giao dịch chung của RoomSchedule cho thao tác có nhiều câu ghi SQL.
    private Map<String, Object> inTransaction(RoomSchedule.Work work, String errorMessage) {
        return RoomSchedule.transaction(work, errorMessage);
    }

    // Always lock Rooms before Bookings; the room lock serializes operations
    // on different bookings for the same physical room as well.
    // NOTE BACKEND: Khóa phòng trước rồi khóa booking; kiểm tra trạng thái, bảo trì, người đang ở và hóa đơn để các thao tác đồng thời giữ cùng thứ tự khóa.
    private int lockBookingRoom(Connection conn, int bookingId, String expectedStatus) throws SQLException {
        return lockBookingRoom(conn, bookingId, expectedStatus, true);
    }

    // NOTE BACKEND: Khóa phòng trước rồi khóa booking; kiểm tra trạng thái, bảo trì, người đang ở và hóa đơn để các thao tác đồng thời giữ cùng thứ tự khóa.
    private int lockBookingRoom(Connection conn, int bookingId, String expectedStatus, boolean requireUsable) throws SQLException {
        return lockBookingRoom(conn,bookingId,expectedStatus,requireUsable,null);
    }

    private int lockBookingRoom(Connection conn, int bookingId, String expectedStatus, boolean requireUsable, AppUser desk) throws SQLException {
        int roomId;
        try (PreparedStatement stmt = conn.prepareStatement("SELECT room_id FROM Bookings WHERE booking_id = ?")) {
            stmt.setInt(1, bookingId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) throw ApiErrors.notFound("Không tìm thấy thông tin đặt phòng!");
                roomId = rs.getInt("room_id");
            }
        }
        RoomSchedule.LockedRoom room = RoomSchedule.lockRoom(conn, roomId);
        DeskAccess.room(conn,desk,roomId);
        if (requireUsable && "Bảo trì".equals(room.status())) {
            throw new RoomSchedule.Conflict("Phòng đang bảo trì, không thể nhận hoặc trả phòng!");
        }
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT room_id, status FROM Bookings WITH (UPDLOCK, HOLDLOCK) WHERE booking_id = ?")) {
            stmt.setInt(1, bookingId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) throw ApiErrors.notFound("Không tìm thấy thông tin đặt phòng!");
                if (rs.getInt("room_id") != roomId) throw new RoomSchedule.Conflict("Phòng đã thay đổi, vui lòng tải lại!");
                String status=rs.getString("status");
                if (!expectedStatus.equals(status)) {
                    if (!requireUsable && "CheckedIn".equals(status)) {
                        throw new ApiProblem(409,"CHECKOUT_REQUIRED","Khách đã nhận phòng. Mở màn hình trả phòng để xử lý trả sớm và đối soát tiền.");
                    }
                    throw new RoomSchedule.Conflict("Thao tác yêu cầu booking ở trạng thái " + expectedStatus + "!");
                }
            }
        }
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT booking_id FROM Bookings WHERE room_id = ? AND booking_id <> ? AND status = 'CheckedIn'")) {
            stmt.setInt(1, roomId);
            stmt.setInt(2, bookingId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (requireUsable && rs.next()) throw new RoomSchedule.Conflict("Phòng đang có booking khác lưu trú!");
            }
        }
        try (PreparedStatement stmt = conn.prepareStatement("SELECT payment_id FROM Payments WHERE booking_id = ?")) {
            stmt.setInt(1, bookingId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) throw new RoomSchedule.Conflict("Booking đã có hóa đơn, không thể thực hiện lại!");
            }
        }
        return roomId;
    }

    // NOTE BACKEND: Chỉ đổi trạng thái nếu giá trị cũ vẫn khớp; nếu booking vừa bị thao tác khác sửa thì báo xung đột.
    private void transitionBooking(Connection conn, int bookingId, String from, String to) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "UPDATE Bookings SET status = ? WHERE booking_id = ? AND status = ?")) {
            stmt.setString(1, to);
            stmt.setInt(2, bookingId);
            stmt.setString(3, from);
            if (stmt.executeUpdate() != 1) throw new RoomSchedule.Conflict("Trạng thái booking đã thay đổi, vui lòng tải lại!");
        }
    }

    public List<Map<String, Object>> getBookings(String status) {
        return getBookings(status,null);
    }

    public List<Map<String,Object>> getBookings(String status,Integer propertyId) {
        return getBookingsPage(status,propertyId,200,null,"",null,null,false);
    }

    // Trang tiếp theo dùng bookingId cuối trang hiện tại làm beforeId.
    @GetMapping("/bookings")
    public List<Map<String,Object>> getBookingsPage(@RequestParam(required=false) String status,
            @RequestParam(required=false) Integer propertyId, @RequestParam(defaultValue="200") int limit,
            @RequestParam(required=false) Integer beforeId, @RequestParam(defaultValue="") String q,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue="false") boolean includeActive) {
        if(limit<1 || limit>200)throw ApiErrors.invalid("Mỗi trang có từ 1 đến 200 booking.");
        if(beforeId!=null)Input.id(beforeId);
        String search=q.strip();
        if(search.length()>100)throw ApiErrors.invalid("Tìm kiếm tối đa 100 ký tự.");
        if ((from != null || to != null) &&
                (from == null || to == null || !from.isBefore(to) || from.getYear() < 1 || to.getYear() > 9999)) {
            throw ApiErrors.invalid("Chọn khoảng ngày hợp lệ. Ngày kết thúc phải sau ngày bắt đầu.");
        }
        String filter=status==null || status.isBlank() || status.equalsIgnoreCase("all")?null:status.trim();
        if(filter!=null) {
            Input.oneOf(filter,Set.of("Confirmed","CheckedIn","CheckedOut","Cancelled","PendingPayment","Expired","NoShow"),"Trạng thái booking");
        }
        var observed=HourlyStay.now(clock);
        List<Map<String, Object>> result = new ArrayList<>();

        StringBuilder sql = new StringBuilder("""
            SELECT TOP (?) b.booking_id, b.customer_id, b.booker_user_id, b.room_id, b.checkin_date, b.checkout_date, b.status, b.note, b.created_at,b.billing_unit,b.checkin_at,b.checkout_at,b.price_per_hour,b.hourly_packages_snapshot,b.nightly_pricing_snapshot,
                   b.scheduled_start_at,b.scheduled_end_at,b.actual_checkin_at,b.actual_checkout_at,b.room_ready_at,b.pricing_policy_snapshot,b.extension_total,b.stay_revision,
                   COALESCE(c.full_name,JSON_VALUE(g.contact_snapshot,'$.fullName')) AS customer_name, COALESCE(c.phone,JSON_VALUE(g.contact_snapshot,'$.phone')) AS phone, c.cccd,
                   b.hold_expires_at,g.reference,g.amount_due,COALESCE(funds.net,0) AS net_received,
            """+StayTiming.END+"""
                   AS arrival_deadline,
                   CASE WHEN b.status IN ('NoShow','Cancelled','Expired') THEN
                       CASE WHEN refund.pending>0 THEN 'Pending'
                            WHEN funds.net>COALESCE(n.retained_amount,t.agreed_fee,0) THEN 'Review'
                            WHEN refund.completed>0 THEN 'Refunded' END
                   END AS refund_state,
                   r.room_code, r.room_name, b.price_per_night AS price, r.room_type,r.property_id
            FROM Bookings b
            LEFT JOIN Customers c ON b.customer_id = c.customer_id
            LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id
            JOIN Rooms r ON b.room_id = r.room_id
            LEFT JOIN dbo.BookingNoShows n ON n.booking_id=b.booking_id
            LEFT JOIN dbo.BookingCancellationTerms t ON t.booking_id=b.booking_id
            OUTER APPLY (
                SELECT SUM(CASE WHEN status='Pending' THEN 1 ELSE 0 END) AS pending,
                       SUM(CASE WHEN status='Refunded' THEN 1 ELSE 0 END) AS completed
                FROM dbo.PaymentRefundRequests WHERE booking_id=b.booking_id AND b.status IN ('NoShow','Cancelled','Expired')
            ) refund
            OUTER APPLY (
                SELECT SUM(CASE WHEN kind='Receipt' THEN amount ELSE -amount END) AS net
                FROM dbo.PaymentEntries WHERE booking_id=b.booking_id AND b.status IN ('Confirmed','PendingPayment','NoShow','Cancelled','Expired')
            ) funds
            """);

        List<Object> args=new ArrayList<>();
        args.add(limit);
        if (filter!=null) {
            if("PendingPayment".equals(filter))sql.append(" WHERE b.status=? AND b.hold_expires_at>?");
            else if("Expired".equals(filter))sql.append(" WHERE (b.status=? OR (b.status='PendingPayment' AND b.hold_expires_at<=?))");
            else sql.append(" WHERE b.status = ?");
            args.add(filter);
            if(Set.of("PendingPayment","Expired").contains(filter))args.add(Timestamp.valueOf(observed));
        } else sql.append(" WHERE 1=1");
        sql.append(PropertyController.roomScope(propertyId,"b.room_id"));
        if(beforeId!=null) {
            sql.append(" AND b.booking_id<?");
            args.add(beforeId);
        }
        if(!search.isEmpty()) {
            sql.append("""
                 AND (CHARINDEX(?,CONCAT('BK',b.booking_id) COLLATE Latin1_General_100_CI_AS)>0
                   OR CHARINDEX(?,COALESCE(c.full_name,JSON_VALUE(g.contact_snapshot,'$.fullName')) COLLATE Latin1_General_100_CI_AS)>0
                   OR CHARINDEX(?,r.room_code COLLATE Latin1_General_100_CI_AS)>0)
                """);
            args.addAll(List.of(search,search,search));
        }
        if(from!=null || includeActive) {
            sql.append(" AND (");
            if(from!=null) {
                sql.append("(").append(StayTiming.CHECKIN_START).append("<CAST(? AS date) AND ")
                    .append(StayTiming.END).append(">=CAST(? AS date))");
                args.add(java.sql.Date.valueOf(to));
                args.add(java.sql.Date.valueOf(from));
            }
            if(includeActive) {
                if(from!=null)sql.append(" OR ");
                sql.append("(b.status IN ('Confirmed','CheckedIn') OR (b.status='PendingPayment' AND b.hold_expires_at>?))");
                args.add(Timestamp.valueOf(observed));
            }
            sql.append(")");
        }
        sql.append(" ORDER BY b.booking_id DESC");

        try (Connection conn = DBConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql.toString())) {

            for(int i=0;i<args.size();i++)stmt.setObject(i+1,args.get(i));

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("bookingId", rs.getInt("booking_id"));
                    row.put("bookerUserId", rs.getObject("booker_user_id"));
                    row.put("netReceived", rs.getBigDecimal("net_received"));
                    StayTiming.describe(rs,row);
                    row.put("billingUnit",rs.getString("billing_unit"));
                    row.put("checkinAt",rs.getTimestamp("checkin_at")==null?null:rs.getTimestamp("checkin_at").toLocalDateTime().toString());
                    row.put("checkoutAt",rs.getTimestamp("checkout_at")==null?null:rs.getTimestamp("checkout_at").toLocalDateTime().toString());
                    row.put("pricePerHour",rs.getBigDecimal("price_per_hour"));
                    row.put("hourlyPackages",HourlyPricing.decode(rs.getString("hourly_packages_snapshot")));
                    row.put("nightlyPricing",NightlyPricing.decode(rs.getString("nightly_pricing_snapshot")));
                    row.put("customerId", rs.getObject("customer_id"));
                    row.put("holdExpiresAt",StayPolicy.iso(StayTiming.time(rs,"hold_expires_at")));row.put("reference",rs.getString("reference"));row.put("amountDue",rs.getBigDecimal("amount_due"));
                    row.put("customerName", rs.getString("customer_name"));
                    row.put("phone", rs.getString("phone"));
                    row.put("cccd", rs.getString("cccd"));
                    row.put("roomId", rs.getInt("room_id"));
                    row.put("roomCode", rs.getString("room_code"));
                    row.put("roomName", rs.getString("room_name"));
                    row.put("roomType", rs.getString("room_type"));
                    row.put("propertyId",rs.getInt("property_id"));
                    row.put("price", rs.getLong("price"));
                    row.put("checkinDate", rs.getString("checkin_date"));
                    row.put("checkoutDate", rs.getString("checkout_date"));
                    String state=rs.getString("status");
                    if("PendingPayment".equals(state)&&rs.getTimestamp("hold_expires_at")!=null&&!observed.isBefore(rs.getTimestamp("hold_expires_at").toLocalDateTime()))state="Expired";
                    row.put("status",state);
                    var deadline=StayTiming.time(rs,"arrival_deadline");
                    row.put("arrivalDeadline",StayPolicy.iso(deadline));
                    row.put("arrivalOverdue","Confirmed".equals(state)&&rs.getTimestamp("actual_checkin_at")==null&&!observed.isBefore(deadline));
                    row.put("refundStatus",rs.getString("refund_state"));
                    row.put("note", rs.getString("note"));
                    row.put("createdAt", rs.getString("created_at"));
                    result.add(row);
                }
            }
        } catch (SQLException e) {
            throw ApiErrors.databaseFailure(e);
        }
        return result;
    }

    @ExceptionHandler(RoomSchedule.InvalidDates.class)
    @ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
    public Map<String, Object> invalidDates(RoomSchedule.InvalidDates error) {
        return ApiErrors.guard(() -> {
            return ApiErrors.from(error);


        });
    }

    // NOTE API: GET /api/bookings/available-rooms nhận query checkin, checkout theo ngày.
    // Loại phòng bảo trì hoặc trùng lịch; trả danh sách phòng phù hợp kèm số đêm và tiền phòng dự kiến.
    @GetMapping("/bookings/available-rooms")
    public List<Map<String, Object>> getAvailableRooms(@RequestParam String checkin, @RequestParam String checkout) {
        LocalDate today = RoomSchedule.today(clock);
        RoomSchedule.Range range = RoomSchedule.range(checkin, checkout, today);
        String sql = RoomSchedule.selectRooms() + " WHERE p.accepting_bookings=1 AND r.status<>N'Bảo trì' ORDER BY r.room_code";
        List<Map<String, Object>> rooms = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            RoomSchedule.bindNow(stmt, clock);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    var row=RoomSchedule.roomRow(rs);
                    var quote=NightlyPricing.quote(rs.getBigDecimal("price"),NightlyPricing.room(rs),range.checkin(),range.checkout());
                    row.put("estimatedRoomTotal",quote.total());row.put("nights",quote.nights());
                    rooms.add(row);
                }
            }
            for(var iterator=rooms.iterator();iterator.hasNext();) {
                var room=iterator.next();int id=((Number)room.get("roomId")).intValue();
                var policy=StayPolicy.capture(conn,id);
                try { StayTiming.requireAvailable(conn,id,range.checkin().atTime(policy.checkin()),range.checkout().atTime(policy.checkout()),policy.buffer(),0,clock); }
                catch(RoomSchedule.Conflict unavailable) { iterator.remove(); }
            }
        } catch (SQLException e) {
            throw new RoomSchedule.QueryFailure(e);
        }
        return rooms;
    }

    // NOTE API: PUT /api/bookings/{bookingId}/cancel hủy lượt đặt đang Confirmed.
    // Khóa dữ liệu, đổi sang Cancelled và tính lại trạng thái phòng trong cùng giao dịch.
    @PutMapping("/bookings/{bookingId}/cancel")
    public Map<String, Object> cancelBooking(@PathVariable int bookingId) {
        return ApiErrors.guard(() -> {
            Input.id(bookingId);
            return inTransaction(conn -> {
                // A cancellation must also work when a different guest occupies the room.
                String expected="Confirmed";
                try(var query=conn.prepareStatement("SELECT status FROM dbo.Bookings WHERE booking_id=?")){
                    query.setInt(1,bookingId);try(var rows=query.executeQuery()){if(rows.next()&&"PendingPayment".equals(rows.getString(1)))expected="PendingPayment";}
                }
                int roomId = lockBookingRoom(conn, bookingId, expected, false);
                if(BookingWork.amount(ledger.summary(conn,bookingId),"netReceived").signum()>0)throw new ApiProblem(409,"CANCELLATION_REVIEW_REQUIRED","Đơn đã có tiền thu. Cần xử lý yêu cầu hủy và khoản hoàn riêng.");
                transitionBooking(conn, bookingId, expected, "Cancelled");
                Vouchers.release(conn,bookingId,clock);
                String roomStatus = RoomSchedule.refresh(conn, roomId, clock);
                return Map.of("success", true, "message", "Đã hủy đặt phòng!", "roomStatus", roomStatus);
            }, "Không thể hủy đặt phòng. Vui lòng tải lại để kiểm tra!");


        });
    }

    // POST /api/bookings
    // Body: { "customerId": 1, "roomId": 2, "checkinDate": "2026-09-15", "checkoutDate": "2026-09-18", "note": "..." }
    // NOTE API: POST /api/bookings tạo lượt đặt từ customerId, roomId, billingUnit và thời gian lưu trú.
    // Night dùng checkinDate/checkoutDate; Hour dùng checkinAt/checkoutAt. Giá lấy từ database, không lấy từ client.
    // Admin có thể truyền bookerUserId đã xác minh; bỏ trống cho khách tại quầy chưa có tài khoản.
    // Kiểm tra khách/phòng và trùng lịch trong giao dịch; lưu giá tại lúc đặt và trả bookingId mới.
    @PostMapping("/bookings")
    public Map<String, Object> createBooking(@RequestBody Map<String, Object> body) {
        return createBooking(body,null);
    }

    Map<String,Object> createBooking(Map<String,Object> body, AppUser desk) {
        return ApiErrors.guard(() -> {
            String unit=Input.oneOf(Input.text(body,"billingUnit",5,false,"Night"),Set.of("Night","Hour"),"Cách tính tiền");
            if("Hour".equals(unit)) return createHourly(body,desk);

            Integer existingCustomer=desk==null?Input.integer(body,"customerId",1,Integer.MAX_VALUE):null;
            int roomId = Input.integer(body,"roomId",1,Integer.MAX_VALUE);
            String checkinDate = Input.text(body,"checkinDate",10,true,null);
            String checkoutDate = Input.text(body,"checkoutDate",10,true,null);
            String note = Input.text(body,"note",500,false,"");

            final RoomSchedule.Range range;
            try {
                range = RoomSchedule.range(checkinDate, checkoutDate, RoomSchedule.today(clock));
            } catch (RoomSchedule.InvalidDates e) {
                return ApiErrors.from(e);
            }

            return inTransaction(conn -> {
                RoomSchedule.LockedRoom room = RoomSchedule.lockRoom(conn, roomId);
                DeskAccess.room(conn,desk,roomId);
                PropertyController.requireOpen(conn,roomId,null);
                Integer booker=BookingOwnership.requestedBooker(conn,body);
                StayPolicy.Policy policy=StayPolicy.capture(conn,roomId);
                StayTiming.requireAvailable(conn,roomId,range.checkin().atTime(policy.checkin()),range.checkout().atTime(policy.checkout()),policy.buffer(),0,clock);
                BigDecimal capturedPrice = BookingInvoiceSnapshot.money(room.price());
                Map<String,Object> nightly;
                try(var st=conn.prepareStatement("SELECT weekend_price,weekend_days,holiday_prices FROM Rooms WHERE room_id=?")) {
                    st.setInt(1,roomId);try(var rs=st.executeQuery()){rs.next();nightly=NightlyPricing.room(rs);}
                }
                checkDeskPrice(body,NightlyPricing.quote(capturedPrice,nightly,range.checkin(),range.checkout()).total());
                int customerId = existingCustomer != null ? existingCustomer : deskCustomer(conn, body);
                try (PreparedStatement stmt = conn.prepareStatement("SELECT customer_id FROM Customers WHERE customer_id=?")) {
                    stmt.setInt(1, customerId);
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (!rs.next()) throw ApiErrors.notFound("Khách hàng không tồn tại!");
                    }
                }

                // 2. Thêm mới Booking
                int newBookingId = 0;
                String insertBookingSql = "INSERT INTO Bookings (customer_id, room_id, checkin_date, checkout_date, status, note, price_per_night, created_at, nightly_pricing_snapshot, booker_user_id) VALUES (?, ?, ?, ?, 'Confirmed', ?, ?, ?, ?, ?)";
                try (PreparedStatement insertStmt = conn.prepareStatement(insertBookingSql, Statement.RETURN_GENERATED_KEYS)) {
                    insertStmt.setInt(1, customerId);
                    insertStmt.setInt(2, roomId);
                    insertStmt.setDate(3, java.sql.Date.valueOf(range.checkin()));
                    insertStmt.setDate(4, java.sql.Date.valueOf(range.checkout()));
                    insertStmt.setString(5, note);
                    insertStmt.setBigDecimal(6, capturedPrice);
                    insertStmt.setTimestamp(7,Timestamp.valueOf(java.time.LocalDateTime.now(clock.withZone(RoomSchedule.ZONE))));
                    insertStmt.setString(8,NightlyPricing.encode(nightly));
                    insertStmt.setObject(9,booker,Types.INTEGER);
                    insertStmt.executeUpdate();

                    try (ResultSet generatedKeys = insertStmt.getGeneratedKeys()) {
                        if (generatedKeys.next()) {
                            newBookingId = generatedKeys.getInt(1);
                        } else throw new SQLException("Booking key was not returned");
                    }
                }

                StayTiming.capture(conn,newBookingId,policy,range.checkin().atTime(policy.checkin()),range.checkout().atTime(policy.checkout()));
                RoomSchedule.refresh(conn, roomId, clock);

                return Map.of("success", true, "message", "Tạo đặt phòng thành công!", "bookingId", newBookingId);
            }, "Không thể tạo đặt phòng. Vui lòng thử lại!");


        });
    }

    private static void checkDeskPrice(Map<String,Object> body,BigDecimal total) {
        if(body.get("expectedRoomTotal")!=null &&
            total.compareTo(BigDecimal.valueOf(Input.money(body,"expectedRoomTotal",true)))!=0) {
            throw new ApiProblem(409,"QUOTE_CHANGED","Giá phòng vừa thay đổi. Kiểm tra giá mới và xác nhận lại với khách.");
        }
    }

    // NOTE BACKEND: Tạo booking giờ với thời điểm Việt Nam, khóa phòng và kiểm tra chồng lịch; giữ đơn giá/gói tại lúc đặt để tính hóa đơn sau.
    private Map<String,Object> createHourly(Map<String,Object> body, AppUser desk) {
        Integer existingCustomer=desk==null?Input.integer(body,"customerId",1,Integer.MAX_VALUE):null;
        int roomId=Input.integer(body,"roomId",1,Integer.MAX_VALUE);
        String note=Input.text(body,"note",500,false,"");
        String mode=Input.oneOf(Input.text(body,"startMode",9,false,"Scheduled"),Set.of("Scheduled","Now"),"Giờ nhận phòng");
        return inTransaction(conn -> {
            RoomSchedule.lockRoom(conn,roomId);
            DeskAccess.room(conn,desk,roomId);
            PropertyController.requireOpen(conn,roomId,null);
            var start=HourlyStay.now(clock);
            var range="Now".equals(mode)?new HourlyStay.Range(start,start.plusMinutes(Input.integer(body,"durationMinutes",1,10080))):
                HourlyStay.range(Input.text(body,"checkinAt",40,true,null),Input.text(body,"checkoutAt",40,true,null),clock);
            StayPolicy.Policy policy=StayPolicy.capture(conn,roomId);
            Integer booker=BookingOwnership.requestedBooker(conn,body);
            java.math.BigDecimal rate;
            Map<String,Long> packages;
            try(var stmt=conn.prepareStatement("SELECT hourly_price,hourly_package_2,hourly_package_4,hourly_package_8,status FROM Rooms WHERE room_id=?")) {
                stmt.setInt(1,roomId);
                try(var rs=stmt.executeQuery()) {
                    if(!rs.next()) throw ApiErrors.notFound("Không tìm thấy phòng!");
                    if("Bảo trì".equals(rs.getString("status"))) throw new RoomSchedule.Conflict("Phòng đang bảo trì!");
                    rate=rs.getBigDecimal("hourly_price");
                    if(rate==null || rate.signum()<=0) throw new RoomSchedule.Conflict("Phòng chưa khai báo giá giờ. Hãy nhờ quản lý nhập giá trước!");
                    rate=BookingInvoiceSnapshot.money(rate);
                    packages=HourlyPricing.packages(rs);
                    checkDeskPrice(body,HourlyPricing.quote(rate,packages,range.hours()).total());
                }
            }
            StayTiming.requireAvailable(conn,roomId,range.start(),range.end(),policy.buffer(),0,clock);
            int customerId = existingCustomer != null ? existingCustomer : deskCustomer(conn, body);
            try(var stmt=conn.prepareStatement("SELECT customer_id FROM Customers WHERE customer_id=?")) {
                stmt.setInt(1,customerId);try(var rs=stmt.executeQuery()){if(!rs.next())throw ApiErrors.notFound("Khách hàng không tồn tại!");}
            }
            // DATE columns remain a valid envelope for old reports; scheduling uses exact timestamps.
            var endDate=range.end().toLocalDate();
            if(!endDate.isAfter(range.start().toLocalDate())) endDate=range.start().toLocalDate().plusDays(1);
            try(var stmt=conn.prepareStatement("""
                INSERT Bookings(customer_id,room_id,checkin_date,checkout_date,status,note,price_per_night,
                    billing_unit,checkin_at,checkout_at,price_per_hour,created_at,hourly_packages_snapshot,booker_user_id)
                VALUES(?,?,?,?,'Confirmed',?,0,'Hour',?,?,?,?,?,?)
                """,Statement.RETURN_GENERATED_KEYS)) {
                stmt.setInt(1,customerId);stmt.setInt(2,roomId);stmt.setDate(3,java.sql.Date.valueOf(range.start().toLocalDate()));
                stmt.setDate(4,java.sql.Date.valueOf(endDate));stmt.setString(5,note);stmt.setTimestamp(6,Timestamp.valueOf(range.start()));
                stmt.setTimestamp(7,Timestamp.valueOf(range.end()));stmt.setBigDecimal(8,rate);stmt.setTimestamp(9,Timestamp.valueOf(HourlyStay.now(clock)));
                stmt.setString(10,HourlyPricing.encode(packages));
                stmt.setObject(11,booker,Types.INTEGER);
                stmt.executeUpdate();int bookingId;try(var rs=stmt.getGeneratedKeys()) {
                    if(!rs.next())throw new SQLException("Missing booking key");
                    bookingId=rs.getInt(1);
                }
                StayTiming.capture(conn,bookingId,policy,range.start(),range.end());
                return Map.of("success",true,"bookingId",bookingId,"message","Đã đặt phòng theo giờ!","billedHours",range.hours(),
                    "scheduledStartAt",StayPolicy.iso(range.start()),"scheduledEndAt",StayPolicy.iso(range.end()));
            }
        },"Không thể đặt phòng theo giờ. Hãy tải lại lịch phòng!");
    }

    static int deskCustomer(Connection connection, Map<String,Object> body) throws SQLException {
        String name=Input.text(body,"fullName",100,true,null);
        String type=Input.oneOf(Input.text(body,"documentType",12,true,null),Set.of("CCCD","PASSPORT"),"Loại giấy tờ");
        String document=Input.text(body,"documentNumber",20,true,null);
        Input.document(type,document);
        String phone=Input.phone(Input.text(body,"phone",15,true,null));
        var old=BookingWork.one(connection,"SELECT customer_id,document_type,phone FROM dbo.Customers WITH (UPDLOCK,HOLDLOCK) WHERE cccd=?",document);
        if(old==null)return BookingWork.insert(connection,"INSERT dbo.Customers(full_name,document_type,cccd,phone) VALUES(?,?,?,?)",name,type,document,phone);
        if(!type.equals(old.get("document_type"))||!phone.equals(old.get("phone"))) {
            throw new ApiProblem(409,"CUSTOMER_REVIEW","Hồ sơ giấy tờ và số điện thoại chưa khớp. Nhờ quản lý kiểm tra lại.");
        }
        return BookingWork.number(old,"customer_id");
    }

    // PUT /api/checkin/{bookingId}
    // NOTE API: PUT /api/checkin/{bookingId} nhận phòng cho lượt đặt Confirmed.
    // Chỉ cho nhận trong thời gian đã đặt, phòng sử dụng được và chưa có hóa đơn; đổi sang CheckedIn.
    @PutMapping("/checkin/{bookingId}")
    public Map<String,Object> checkInEndpoint(@PathVariable int bookingId,@RequestBody(required=false) Map<String,Object> body,@AuthenticationPrincipal AppUser actor) {
        int revision=Input.integer(body,"expectedRevision",0,Integer.MAX_VALUE);
        return checkIn(bookingId,actor,revision);
    }
    public Map<String,Object> checkInHttp(int bookingId,AppUser actor) {
        return checkIn(bookingId,actor,null);
    }
    public Map<String,Object> checkIn(int bookingId) { return checkIn(bookingId,null,null); }
    private Map<String, Object> checkIn(int bookingId,AppUser actor,Integer revision) {
        return ApiErrors.guard(() -> {
            Input.id(bookingId);
            return inTransaction(conn -> {
                int roomId = lockBookingRoom(conn, bookingId, "Confirmed",true,actor);
                var observed=java.time.Clock.fixed(clock.instant(),RoomSchedule.ZONE);
                if(!StayTiming.arrivalWindow(conn,bookingId).allows(HourlyStay.now(observed)))
                    throw new RoomSchedule.Conflict("Chỉ nhận phòng trong thời gian dự kiến. Đến muộn không tự dời giờ trả!");
                if(BookingWork.one(conn,"SELECT booking_id FROM dbo.GuestBookingReservations WHERE booking_id=?",bookingId)!=null){
                    var funds=ledger.summary(conn,bookingId);
                    if(BookingWork.amount(funds,"balanceDue").signum()>0)throw new ApiProblem(409,"BALANCE_DUE","Đặt phòng trả trước chưa thu đủ tiền sau các thay đổi.");
                    ledger.requirePaymentEnvironment(funds);
                }
                if(revision!=null && BookingWork.number(BookingWork.one(conn,"SELECT stay_revision FROM dbo.Bookings WHERE booking_id=?",bookingId),"stay_revision")!=revision)
                    throw new RoomSchedule.Conflict("Đơn vừa thay đổi. Kiểm tra lại hồ sơ trước khi giao phòng.");
                ArrivalProfiles.requireVerified(conn,bookingId);
                StayTiming.checkin(conn,bookingId,roomId,actor==null?null:actor.userId(),observed);
                transitionBooking(conn, bookingId, "Confirmed", "CheckedIn");
                RoomSchedule.refresh(conn, roomId, clock);

                var result=BookingWork.one(conn,"SELECT c.customer_id AS customerId,c.full_name AS customerName,r.room_code AS roomCode FROM dbo.Bookings b JOIN dbo.Customers c ON c.customer_id=b.customer_id JOIN dbo.Rooms r ON r.room_id=b.room_id WHERE b.booking_id=?",bookingId);
                result.put("success",true);
                result.put("message","Đã nhận phòng cho "+result.get("customerName")+", phòng "+result.get("roomCode")+".");
                return result;
            }, "Không thể Check-in. Vui lòng thử lại!");


        });
    }

    // Each order is a separate captured-price line, serialized with checkout.
    // NOTE API: POST /api/bookings/{bookingId}/services nhận serviceId và quantity.
    // Chỉ thêm cho lượt đặt CheckedIn; lưu tên và đơn giá tại lúc gọi để giữ đúng tiền khi danh mục đổi giá.
    @PostMapping("/bookings/{bookingId}/services")
    public Map<String,Object> orderService(@PathVariable int bookingId,@RequestBody Map<String,Object> body,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@AuthenticationPrincipal AppUser actor) {
        return addServiceToBooking(bookingId,body,BookingWork.key(key),actor);
    }
    public Map<String,Object> addServiceToBooking(int bookingId,Map<String,Object> body) {
        return addServiceToBooking(bookingId,body,null,null);
    }
    private Map<String,Object> addServiceToBooking(int bookingId,Map<String,Object> body,String key,AppUser actor) {
        return ApiErrors.guard(() -> {
            Input.id(bookingId);
            final int serviceId=Input.integer(body,"serviceId",1,Integer.MAX_VALUE);
            final int quantity=Input.integer(body,"quantity",1,10000);
            return inTransaction(conn -> {
                if(key!=null) {
                    BookingWork.lock(conn,bookingId,actor,true);
                    var previous=BookingWork.one(conn,"SELECT service_id,quantity,response_json FROM dbo.DeskServiceOrders WHERE booking_id=? AND operation_key=?",bookingId,key);
                    if(previous!=null) {
                        if(BookingWork.number(previous,"service_id")!=serviceId || BookingWork.number(previous,"quantity")!=quantity)
                            BookingWork.conflict("KEY_MISMATCH","Mã thao tác đã dùng cho dịch vụ hoặc số lượng khác.");
                        return GuestQuoteService.decode((String)previous.get("response_json"));
                    }
                }
                lockBookingRoom(conn, bookingId, "CheckedIn");
                String serviceName;
                BigDecimal unitPrice;
                try (PreparedStatement stmt = conn.prepareStatement(
                        "SELECT service_name,unit_price,status FROM Services WITH (HOLDLOCK) WHERE service_id=?")) {
                    stmt.setInt(1, serviceId);
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (!rs.next()) throw ApiErrors.notFound("Không tìm thấy dịch vụ!");
                        if (!"Hoạt động".equals(rs.getString("status"))) throw new RoomSchedule.Conflict("Dịch vụ đã ngừng hoạt động!");
                        serviceName = rs.getString("service_name");
                        unitPrice = BookingInvoiceSnapshot.money(rs.getBigDecimal("unit_price"));
                    }
                }
                BigDecimal total = BookingInvoiceSnapshot.money(unitPrice.multiply(BigDecimal.valueOf(quantity)));
                // Validate cumulative totals too, so several valid lines cannot make
                // the final invoice exceed the Payments columns' supported range.
                Map<String, Object> currentInvoice = BookingInvoiceSnapshot.build(conn, bookingId,clock);
                BookingInvoiceSnapshot.money(((BigDecimal) currentInvoice.get("serviceTotal")).add(total));
                BookingInvoiceSnapshot.money(((BigDecimal) currentInvoice.get("grandTotal")).add(total));
                try (PreparedStatement stmt = conn.prepareStatement("""
                        INSERT INTO Booking_Services(booking_id,service_id,quantity,total_price,
                            service_name_snapshot,unit_price_snapshot) VALUES(?,?,?,?,?,?)
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    stmt.setInt(1, bookingId);
                    stmt.setInt(2, serviceId);
                    stmt.setInt(3, quantity);
                    stmt.setBigDecimal(4, total);
                    stmt.setString(5, serviceName);
                    stmt.setBigDecimal(6, unitPrice);
                    stmt.executeUpdate();
                    try (ResultSet rs = stmt.getGeneratedKeys()) {
                        if (!rs.next()) throw new SQLException("Service key was not returned");
                        Map<String,Object> result=Map.of("success", true, "message", "Đã thêm dịch vụ!", "bookingServiceId", rs.getInt(1),
                                "serviceName", serviceName, "quantity", quantity, "unitPrice", unitPrice, "totalPrice", total);
                        if(key!=null) BookingWork.update(conn,"INSERT dbo.DeskServiceOrders(booking_id,operation_key,service_id,quantity,response_json) VALUES(?,?,?,?,?)",
                                bookingId,key,serviceId,quantity,GuestQuoteService.encode(result));
                        return result;
                    }
                }
            }, "Không thể thêm dịch vụ. Vui lòng tải lại để kiểm tra!");


        });
    }

    // NOTE API: DELETE /api/bookings/services/{bookingServiceId} xóa một dòng dịch vụ gọi nhầm.
    // ID ở URL là ID dòng sử dụng dịch vụ, không phải serviceId; chỉ xóa khi lượt lưu trú chưa thanh toán.
    @DeleteMapping("/bookings/services/{bookingServiceId}")
    public Map<String, Object> removeServiceFromBooking(@PathVariable int bookingServiceId) {
        return ApiErrors.guard(() -> {
            Input.id(bookingServiceId);
            return inTransaction(conn -> {
                int bookingId;
                // Resolve the owner without retaining a service-row lock. All writes
                // take Rooms -> Bookings -> Booking_Services, like add and checkout.
                try (PreparedStatement stmt = conn.prepareStatement("SELECT booking_id FROM Booking_Services WHERE id=?")) {
                    stmt.setInt(1, bookingServiceId);
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (!rs.next()) throw ApiErrors.notFound("Không tìm thấy dòng dịch vụ hoặc dòng đã được xóa!");
                        bookingId = rs.getInt("booking_id");
                    }
                }
                lockBookingRoom(conn, bookingId, "CheckedIn");
                try (PreparedStatement stmt = conn.prepareStatement(
                        "SELECT booking_id FROM Booking_Services WITH (UPDLOCK,HOLDLOCK) WHERE id=?")) {
                    stmt.setInt(1, bookingServiceId);
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (!rs.next()) throw ApiErrors.notFound("Dòng dịch vụ đã được xóa. Vui lòng tải lại!");
                        if (rs.getInt("booking_id") != bookingId) {
                            throw new RoomSchedule.Conflict("Thông tin dòng dịch vụ đã thay đổi. Vui lòng tải lại!");
                        }
                    }
                }
                try(var request=conn.prepareStatement("SELECT request_id FROM dbo.GuestServiceRequests WHERE booking_service_id=?")){request.setInt(1,bookingServiceId);try(var rows=request.executeQuery()){if(rows.next())throw new RoomSchedule.Conflict("Dịch vụ từ yêu cầu khách cần hủy/điều chỉnh có lý do qua màn hình yêu cầu dịch vụ.");}}
                try (PreparedStatement stmt = conn.prepareStatement("DELETE FROM Booking_Services WHERE id=? AND booking_id=?")) {
                    stmt.setInt(1, bookingServiceId);
                    stmt.setInt(2, bookingId);
                    if (stmt.executeUpdate() != 1) throw new RoomSchedule.Conflict("Không thể xóa dòng dịch vụ đã thay đổi!");
                }
                return Map.of("success", true, "message", "Đã xóa dịch vụ gọi nhầm!",
                        "bookingServiceId", bookingServiceId, "bookingId", bookingId);
            }, "Không thể xóa dịch vụ. Vui lòng tải lại để kiểm tra!");


        });
    }

    // NOTE API: GET /api/checkout/preview/{bookingId} lấy hóa đơn tạm tính cho lượt CheckedIn.
    // Tính tiền phòng và các dịch vụ theo giá đã lưu; thao tác này chưa ghi nhận thanh toán.
    @GetMapping("/checkout/preview/{bookingId}")
    public Map<String,Object> previewCheckoutHttp(@PathVariable int bookingId,@AuthenticationPrincipal AppUser actor) {
        return previewCheckout(bookingId,actor);
    }
    public Map<String,Object> previewCheckout(int bookingId) { return previewCheckout(bookingId,null); }

    @SuppressWarnings("unchecked")
    private Map<String,Object> previewCheckout(int bookingId,AppUser actor) {
        return ApiErrors.guard(() -> {
            Input.id(bookingId);
            return inTransaction(conn -> {
                lockBookingRoom(conn, bookingId, "CheckedIn",true,actor);
                Map<String, Object> preview = BookingInvoiceSnapshot.build(conn, bookingId,clock);
                preview.put("ledger",ledger.summary(conn,bookingId));
                var guestRequests = new HashMap<Integer,Integer>();
                for(var request:BookingWork.rows(conn,"""
                    SELECT booking_service_id,request_id FROM dbo.GuestServiceRequests
                    WHERE booking_id=? AND status='Fulfilled' AND booking_service_id IS NOT NULL
                    """,bookingId)){
                    guestRequests.put(BookingWork.number(request,"booking_service_id"),BookingWork.number(request,"request_id"));
                }
                for(var service:(List<Map<String,Object>>)preview.get("services")){
                    var requestId=guestRequests.get(BookingWork.number(service,"bookingServiceId"));
                    if(requestId!=null)service.put("guestServiceRequestId",requestId);
                }
                preview.put("success", true);
                return preview;
            }, "Không thể tải hóa đơn tạm tính. Vui lòng liên hệ người quản lý để kiểm tra dữ liệu giá!");


        });
    }

    // NOTE API: POST /api/checkout/{bookingId} nhận paymentMethod, mặc định là tiền mặt.
    // Lưu một hóa đơn cố định, đổi booking sang CheckedOut và cập nhật phòng trong cùng giao dịch.
    // Trả paymentId và invoice; nếu có lỗi thì hoàn tác toàn bộ để tránh ghi nhận thanh toán dở dang.
    @PostMapping("/checkout/{bookingId}")
    public Map<String,Object> checkOutHttp(@PathVariable int bookingId,@RequestBody(required=false) Map<String,Object> body,@AuthenticationPrincipal AppUser actor) {
        return checkOut(bookingId,body,actor);
    }
    public Map<String,Object> checkOut(int bookingId,Map<String,Object> body) { return checkOut(bookingId,body,null); }
    private Map<String, Object> checkOut(int bookingId,Map<String,Object> body,AppUser actor) {
        return ApiErrors.guard(() -> {
            Input.id(bookingId);
            Input.oneOf(Input.text(body==null?Map.of():body,"paymentMethod",50,false,"Tiền mặt"),
                    Set.of("Tiền mặt","Chuyển khoản","Thẻ ngân hàng"),"Phương thức thanh toán");
            return inTransaction(conn -> {
                int roomId = lockBookingRoom(conn, bookingId, "CheckedIn",true,actor);
                var checkoutClock=java.time.Clock.fixed(clock.instant(),RoomSchedule.ZONE);
                Map<String, Object> invoice = BookingInvoiceSnapshot.build(conn, bookingId,checkoutClock);
                if(((Number)invoice.get("pendingServiceRequests")).intValue()>0)throw new ApiProblem(409,"SERVICE_REQUESTS_OPEN","Còn yêu cầu dịch vụ chưa xử lý. Hoàn thành, từ chối hoặc hủy có lý do trước khi trả phòng.");
                if(invoice.get("stayPolicy")!=null) {
                    Map<String,Object> approved=body==null?Map.of():body;
                    if(!approved.containsKey("expectedGrandTotal") || !approved.containsKey("expectedStayRevision"))
                        throw new ApiProblem(409,"PREVIEW_REQUIRED","Hãy tải và xác nhận lại báo giá trước khi thu tiền!");
                    if(Input.money(approved,"expectedGrandTotal",false)!=((BigDecimal)invoice.get("grandTotal")).longValueExact()
                            || Input.integer(approved,"expectedStayRevision",0,Integer.MAX_VALUE)!=((Number)invoice.get("stayRevision")).intValue())
                        throw new ApiProblem(409,"QUOTE_CHANGED","Tiền hoặc lịch ở vừa thay đổi. Hãy tải lại báo giá để xác nhận!");
                }
                ledger.requireSettled(conn,bookingId,invoice);
                Integer staff=actor==null?null:actor.userId();
                StayTiming.checkout(conn,bookingId,staff,checkoutClock);
                invoice=BookingInvoiceSnapshot.build(conn,bookingId,checkoutClock);
                ledger.requireSettled(conn,bookingId,invoice);
                invoice.put("propertyId",PaymentLedger.postingProperty(conn,bookingId));
                int paymentId = BookingInvoiceSnapshot.store(conn, invoice, "Đối soát sổ thu",java.time.LocalDateTime.now(checkoutClock));
                transitionBooking(conn, bookingId, "CheckedIn", "CheckedOut");
                RoomOperations.record(conn,roomId,bookingId,staff,"Dirty","Khách trả phòng; cần dọn và kiểm tra trước khi bàn giao.",checkoutClock);
                BookingNotices.add(conn,bookingId,"Đã trả phòng và phát hành bảng kê lưu trú. Bạn có thể xem/in lại chứng từ.",checkoutClock);
                RoomSchedule.refresh(conn, roomId, clock);
                return Map.of("success", true, "message", "Đã trả phòng và lưu bảng kê sau đối soát!",
                        "paymentId", paymentId, "invoice", invoice);
            }, "Không thể thanh toán và Check-out. Vui lòng tải lại để kiểm tra trạng thái booking!");


        });
    }

    @GetMapping("/bookings/{bookingId}/extension-preview")
    public Map<String,Object> previewExtension(@PathVariable int bookingId,@RequestParam String checkoutAt) {
        return ApiErrors.guard(() -> {
            Input.id(bookingId);
            return inTransaction(conn -> extensionQuote(conn,bookingId,checkoutAt),"Không thể tải báo giá gia hạn!");
        });
    }

    @PostMapping("/bookings/{bookingId}/extend")
    public Map<String,Object> extendStayHttp(@PathVariable int bookingId,@RequestBody Map<String,Object> body,
            @AuthenticationPrincipal AppUser actor) {
        Input.text(body,"reason",500,true,null);
        return extendStay(bookingId,body,actor==null?null:actor.userId());
    }
    Map<String,Object> extendStay(int bookingId,Map<String,Object> body,Integer actor) {
        return ApiErrors.guard(() -> {
            Input.id(bookingId);
            if(!Boolean.TRUE.equals(body.get("accepted"))) throw ApiErrors.invalid("Cần xác nhận khách đồng ý báo giá gia hạn!");
            String end=Input.text(body,"checkoutAt",40,true,null);
            int revision=Input.integer(body,"expectedStayRevision",0,Integer.MAX_VALUE);
            long amount=Input.money(body,"expectedAmount",false);
            String reason=Input.text(body,"reason",500,false,"Gia hạn theo yêu cầu và báo giá đã chấp thuận.");
            return inTransaction(conn -> {var result=extendLocked(conn,bookingId,end,revision,amount,actor);BookingWork.update(conn,"UPDATE dbo.BookingStayExtensions SET reason=? WHERE booking_id=? AND revision=?",reason,bookingId,revision+1);return result;},"Không thể gia hạn. Hãy kiểm tra lại lịch phòng!");
        });
    }
    Map<String,Object> extendLocked(Connection conn,int bookingId,String end,int revision,long amount,Integer actor)throws SQLException {
                var current=BookingWork.one(conn,"SELECT stay_revision FROM dbo.Bookings WHERE booking_id=?",bookingId);
                if(current==null)throw ApiErrors.notFound("Không tìm thấy đặt phòng.");
                if(BookingWork.number(current,"stay_revision")!=revision)throw new ApiProblem(409,"QUOTE_CHANGED","Lịch ở đã thay đổi. Tải lại để kiểm tra kết quả gia hạn.");
                Map<String,Object> quote=extensionQuote(conn,bookingId,end);
                if(revision!=((Number)quote.get("stayRevision")).intValue() || amount!=((BigDecimal)quote.get("extraAmount")).longValueExact())
                    throw new ApiProblem(409,"QUOTE_CHANGED","Báo giá hoặc lịch gia hạn đã đổi. Hãy tải lại để xác nhận!");
                LocalDateTime newEnd=HourlyStay.parse(end);
                try(var statement=conn.prepareStatement("UPDATE dbo.Bookings SET scheduled_end_at=?,extension_total=?,stay_revision=stay_revision+1 WHERE booking_id=? AND stay_revision=?")) {
                    statement.setTimestamp(1,Timestamp.valueOf(newEnd));statement.setBigDecimal(2,(BigDecimal)quote.get("extensionTotal"));
                    statement.setInt(3,bookingId);statement.setInt(4,revision);
                    if(statement.executeUpdate()!=1) throw new RoomSchedule.Conflict("Lịch ở vừa thay đổi!");
                }
                try(var statement=conn.prepareStatement("INSERT dbo.BookingStayExtensions(booking_id,revision,previous_end_at,new_end_at,amount,accepted_at,accepted_by_user_id) VALUES(?,?,?,?,?,?,?)")) {
                    statement.setInt(1,bookingId);statement.setInt(2,revision+1);
                    statement.setTimestamp(3,Timestamp.valueOf(HourlyStay.parse((String)quote.get("previousEndAt"))));
                    statement.setTimestamp(4,Timestamp.valueOf(newEnd));statement.setBigDecimal(5,(BigDecimal)quote.get("extraAmount"));
                    statement.setTimestamp(6,Timestamp.valueOf(HourlyStay.now(clock)));statement.setObject(7,actor,Types.INTEGER);statement.executeUpdate();
                }
                BookingWork.update(conn,"UPDATE dbo.BookingStayExtensions SET reason=? WHERE booking_id=? AND revision=?","Khách yêu cầu thêm thời gian ở và chấp thuận báo giá.",bookingId,revision+1);
                quote.put("message","Đã gia hạn theo báo giá khách đồng ý!");return quote;
    }
    Map<String,Object> extensionQuote(Connection connection,int bookingId,String requestedEnd) throws SQLException {
        String status;
        try(var statement=connection.prepareStatement("SELECT status FROM dbo.Bookings WHERE booking_id=?")) {
            statement.setInt(1,bookingId);try(var rows=statement.executeQuery()) {
                if(!rows.next()) throw ApiErrors.notFound("Không tìm thấy booking!");status=rows.getString(1);
            }
        }
        if(!Set.of("Confirmed","CheckedIn").contains(status)) throw new RoomSchedule.Conflict("Booking không còn cho phép gia hạn!");
        int roomId=lockBookingRoom(connection,bookingId,status);
        LocalDateTime end=HourlyStay.parse(requestedEnd);
        try(var statement=connection.prepareStatement("SELECT billing_unit,scheduled_start_at,scheduled_end_at,pricing_policy_snapshot,extension_total,price_per_hour,price_per_night,nightly_pricing_snapshot,stay_revision FROM dbo.Bookings WHERE booking_id=?")) {
            statement.setInt(1,bookingId);try(var rows=statement.executeQuery()) {
                if(!rows.next()) throw ApiErrors.notFound("Không tìm thấy booking!");
                var policy=StayPolicy.decode(rows.getString("pricing_policy_snapshot"));
                if(policy==null)
                    throw new RoomSchedule.Conflict("Cần có chính sách đã chốt để báo giá gia hạn.");
                LocalDateTime previous=StayTiming.time(rows,"scheduled_end_at");
                if(!HourlyStay.now(clock).isBefore(previous)) throw new RoomSchedule.Conflict("Đã đến giờ trả; cần xử lý phụ thu trước khi thay đổi lịch!");
                if(!end.isAfter(previous) || !end.isAfter(HourlyStay.now(clock))) throw ApiErrors.invalid("Giờ gia hạn phải sau giờ trả hiện tại!");
                StayTiming.requireAvailable(connection,roomId,StayTiming.time(rows,"scheduled_start_at"),end,policy.buffer(),bookingId,clock);
                boolean hourly="Hour".equals(rows.getString("billing_unit"));
                long hours=hourly?HourlyStay.billedHours(previous,end):0;
                long nights=hourly?0:java.time.temporal.ChronoUnit.DAYS.between(previous.toLocalDate(),end.toLocalDate());
                if(!hourly&&(nights<1||nights>365||!end.toLocalTime().equals(policy.checkout())))throw ApiErrors.invalid("Gia hạn qua đêm cần thêm 1–365 đêm và giữ giờ trả theo cơ sở.");
                if(hourly&&hours>10080)throw ApiErrors.invalid("Thời gian gia hạn quá lớn.");
                BigDecimal amount=hourly?BookingInvoiceSnapshot.money(rows.getBigDecimal("price_per_hour").multiply(BigDecimal.valueOf(hours))):NightlyPricing.quote(rows.getBigDecimal("price_per_night"),NightlyPricing.decode(rows.getString("nightly_pricing_snapshot")),previous.toLocalDate(),end.toLocalDate()).total();
                BigDecimal total=BookingInvoiceSnapshot.money(rows.getBigDecimal("extension_total").add(amount));
                Map<String,Object> quote=new LinkedHashMap<>();quote.put("success",true);quote.put("bookingId",bookingId);
                quote.put("previousEndAt",StayPolicy.iso(previous));quote.put("scheduledEndAt",StayPolicy.iso(end));
                quote.put("stayRevision",rows.getInt("stay_revision"));quote.put("extraAmount",amount);quote.put("extensionTotal",total);
                quote.put("extraHours",hours);quote.put("extraNights",nights);return quote;
            }
        }
    }

    public List<Map<String,Object>> getPayments(@RequestParam(required=false) Integer bookingId) {
        return getPayments(bookingId,null);
    }
    // NOTE API: GET /api/payments lấy các hóa đơn đã thanh toán, có thể lọc bookingId và propertyId.
    // Trả mã hóa đơn, lượt đặt, thời điểm, phương thức và tổng tiền để hiển thị danh sách hóa đơn.
    @GetMapping("/payments")
    public List<Map<String,Object>> getPayments(@RequestParam(required=false) Integer bookingId,@RequestParam(required=false) Integer propertyId) {
        if (bookingId != null) Input.id(bookingId);
        List<Map<String,Object>> result = new ArrayList<>();
        String sql = "SELECT payment_id,booking_id,paid_at,payment_method,grand_total FROM Payments WHERE payment_status=N'Đã thanh toán'"
                + (bookingId == null ? "" : " AND booking_id=?")+PropertyController.paymentScope(propertyId,"booking_id") + " ORDER BY payment_id DESC";
        try (Connection conn = DBConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            if (bookingId != null) stmt.setInt(1,bookingId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) result.add(Map.of("paymentId",rs.getInt("payment_id"),"bookingId",rs.getInt("booking_id"),
                    "paidAt",rs.getTimestamp("paid_at").toLocalDateTime().toString(),"paymentMethod",rs.getString("payment_method"),
                    "grandTotal",rs.getBigDecimal("grand_total")));
            }
        } catch (SQLException e) { throw ApiErrors.databaseFailure(e); }
        return result;
    }

    // NOTE API: GET /api/payments/{paymentId} lấy chi tiết hóa đơn đã lưu để xem hoặc in lại.
    // Đọc bản chụp dữ liệu lúc thanh toán, không tính lại theo tên khách hay giá phòng/dịch vụ hiện tại.
    @GetMapping("/payments/{paymentId}")
    public Map<String, Object> getPayment(@PathVariable int paymentId) {
        return ApiErrors.guard(() -> {
            Input.id(paymentId);
            try (Connection conn = DBConnection.getConnection()) {
                return BookingInvoiceSnapshot.read(conn, paymentId);
            } catch (SQLException e) {
                return ApiErrors.database(e);
            }


        });
    }
}
