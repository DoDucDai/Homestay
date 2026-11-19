package com.homestay.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.api.*;
import java.math.*;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Versioned terms captured on a new reservation; legacy reservations keep their terms. */
final class StayPolicy {
    static final String VERSION="stay-v1-20261115";
    private static final ObjectMapper JSON=new ObjectMapper();
    record Policy(String version,LocalTime checkin,LocalTime checkout,int grace,int cleaning) {
        int buffer() { return grace+cleaning; }
        Map<String,Object> fields() {
            return Map.of("version",version,"timezone","Asia/Ho_Chi_Minh","nightCheckin",checkin.toString(),
                "nightCheckout",checkout.toString(),"graceMinutes",grace,"cleaningMinutes",cleaning,
                "hourlyOverstay","captured-hour-ceiling","nightlyOverstay","half-until-18-full-after",
                "earlyCheckout","no-refund");
        }
    }
    record Charge(long lateSeconds,long extraHours,BigDecimal total) {}
    private StayPolicy() {}

    static Policy capture(Connection connection,int roomId) throws SQLException {
        try(var statement=connection.prepareStatement("""
            SELECT p.night_checkin_time,p.night_checkout_time,p.grace_minutes,p.cleaning_minutes
            FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id=r.property_id WHERE r.room_id=?
            """)) {
            statement.setInt(1,roomId);
            try(var rows=statement.executeQuery()) {
                if(!rows.next()) throw ApiErrors.notFound("Không tìm thấy phòng!");
                return new Policy(VERSION,rows.getTime(1).toLocalTime(),rows.getTime(2).toLocalTime(),rows.getInt(3),rows.getInt(4));
            }
        }
    }
    static String encode(Policy policy) throws SQLException {
        try { return JSON.writeValueAsString(policy.fields()); }
        catch(Exception error) { throw new SQLException("Cannot capture stay policy",error); }
    }
    static Policy decode(String snapshot) throws SQLException {
        if(snapshot==null) return null;
        try {
            Map<String,Object> fields=JSON.readValue(snapshot,new TypeReference<Map<String,Object>>(){});
            if(!VERSION.equals(fields.get("version"))) throw new IllegalArgumentException();
            int grace=new BigDecimal(fields.get("graceMinutes").toString()).intValueExact();
            int cleaning=new BigDecimal(fields.get("cleaningMinutes").toString()).intValueExact();
            if(grace<0 || grace>720 || cleaning<0 || cleaning>720) throw new IllegalArgumentException();
            return new Policy(VERSION,LocalTime.parse(fields.get("nightCheckin").toString()),
                LocalTime.parse(fields.get("nightCheckout").toString()),grace,cleaning);
        } catch(Exception error) { throw new SQLException("Invalid captured stay policy",error); }
    }
    static Charge overstay(Policy policy,boolean hourly,BigDecimal rate,LocalDateTime end,LocalDateTime actual) throws SQLException {
        if(policy==null || end==null || actual==null) return new Charge(0,0,BigDecimal.ZERO);
        long late=Math.max(0,Duration.between(end,actual).getSeconds());
        LocalDateTime freeUntil=end.plusMinutes(policy.grace());
        if(!actual.isAfter(freeUntil)) return new Charge(late,0,BigDecimal.ZERO);
        rate=BookingInvoiceSnapshot.money(rate);
        if(hourly) {
            long hours=HourlyStay.billedHours(freeUntil,actual);
            return new Charge(late,hours,BookingInvoiceSnapshot.money(rate.multiply(BigDecimal.valueOf(hours))));
        }
        long seconds=Duration.between(freeUntil,actual).getSeconds();
        long days=seconds/86400;
        BigDecimal total=rate.multiply(BigDecimal.valueOf(days));
        if(seconds%86400>0) {
            boolean half=!actual.isAfter(end.plusDays(days).toLocalDate().atTime(18,0));
            total=total.add(half?rate.divide(BigDecimal.valueOf(2),0,RoundingMode.CEILING):rate);
        }
        return new Charge(late,0,BookingInvoiceSnapshot.money(total));
    }
    static String iso(LocalDateTime value) { return value==null?null:value.atOffset(ZoneOffset.ofHours(7)).toString(); }
}
