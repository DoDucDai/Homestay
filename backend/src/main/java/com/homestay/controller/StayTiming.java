package com.homestay.controller;

import com.homestay.api.*;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Rooms are locked by the caller before this class reads or changes a booking. */
final class StayTiming {
    private StayTiming() {}
    static final String CHECKIN_START="COALESCE(b.scheduled_start_at,b.checkin_at,CAST(b.checkin_date AS datetime2))";
    static final String START="CASE WHEN b.status='CheckedIn' AND b.actual_checkin_at<"+CHECKIN_START+" THEN b.actual_checkin_at ELSE "+CHECKIN_START+" END";
    static final String END="COALESCE(b.scheduled_end_at,b.checkout_at,CAST(b.checkout_date AS datetime2))";
    static final String BUFFER="CASE WHEN b.pricing_policy_snapshot IS NULL THEN 0 ELSE TRY_CONVERT(int,JSON_VALUE(b.pricing_policy_snapshot,'$.graceMinutes'))+TRY_CONVERT(int,JSON_VALUE(b.pricing_policy_snapshot,'$.cleaningMinutes')) END";
    record ArrivalWindow(LocalDateTime start, LocalDateTime deadline) {
        boolean overdue(LocalDateTime now) { return !now.isBefore(deadline); }
        boolean allows(LocalDateTime now) { return !now.isBefore(start) && !overdue(now); }
    }
    static ArrivalWindow arrivalWindow(Connection connection,int booking) throws SQLException {
        var row=BookingWork.one(connection,"SELECT "+CHECKIN_START+" AS arrivalStart,"+END+" AS arrivalDeadline FROM dbo.Bookings b WHERE b.booking_id=?",booking);
        if(row==null) throw ApiErrors.notFound("Không tìm thấy booking!");
        return new ArrivalWindow(BookingWork.time(row,"arrivalStart"),BookingWork.time(row,"arrivalDeadline"));
    }
    static String unavailable(String roomExpression) {
        return "(EXISTS(SELECT 1 FROM dbo.Bookings b WHERE b.room_id="+roomExpression+" AND b.booking_id<>? AND ("
            +"((b.status IN ('Confirmed','CheckedIn') OR (b.status='PendingPayment' AND b.hold_expires_at>?)) AND "+START+"<? AND DATEADD(minute,"+BUFFER+","+END+")>?)"
            +" OR (b.status='CheckedIn' AND ("+END+"<=? OR ?<=?))"
            +" OR (b.status='CheckedOut' AND b.actual_checkout_at<? AND b.room_ready_at>?))) OR EXISTS(SELECT 1 FROM dbo.RoomHousekeeping h WHERE h.room_id="+roomExpression+" AND h.ready_after_at>?))";
    }
    static int bind(PreparedStatement statement,int index,int exclude,LocalDateTime start,LocalDateTime end,int buffer,Clock clock) throws SQLException {
        LocalDateTime now=HourlyStay.now(clock);
        statement.setInt(index++,exclude);statement.setTimestamp(index++,Timestamp.valueOf(now));statement.setTimestamp(index++,Timestamp.valueOf(end.plusMinutes(buffer)));
        statement.setTimestamp(index++,Timestamp.valueOf(start));statement.setTimestamp(index++,Timestamp.valueOf(now));
        statement.setTimestamp(index++,Timestamp.valueOf(start));statement.setTimestamp(index++,Timestamp.valueOf(now));
        statement.setTimestamp(index++,Timestamp.valueOf(end.plusMinutes(buffer)));statement.setTimestamp(index++,Timestamp.valueOf(start));
        statement.setTimestamp(index++,Timestamp.valueOf(start));
        return index;
    }
    static void requireAvailable(Connection connection,int roomId,LocalDateTime start,LocalDateTime end,int buffer,int exclude,Clock clock) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT r.room_id FROM dbo.Rooms r WHERE r.room_id=? AND (r.status=N'Bảo trì' OR "+unavailable("r.room_id")+")")) {
            statement.setInt(1,roomId);bind(statement,2,exclude,start,end,buffer,clock);
            try(var rows=statement.executeQuery()) {
                if(rows.next()) throw new RoomSchedule.Conflict("Phòng trùng lịch, đang có khách, bảo trì hoặc cần thời gian dọn. Hãy chọn khung giờ khác!");
            }
        }
    }
    static void capture(Connection connection,int bookingId,StayPolicy.Policy policy,LocalDateTime start,LocalDateTime end) throws SQLException {
        try(var statement=connection.prepareStatement("UPDATE dbo.Bookings SET scheduled_start_at=?,scheduled_end_at=?,pricing_policy_snapshot=? WHERE booking_id=?")) {
            statement.setTimestamp(1,Timestamp.valueOf(start));statement.setTimestamp(2,Timestamp.valueOf(end));
            statement.setString(3,StayPolicy.encode(policy));statement.setInt(4,bookingId);statement.executeUpdate();
        }
    }
    static void checkin(Connection connection,int bookingId,int roomId,Integer actor,Clock clock) throws SQLException {
        RoomOperations.requireReady(connection,roomId,clock);
        LocalDateTime now=HourlyStay.now(clock);
        try(var statement=connection.prepareStatement("SELECT MAX(room_ready_at) FROM dbo.Bookings WHERE room_id=? AND status='CheckedOut'")) {
            statement.setInt(1,roomId);
            try(var rows=statement.executeQuery()) {
                if(rows.next() && rows.getTimestamp(1)!=null && now.isBefore(rows.getTimestamp(1).toLocalDateTime()))
                    throw new RoomSchedule.Conflict("Phòng đang trong 30 phút dọn dẹp sau khi khách trước trả phòng!");
            }
        }
        try(var statement=connection.prepareStatement("UPDATE dbo.Bookings SET actual_checkin_at=?,checked_in_by_user_id=?,stay_revision=stay_revision+1 WHERE booking_id=?")) {
            statement.setTimestamp(1,Timestamp.valueOf(now));statement.setObject(2,actor,Types.INTEGER);statement.setInt(3,bookingId);statement.executeUpdate();
        }
    }
    static void checkout(Connection connection,int bookingId,Integer actor,Clock clock) throws SQLException {
        LocalDateTime now=HourlyStay.now(clock);
        StayPolicy.Policy policy;
        try(var statement=connection.prepareStatement("SELECT actual_checkin_at,pricing_policy_snapshot FROM dbo.Bookings WHERE booking_id=?")) {
            statement.setInt(1,bookingId);
            try(var rows=statement.executeQuery()) {
                if(!rows.next()) throw ApiErrors.notFound("Không tìm thấy booking!");
                Timestamp arrival=rows.getTimestamp(1);
                if(arrival!=null && now.isBefore(arrival.toLocalDateTime())) throw new RoomSchedule.Conflict("Giờ trả thực tế không thể trước giờ nhận!");
                policy=StayPolicy.decode(rows.getString(2));
            }
        }
        try(var statement=connection.prepareStatement("UPDATE dbo.Bookings SET actual_checkout_at=?,checked_out_by_user_id=?,room_ready_at=?,stay_revision=stay_revision+1 WHERE booking_id=?")) {
            statement.setTimestamp(1,Timestamp.valueOf(now));statement.setObject(2,actor,Types.INTEGER);
            statement.setTimestamp(3,Timestamp.valueOf(now.plusMinutes(policy==null?0:policy.cleaning())));
            statement.setInt(4,bookingId);statement.executeUpdate();
        }
    }
    static LocalDateTime time(ResultSet rows,String field) throws SQLException {
        Timestamp value=rows.getTimestamp(field);return value==null?null:value.toLocalDateTime();
    }
    static void describe(ResultSet rows,Map<String,Object> result) throws SQLException {
        result.put("scheduledStartAt",StayPolicy.iso(time(rows,"scheduled_start_at")));
        result.put("scheduledEndAt",StayPolicy.iso(time(rows,"scheduled_end_at")));
        result.put("actualCheckinAt",StayPolicy.iso(time(rows,"actual_checkin_at")));
        result.put("actualCheckoutAt",StayPolicy.iso(time(rows,"actual_checkout_at")));
        result.put("roomReadyAt",StayPolicy.iso(time(rows,"room_ready_at")));
        result.put("stayRevision",rows.getInt("stay_revision"));result.put("extensionTotal",rows.getBigDecimal("extension_total"));
        StayPolicy.Policy policy=StayPolicy.decode(rows.getString("pricing_policy_snapshot"));
        result.put("stayPolicy",policy==null?null:policy.fields());
    }
}
