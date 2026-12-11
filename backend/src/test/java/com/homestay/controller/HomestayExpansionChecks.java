package com.homestay.controller;

import com.homestay.api.ApiProblem;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class HomestayExpansionChecks {
    public static void main(String[] args)throws Exception {
        var friday=LocalDate.parse("2026-11-06");
        var rate=Map.of("startDate","2026-11-07","endDate","2026-11-07","price",600000);
        var after=Map.of("startDate","2026-11-09","endDate","2026-11-10","price",700000);
        var prices=Map.<String,Object>of("weekendPrice",450000,"weekendDays",List.of(6,7),"holidayRates",List.of(after,rate));
        var persisted=NightlyPricing.decode(NightlyPricing.encode(prices));
        var quote=NightlyPricing.quote(BigDecimal.valueOf(400000),persisted,friday,friday.plusDays(3));
        require(quote.weekdayNights()==1 && quote.weekendNights()==1 && quote.holidays().getFirst().nights()==1,"Holiday must override weekend");
        require(quote.total().longValueExact()==1450000,"Exclude departure day from holiday rates");
        require(NightlyPricing.quote(BigDecimal.valueOf(400000),Map.of("holidayRates",List.of(rate)),friday,friday.plusDays(3)).total().longValueExact()==1400000,
                "Holiday-only prices must work without weekend prices");
        require(NightlyPricing.quote(BigDecimal.valueOf(400000),NightlyPricing.decode("{\"weekendPrice\":450000,\"weekendDays\":[6,7]}"),friday,friday.plusDays(3)).total().longValueExact()==1300000,
                "Older booking snapshots must still calculate correctly");
        try { HolidayPricing.rates(List.of(rate,rate));throw new AssertionError("Duplicate holiday dates were accepted"); }
        catch(ApiProblem expected){require(expected.status==400,"Overlapping range should be a validation error");}

        var observation=Clock.fixed(Instant.parse("2031-01-15T03:00:27Z"),RoomSchedule.ZONE);
        var hourly=GuestRoomSearch.watchFilters(Map.of("billingUnit","Hour","checkinAt","2031-01-15T16:30Z",
                "checkoutAt","2031-01-15T18:00Z","propertyId","042","guests","2","amenities","wifi,balcony","sort","price-up"),observation);
        require("2031-01-15T23:30+07:00".equals(hourly.get("checkinAt"))&&"2031-01-16T01:00+07:00".equals(hourly.get("checkoutAt")),"Cross-midnight watch dates shifted");
        require("42".equals(hourly.get("propertyId"))&&"balcony,wifi".equals(hourly.get("amenities"))&&!hourly.containsKey("sort"),"Watch filters are not canonical");
        try { GuestRoomSearch.watchFilters(Map.of("billingUnit","Hour","startMode","Now"),observation);throw new AssertionError("Moving availability window was accepted"); }
        catch(ApiProblem expected){require(expected.status==400,"Watch must require a fixed schedule");}

        require(VnpaySandbox.canonical(Map.of("vnp_Z","^ ₫","vnp_A","a+b")).equals("vnp_A=a%2Bb&vnp_Z=%5E+%E2%82%AB"),"VNPay payload encoding/order");
        require(VnpaySandbox.sign("what do ya want for nothing?","Jefe").equals(
                "164b7a7bfcf819e2e395fbe73b56e0a387bd64222e831fd610270cd7ea2505549758bf75c05a994a6d034f65f8f0e6fdcaeab1a34d4a6b4b636e070a38bce737"),"HMAC SHA-512 test vector");
        require(!VnpaySandbox.successful(Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","01")),"Both provider statuses must be successful");
        require(VnpaySandbox.intentId("a11816f6d0394b7b9382bc3c1bb1d880").equals("a11816f6-d039-4b7b-9382-bc3c1bb1d880"),"Provider reference round trip");
        System.out.println("PASS holiday pricing, stable room watches and VNPay signing checks");
    }

    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
}
