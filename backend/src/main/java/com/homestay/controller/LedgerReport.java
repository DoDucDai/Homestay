package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.Map;
import static com.homestay.controller.BookingWork.*;

@RestController
public class LedgerReport {
    @GetMapping("/api/statistics/cashflow")
    public Map<String,Object> report(@AuthenticationPrincipal AppUser actor,@RequestParam int month,
            @RequestParam int year,@RequestParam(required=false) Integer propertyId) {
        admin(actor);
        if(year<1900 || year>9998 || month<1 || month>12)throw ApiErrors.invalid("Kỳ báo cáo không hợp lệ.");
        var from=YearMonth.of(year,month).atDay(1).atStartOfDay(RoomSchedule.ZONE);
        var start=Timestamp.valueOf(from.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        var end=Timestamp.valueOf(from.plusMonths(1).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        return transaction(c->{
            String scope=propertyId==null?"":" AND posted_property_id=?";
            Object[] args=propertyId==null?new Object[]{start,end}:new Object[]{start,end,Input.id(propertyId)};
            var result=one(c,"""
                SELECT COALESCE(SUM(CASE WHEN kind='Receipt' THEN amount ELSE 0 END),0) AS received,
                       COALESCE(SUM(CASE WHEN kind='Refund' THEN amount ELSE 0 END),0) AS refunded,
                       COALESCE(SUM(CASE WHEN kind='Receipt' AND posted_property_id IS NULL THEN amount ELSE 0 END),0) AS unknownReceived,
                       COALESCE(SUM(CASE WHEN kind='Refund' AND posted_property_id IS NULL THEN amount ELSE 0 END),0) AS unknownRefunded
                FROM dbo.PaymentEntries WHERE created_at_utc>=? AND created_at_utc<?
                """+scope,args);
            var agreed=one(c,"""
                SELECT COALESCE(SUM(agreed_fee),0) AS fees,
                       COALESCE(SUM(CASE WHEN posted_property_id IS NULL THEN agreed_fee ELSE 0 END),0) AS unknownFees
                FROM dbo.BookingCancellationTerms WHERE accepted_at_utc>=? AND accepted_at_utc<?
                """+scope,args);
            var noShows=one(c,"""
                SELECT COALESCE(SUM(retained_amount),0) AS fees
                FROM dbo.BookingNoShows WHERE recorded_at_utc>=? AND recorded_at_utc<?
                """+scope,args);
            Map<String,Object> totals=new java.util.LinkedHashMap<>();
            totals.put("received",amount(result,"received").toPlainString());
            totals.put("refunded",amount(result,"refunded").toPlainString());
            totals.put("net",amount(result,"received").subtract(amount(result,"refunded")).toPlainString());
            totals.put("fees",amount(agreed,"fees").toPlainString());
            totals.put("noShowFees",amount(noShows,"fees").toPlainString());
            if(propertyId==null) totals.put("unassigned",Map.of("received",amount(result,"unknownReceived").toPlainString(),
                "refunded",amount(result,"unknownRefunded").toPlainString(),"fees",amount(agreed,"unknownFees").toPlainString()));
            return totals;
        });
    }
}
