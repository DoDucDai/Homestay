package com.homestay.controller;

import com.homestay.api.*;
import java.math.*;
import java.sql.*;
import java.time.*;
import java.util.*;

import static com.homestay.controller.BookingWork.*;

final class Vouchers {
    private Vouchers() {}

    static String code(Object raw) {
        if (!(raw instanceof String text) || !text.trim().matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,31}"))
            throw ApiErrors.invalid("Mã giảm giá gồm tối đa 32 chữ cái không dấu, số, dấu - hoặc _. Bắt đầu bằng chữ hoặc số.");
        return text.trim().toUpperCase(Locale.ROOT);
    }

    static BigDecimal discount(Map<String,Object> rule, int property, BigDecimal gross, LocalDateTime now) {
        if (!Boolean.TRUE.equals(rule.get("enabled")) || now.isBefore(LocalDateTime.parse(rule.get("startsAt").toString()))
                || !now.isBefore(LocalDateTime.parse(rule.get("endsAt").toString())))
            conflict("VOUCHER_INACTIVE","Mã giảm giá đang tạm dừng hoặc ngoài thời gian áp dụng.");
        if (rule.get("propertyId")!=null && number(rule,"propertyId")!=property)
            conflict("VOUCHER_PROPERTY","Mã giảm giá không áp dụng tại cơ sở này.");
        if (gross.compareTo(amount(rule,"minRoomTotal"))<0)
            conflict("VOUCHER_MINIMUM","Mã yêu cầu tiền phòng từ "+String.format(Locale.forLanguageTag("vi-VN"),"%,d",amount(rule,"minRoomTotal").longValue())+" đ, chưa tính dịch vụ.");
        var value=amount(rule,"discountValue");
        if ("Percent".equals(rule.get("discountType")))
            value=gross.multiply(value).divide(BigDecimal.valueOf(100),0,RoundingMode.DOWN).min(amount(rule,"maxDiscount"));
        return value.min(gross);
    }

    static BigDecimal initialNet(BigDecimal gross, BigDecimal services, BigDecimal saved) {
        var net=gross.subtract(saved);
        if (saved.signum()<=0 || net.signum()<0 || net.add(services).signum()<=0)
            conflict("VOUCHER_AMOUNT","Mã cần giảm ít nhất 1 đ và tổng cần thanh toán phải lớn hơn 0 đ.");
        return net;
    }

    // Claims and edits take this same update lock until commit, across rooms and application instances.
    static final String RULE = """
        SELECT voucher_id AS voucherId,code,property_id AS propertyId,discount_type AS discountType,
               discount_value AS discountValue,max_discount AS maxDiscount,min_room_total AS minRoomTotal,
               CONVERT(char(16),starts_at,126) AS startsAt,CONVERT(char(16),ends_at,126) AS endsAt,
               total_limit AS totalLimit,account_limit AS accountLimit,enabled,revision
        FROM dbo.Vouchers WITH(UPDLOCK,HOLDLOCK) WHERE code=?
        """;

    static void checkQuota(Connection c,Map<String,Object> rule,int owner,LocalDateTime now)throws SQLException {
        if (String.valueOf(rule.get("code")).startsWith("HSR-") && one(c,"SELECT entry_id FROM dbo.RewardLedger WHERE voucher_id=? AND user_id=?",rule.get("voucherId"),owner)==null)
            conflict("VOUCHER_ACCOUNT","Mã đổi điểm chỉ áp dụng cho chủ tài khoản.");
        var usage=one(c,"""
            SELECT COUNT(*) AS claimed,COUNT(CASE WHEN user_id=? THEN 1 END) AS personal
            FROM dbo.VoucherRedemptions
            WHERE voucher_id=? AND (state='Used' OR (state='Held' AND hold_until>?))
            """,owner,rule.get("voucherId"),Timestamp.valueOf(now));
        if (number(usage,"claimed")>=number(rule,"totalLimit")) conflict("VOUCHER_LIMIT","Mã giảm giá đã hết lượt. Hãy chọn mã khác hoặc bỏ mã.");
        if (number(usage,"personal")>=number(rule,"accountLimit")) conflict("VOUCHER_ACCOUNT","Bạn đã dùng hoặc đang giữ hết lượt của mã này.");
    }

    static BigDecimal apply(Connection c,String code,int owner,int property,BigDecimal gross,BigDecimal services,
                            int existing,Clock clock,Map<String,Object> quote,List<Map<String,Object>> lines)throws SQLException {
        BigDecimal saved,net;
        if (existing>0) {
            var original=one(c,"""
                SELECT JSON_VALUE(accepted_snapshot,'$.voucherCode') AS code,
                       JSON_VALUE(accepted_snapshot,'$.discountAmount') AS discountAmount
                FROM dbo.GuestBookingReservations WHERE booking_id=?
                """,existing);
            if (original==null || original.get("code")==null) return gross;
            code=original.get("code").toString();
            saved=amount(original,"discountAmount").min(gross);
            net=gross.subtract(saved);
        } else {
            if (code==null) return gross;
            var rule=one(c,RULE,code);
            if (rule==null) conflict("VOUCHER_UNKNOWN","Không tìm thấy mã giảm giá. Vui lòng kiểm tra lại mã.");
            var now=HourlyStay.now(clock);
            saved=discount(rule,property,gross,now);
            net=initialNet(gross,services,saved);
            checkQuota(c,rule,owner,now);
            quote.put("voucher",rule);
        }
        quote.put("voucherCode",code);
        quote.put("roomSubtotal",gross);
        quote.put("discountAmount",saved);
        lines.add(Map.of("kind","discount","label","Mã giảm giá "+code,"total",saved.negate()));
        return net;
    }

    @SuppressWarnings("unchecked")
    static void hold(Connection c,int booking,int owner,Map<String,Object> accepted,LocalDateTime expiry,Clock clock)throws SQLException {
        var rule=(Map<String,Object>)accepted.get("voucher");
        if (rule==null) return;
        // reviewLocked has already re-read this revision under RULE in the booking transaction.
        var now=HourlyStay.now(clock);
        if (!now.isBefore(expiry) || !now.isBefore(LocalDateTime.parse(rule.get("endsAt").toString())))
            conflict("QUOTE_UNAVAILABLE","Đã hết thời gian áp dụng mã. Vui lòng xem lại báo giá.");
        var at=Timestamp.valueOf(now);
        update(c,"UPDATE dbo.VoucherRedemptions SET state='Released',resolved_at=? WHERE voucher_id=? AND state='Held' AND hold_until<=?",at,rule.get("voucherId"),at);
        checkQuota(c,rule,owner,now);
        update(c,"""
            INSERT dbo.VoucherRedemptions(booking_id,voucher_id,user_id,discount_amount,state,held_at,hold_until)
            VALUES(?,?,?,?,'Held',?,?)
            """,booking,rule.get("voucherId"),owner,accepted.get("discountAmount"),at,Timestamp.valueOf(expiry));
    }

    static boolean consume(Connection c,int booking,Map<String,Object> totals,Clock clock)throws SQLException {
        if (!totals.containsKey("voucherCode")) return true;
        var at=Timestamp.valueOf(HourlyStay.now(clock));
        return update(c,"UPDATE dbo.VoucherRedemptions SET state='Used',resolved_at=? WHERE booking_id=? AND state='Held' AND hold_until>?",at,booking,at)==1;
    }

    static void release(Connection c,int booking,Clock clock)throws SQLException {
        update(c,"UPDATE dbo.VoucherRedemptions SET state='Released',resolved_at=? WHERE booking_id=? AND state='Held'",
            Timestamp.valueOf(HourlyStay.now(clock)),booking);
    }

    static void copy(Map<String,Object> from,Map<String,Object> to) {
        if (from.get("voucherCode")!=null)
            for (String key:List.of("voucherCode","roomSubtotal","discountAmount")) to.put(key,from.get(key));
    }
}
