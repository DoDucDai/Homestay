package com.homestay.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.homestay.api.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Builds invoices from captured prices; reprints read only the stored JSON. */
// NOTE BACKEND: Tạo hóa đơn từ giá đã giữ trong booking/dịch vụ và lưu toàn bộ nội dung để các lần in lại giữ nguyên.
final class BookingInvoiceSnapshot {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final BigDecimal MAX_MONEY = new BigDecimal("999999999999");

    private BookingInvoiceSnapshot() {}

    // NOTE BACKEND: Kiểm tra tiền VND phải nguyên, không âm và nằm trong giới hạn cột database; không âm thầm làm tròn số lẻ.
    static BigDecimal money(BigDecimal value) throws SQLException {
        if (value == null) throw new ApiProblem(409,"DATA_INCONSISTENT","Dữ liệu giá đã lưu chưa đầy đủ. Vui lòng liên hệ người quản lý!");
        try {
            BigDecimal rounded = value.setScale(0, RoundingMode.UNNECESSARY);
            if (rounded.signum() < 0 || rounded.compareTo(MAX_MONEY) > 0) {
                throw new ApiProblem(400,"AMOUNT_OUT_OF_RANGE","Tổng tiền vượt giới hạn lưu trữ hoặc có giá trị âm!");
            }
            return rounded;
        } catch (ArithmeticException e) {
            throw new ApiProblem(409,"DATA_INCONSISTENT","Dữ liệu tiền VND phải là số nguyên đồng!");
        }
    }

    // NOTE BACKEND: Đọc thời gian ở, giá phòng đã chụp và từng dòng dịch vụ; tính tiền phòng, dịch vụ, tổng và cảnh báo đối soát.
    static Map<String, Object> build(Connection conn, int bookingId) throws SQLException {
        return build(conn,bookingId,RoomSchedule.CLOCK);
    }
    static Map<String,Object> build(Connection conn,int bookingId,java.time.Clock clock) throws SQLException {
        Map<String, Object> invoice = new LinkedHashMap<>();
        BigDecimal price;
        long nights;
        boolean estimated;
        boolean occupied;
        BigDecimal bookedTotal,originalDiscount;
        String voucherCode;
        BigDecimal extension=BigDecimal.ZERO,overstayRate=null;
        StayPolicy.Policy policy=null;
        java.time.LocalDateTime scheduledEnd=null,actualEnd=null;
        String query = """
                SELECT b.status,b.checkin_date,b.checkout_date,b.price_per_night,b.snapshot_estimated,b.billing_unit,b.checkin_at,b.checkout_at,b.price_per_hour,b.hourly_packages_snapshot,b.nightly_pricing_snapshot,
                       b.scheduled_start_at,b.scheduled_end_at,b.actual_checkin_at,b.actual_checkout_at,b.room_ready_at,b.pricing_policy_snapshot,b.extension_total,b.stay_revision,
                       JSON_VALUE(g.accepted_snapshot,'$.voucherCode') AS voucher_code,JSON_VALUE(g.accepted_snapshot,'$.discountAmount') AS original_discount,
                       COALESCE(c.full_name,JSON_VALUE(g.contact_snapshot,'$.fullName')) AS full_name,c.cccd,COALESCE(c.phone,JSON_VALUE(g.contact_snapshot,'$.phone')) AS phone,c.address,r.room_code,r.room_name
                FROM Bookings b LEFT JOIN Customers c ON c.customer_id=b.customer_id
                LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id
                JOIN Rooms r ON r.room_id=b.room_id WHERE b.booking_id=?
                """;
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setInt(1, bookingId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) throw ApiErrors.notFound("Không tìm thấy dữ liệu hóa đơn booking!");
                voucherCode=rs.getString("voucher_code");
                originalDiscount=voucherCode==null?BigDecimal.ZERO:money(rs.getBigDecimal("original_discount"));
                StayTiming.describe(rs,invoice);
                occupied="CheckedIn".equals(rs.getString("status"));
                policy=StayPolicy.decode(rs.getString("pricing_policy_snapshot"));
                extension=money(rs.getBigDecimal("extension_total"));
                scheduledEnd=StayTiming.time(rs,"scheduled_end_at");actualEnd=StayTiming.time(rs,"actual_checkout_at");
                price = money(rs.getBigDecimal("price_per_night"));
                nights = ChronoUnit.DAYS.between(rs.getDate("checkin_date").toLocalDate(),
                        rs.getDate("checkout_date").toLocalDate());
                if (nights <= 0) throw new ApiProblem(409,"DATA_INCONSISTENT","Ngày lưu trú đã lưu không hợp lệ!");
                if("Hour".equals(rs.getString("billing_unit"))) {
                    var start=rs.getTimestamp("checkin_at").toLocalDateTime();
                    var end=rs.getTimestamp("checkout_at").toLocalDateTime();
                    nights=HourlyStay.billedHours(start,end);
                    price=money(rs.getBigDecimal("price_per_hour"));
                    overstayRate=price;
                    invoice.put("billingUnit","Hour");invoice.put("billedHours",nights);invoice.put("pricePerHour",price);
                    var packages=HourlyPricing.decode(rs.getString("hourly_packages_snapshot"));
                    invoice.put("hourlyPackages",packages);
                    bookedTotal=HourlyPricing.quote(price,packages,nights).total();
                    invoice.put("checkinAt",start.toString());invoice.put("checkoutAt",end.toString());
                } else {
                    invoice.put("billingUnit","Night");
                    var nightly=NightlyPricing.decode(rs.getString("nightly_pricing_snapshot"));
                    invoice.put("nightlyPricing",nightly);
                    bookedTotal=NightlyPricing.quote(price,nightly,rs.getDate("checkin_date").toLocalDate(),rs.getDate("checkout_date").toLocalDate()).total();
                    overstayRate=NightlyPricing.quote(price,nightly,rs.getDate("checkout_date").toLocalDate().minusDays(1),rs.getDate("checkout_date").toLocalDate()).total();
                }
                estimated = rs.getBoolean("snapshot_estimated");
                invoice.put("bookingId", bookingId);
                invoice.put("customerName", rs.getString("full_name"));
                invoice.put("customerCccd", rs.getString("cccd"));
                invoice.put("customerPhone", rs.getString("phone"));
                invoice.put("customerAddress", rs.getString("address"));
                invoice.put("roomCode", rs.getString("room_code"));
                invoice.put("roomName", rs.getString("room_name"));
                invoice.put("checkinDate", rs.getDate("checkin_date").toString());
                invoice.put("checkoutDate", rs.getDate("checkout_date").toString());
            }
        }
        invoice.put("stayEvents",BookingWork.rows(conn,"SELECT kind,old_room_id AS previousRoomId,new_room_id AS roomId,created_at_utc AS createdAt FROM dbo.BookingStayEvents WHERE booking_id=? ORDER BY event_id",bookingId));
        List<Map<String, Object>> services = new ArrayList<>();
        BigDecimal serviceTotal = BigDecimal.ZERO;
        boolean reconciled = true;
        try (PreparedStatement stmt = conn.prepareStatement("""
                SELECT id,service_name_snapshot,unit_price_snapshot,quantity,total_price,snapshot_estimated
                FROM Booking_Services s WHERE booking_id=? AND NOT EXISTS(SELECT 1 FROM dbo.GuestServiceRequests q WHERE q.booking_service_id=s.id AND q.status='Voided') ORDER BY id
                """)) {
            stmt.setInt(1, bookingId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    BigDecimal unitPrice = rs.getBigDecimal("unit_price_snapshot");
                    BigDecimal total = money(rs.getBigDecimal("total_price"));
                    int quantity = rs.getInt("quantity");
                    if (unitPrice == null || unitPrice.signum() < 0 || quantity <= 0) {
                        throw new ApiProblem(409,"DATA_INCONSISTENT","Giá hoặc số lượng dịch vụ đã lưu không hợp lệ!");
                    }
                    reconciled &= unitPrice.multiply(BigDecimal.valueOf(quantity)).compareTo(total) == 0;
                    boolean serviceEstimated = rs.getBoolean("snapshot_estimated");
                    estimated |= serviceEstimated;
                    Map<String, Object> service = new LinkedHashMap<>();
                    service.put("bookingServiceId", rs.getInt("id"));
                    service.put("serviceName", rs.getString("service_name_snapshot"));
                    service.put("quantity", quantity);
                    service.put("unitPrice", unitPrice.stripTrailingZeros());
                    service.put("totalPrice", total);
                    service.put("snapshotEstimated", serviceEstimated);
                    services.add(service);
                    serviceTotal = serviceTotal.add(total);
                }
            }
        }
        var charge=StayPolicy.overstay(policy,"Hour".equals(invoice.get("billingUnit")),overstayRate,scheduledEnd,
            actualEnd==null?(occupied?HourlyStay.now(clock):scheduledEnd):actualEnd);
        BigDecimal discount=originalDiscount.min(bookedTotal);
        if(voucherCode!=null){
            invoice.put("roomSubtotal",bookedTotal);
            invoice.put("voucherCode",voucherCode);
            invoice.put("discountAmount",discount);
        }
        BigDecimal roomTotal=money(bookedTotal.subtract(discount).add(extension).add(charge.total()));
        invoice.put("bookedRoomTotal",bookedTotal);invoice.put("extensionTotal",extension);
        invoice.put("overstayTotal",charge.total());invoice.put("overstaySeconds",charge.lateSeconds());
        invoice.put("overstayHours",charge.extraHours());invoice.put("overstayRate",overstayRate);
        invoice.put("previewedAt",StayPolicy.iso(HourlyStay.now(clock)));
        invoice.put("nights", "Hour".equals(invoice.get("billingUnit")) ? 0 : nights);
        invoice.put("pricePerNight", "Hour".equals(invoice.get("billingUnit")) ? BigDecimal.ZERO : price);
        invoice.put("roomTotal", roomTotal);
        invoice.put("serviceTotal", money(serviceTotal));
        invoice.put("grandTotal", money(roomTotal.add(serviceTotal)));
        invoice.put("services", services);
        invoice.put("snapshotEstimated", estimated);
        invoice.put("reconciliationWarning", reconciled ? null
                : "Đơn giá dịch vụ dựng lại không khớp tuyệt đối; thành tiền đã lưu được giữ nguyên.");
        try(var statement=conn.prepareStatement("SELECT COUNT(*) FROM dbo.GuestServiceRequests WHERE booking_id=? AND status IN ('Requested','Accepted')")){
            statement.setInt(1,bookingId);try(var rows=statement.executeQuery()){rows.next();int pending=rows.getInt(1);invoice.put("pendingServiceRequests",pending);if(pending>0)invoice.put("reconciliationWarning","Còn "+pending+" yêu cầu dịch vụ chưa xử lý. Hoàn thành, từ chối hoặc hủy có lý do trước khi trả phòng.");}
        }
        invoice.put("nextBookingConflict",false);
        if(policy!=null) {
            var candidate=(actualEnd==null?HourlyStay.now(clock):actualEnd).plusMinutes(policy.cleaning());
            try(var statement=conn.prepareStatement("SELECT TOP (1) b.booking_id,"+StayTiming.START+" AS next_start FROM dbo.Bookings b JOIN dbo.Bookings current_booking ON current_booking.room_id=b.room_id WHERE current_booking.booking_id=? AND b.booking_id<>? AND b.status='Confirmed' AND "+StayTiming.START+">current_booking.scheduled_start_at AND "+StayTiming.START+"<? ORDER BY "+StayTiming.START)) {
                statement.setInt(1,bookingId);statement.setInt(2,bookingId);statement.setTimestamp(3,Timestamp.valueOf(candidate));
                try(var rows=statement.executeQuery()) {
                    if(rows.next()) {
                        invoice.put("nextBookingConflict",true);invoice.put("nextBookingId",rows.getInt(1));
                        invoice.put("nextScheduledStartAt",StayPolicy.iso(rows.getTimestamp(2).toLocalDateTime()));
                        invoice.put("reconciliationWarning","Thời gian ở thực tế và dọn phòng ảnh hưởng BK"+rows.getInt(1)+". Cần liên hệ xử lý lịch tiếp theo!");
                    }
                }
            }
        }
        return invoice;
    }

    // NOTE BACKEND: Ghi bản thanh toán và JSON hóa đơn, có thể nhận thời điểm thanh toán khi nhập dữ liệu; dùng giao dịch do bên gọi quản lý.
    static int store(Connection conn, Map<String, Object> invoice, String paymentMethod) throws SQLException {
        return store(conn, invoice, paymentMethod, null);
    }

    // Manual imports can preserve paid_at; normal checkout keeps the SQL server timestamp.
    // NOTE BACKEND: Ghi bản thanh toán và JSON hóa đơn, có thể nhận thời điểm thanh toán khi nhập dữ liệu; dùng giao dịch do bên gọi quản lý.
    static int store(Connection conn, Map<String, Object> invoice, String paymentMethod, java.time.LocalDateTime paidAt) throws SQLException {
        int paymentId;
        String insert = """
                INSERT INTO Payments(booking_id,room_total,service_total,grand_total,payment_method,
                    payment_status,paid_at,snapshot_estimated,reconciliation_warning)
                VALUES(?,?,?,?,?,N'Đã thanh toán',COALESCE(?,GETDATE()),?,?)
                """;
        try (PreparedStatement stmt = conn.prepareStatement(insert, Statement.RETURN_GENERATED_KEYS)) {
            stmt.setInt(1, ((Number) invoice.get("bookingId")).intValue());
            stmt.setBigDecimal(2, (BigDecimal) invoice.get("roomTotal"));
            stmt.setBigDecimal(3, (BigDecimal) invoice.get("serviceTotal"));
            stmt.setBigDecimal(4, (BigDecimal) invoice.get("grandTotal"));
            stmt.setString(5, paymentMethod);
            stmt.setTimestamp(6, paidAt == null ? null : Timestamp.valueOf(paidAt));
            stmt.setBoolean(7, Boolean.TRUE.equals(invoice.get("snapshotEstimated")));
            stmt.setString(8, (String) invoice.get("reconciliationWarning"));
            stmt.executeUpdate();
            try (ResultSet rs = stmt.getGeneratedKeys()) {
                if (!rs.next()) throw new SQLException("Payment key was not returned");
                paymentId = rs.getInt(1);
            }
        }
        invoice.put("paymentId", paymentId);
        invoice.put("paymentMethod", paymentMethod);
        invoice.put("paymentStatus", "Đã thanh toán");
        try (PreparedStatement stmt = conn.prepareStatement("SELECT paid_at FROM Payments WHERE payment_id=?")) {
            stmt.setInt(1, paymentId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) throw new SQLException("Payment not found after insert");
                invoice.put("paidAt", rs.getTimestamp(1).toLocalDateTime().toString());
            }
        }
        try (PreparedStatement stmt = conn.prepareStatement("UPDATE Payments SET invoice_snapshot=? WHERE payment_id=?")) {
            try {
                stmt.setString(1, JSON.writeValueAsString(invoice));
            } catch (Exception e) {
                throw new SQLException("Cannot serialize invoice snapshot", e);
            }
            stmt.setInt(2, paymentId);
            if (stmt.executeUpdate() != 1) throw new SQLException("Cannot save invoice snapshot");
        }
        return paymentId;
    }

    // NOTE BACKEND: Đọc đúng JSON hóa đơn đã lưu theo paymentId; không dựng lại từ danh mục phòng, khách và dịch vụ hiện tại.
    static Map<String, Object> read(Connection conn, int paymentId) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement("SELECT invoice_snapshot FROM Payments WHERE payment_id=?")) {
            stmt.setInt(1, paymentId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) return ApiErrors.missing("Không tìm thấy hóa đơn!");
                String snapshot = rs.getString(1);
                if (snapshot == null) return ApiErrors.conflict("Hóa đơn chưa có bản lưu. Vui lòng liên hệ người quản lý!");
                try {
                    Map<String, Object> invoice = JSON.readValue(snapshot, new TypeReference<Map<String, Object>>() {});
                    return Map.of("success", true, "invoice", invoice);
                } catch (Exception e) {
                    return ApiErrors.unexpected(e);
                }
            }
        }
    }
}
