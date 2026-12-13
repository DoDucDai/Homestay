package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

import java.time.temporal.ChronoUnit;

@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="homestay.upgrade.enabled",havingValue="true",matchIfMissing=true)
public class RevenueInsights {
    private final Clock clock;
    public RevenueInsights(Clock clock){this.clock=clock;}
    static final String REAL="""
         AND NOT EXISTS(SELECT 1 FROM dbo.PaymentEntries e WHERE e.booking_id=b.booking_id AND e.method IN ('Simulator','VnpaySandbox'))
         AND NOT EXISTS(SELECT 1 FROM dbo.Payments t WHERE t.booking_id=b.booking_id AND JSON_VALUE(t.invoice_snapshot,'$.simulated')='true')
        """;
    // Match the operating report. A later move of the room must not relocate a completed stay.
    static final String STAYS="""
        FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id
        LEFT JOIN dbo.Payments p ON p.booking_id=b.booking_id AND p.payment_status=N'Đã thanh toán'
        CROSS APPLY (SELECT COALESCE(TRY_CONVERT(int,JSON_VALUE(p.invoice_snapshot,'$.propertyId')),r.property_id) AS site) posting
        """;
    record Demand(int sold,int capacity) {
        double ratio(){return capacity==0?0:(double)sold/capacity;}
    }
    // Vietnam business times, half-open intervals. Count complete days in one pass over 24 buckets.
    static long addOccupancy(long[] occupied,LocalDateTime start,LocalDateTime end){
        long minutes=ChronoUnit.MINUTES.between(start,end);
        if(minutes<=0)return 0;
        long completeDays=minutes/1440;
        if(completeDays>0){
            for(int h=0;h<24;h++)occupied[h]+=60*completeDays;
        }
        int remaining=(int)(minutes%1440),h=start.getHour(),offset=start.getMinute();
        while(remaining>0){
            int portion=Math.min(remaining,60-offset);
            occupied[h]+=portion;
            remaining-=portion;h=(h+1)%24;offset=0;
        }
        return minutes;
    }
    // All future occupancy and price decisions use the same unit: available room-nights.
    static Demand demand(Connection c,int site,LocalDate date)throws SQLException{
        var d=java.sql.Date.valueOf(date);
        var row=one(c,"""
            SELECT COUNT(*) AS capacity,COUNT(busy.room_id) AS sold FROM dbo.Rooms r
            JOIN dbo.Properties p ON p.property_id=r.property_id
            LEFT JOIN (SELECT DISTINCT b.room_id FROM dbo.Bookings b
                WHERE b.billing_unit='Night' AND b.status IN ('Confirmed','CheckedIn') AND b.checkin_date<=? AND COALESCE(CAST(b.scheduled_end_at AS date),b.checkout_date)>?
            """+REAL+"""
            ) busy ON busy.room_id=r.room_id
            WHERE p.property_id=? AND p.accepting_bookings=1 AND r.status<>N'Bảo trì'
            """,d,d,site);
        return new Demand(number(row,"sold"),number(row,"capacity"));
    }

    static double weekly(Map<LocalDate,Long> series,LocalDate date){
        double value=0;
        for(int w=1;w<=8;w++)value+=series.getOrDefault(date.minusWeeks(w),0L);
        return value/8;
    }

    static Map<String,Object> forecast(Map<LocalDate,Long> history,Map<LocalDate,Long> booked,
                                       int days,LocalDate today,int cancelled,int completed){
        double error=0,baseline=0;
        long actual=0;
        for(int i=1;i<=28;i++){
            var date=today.minusDays(i);
            long observed=history.getOrDefault(date,0L);
            actual+=observed;
            error+=Math.abs(weekly(history,date)-observed);
            baseline+=Math.abs(history.getOrDefault(date.minusWeeks(1),0L)-observed);
        }
        boolean enough=history.size()>=28&&history.keySet().stream().anyMatch(d->!d.isAfter(today.minusDays(77)))&&actual>0;
        boolean reliable=enough&&error<=baseline&&error/actual<=0.50;
        long confirmed=0;
        double projection=0;
        double retention=completed/(double)Math.max(1,cancelled+completed);
        for(int i=0;i<days;i++){
            var date=today.plusDays(i);
            long known=booked.getOrDefault(date,0L);
            confirmed+=known;
            // Extend from past observations only, including forecasts beyond the first week.
            var anchor=date.minusWeeks(i/7);
            projection+=Math.max(known*retention,weekly(history,anchor));
        }
        var data=new LinkedHashMap<String,Object>();
        data.put("days",days);data.put("confirmed",confirmed);
        if(enough){data.put("error",Math.round(100*error/actual));data.put("baseline",Math.round(100*baseline/actual));}
        if(reliable)data.put("forecast",Math.round(projection));
        else data.put("reason",enough?"Sai số cao hoặc kém hơn tuần trước":"Chưa đủ lịch sử để kiểm chứng");
        return data;
    }

    // Rebuild the room part of future stays using the same captured rates as checkout.
    // This also covers front-desk stays without a guest quote, changes of dates, and extensions.
    static long confirmedAmount(Map<String,Object> row)throws SQLException{
        long gross;
        if("Hour".equals(row.get("billing_unit"))){
            long hours=HourlyStay.billedHours(time(row,"checkin_at"),time(row,"checkout_at"));
            gross=HourlyPricing.quote(amount(row,"price_per_hour"),HourlyPricing.decode((String)row.get("hourly_packages_snapshot")),hours).total().longValueExact();
        }else{
            var start=((java.sql.Date)row.get("checkin_date")).toLocalDate();
            var end=((java.sql.Date)row.get("checkout_date")).toLocalDate();
            gross=NightlyPricing.quote(amount(row,"price_per_night"),NightlyPricing.decode((String)row.get("nightly_pricing_snapshot")),start,end).total().longValueExact();
        }
        return Math.max(0,gross-amount(row,"discount").longValueExact())+amount(row,"extension_total").longValueExact();
    }

    @GetMapping("/api/admin/plus/insights")
    public Object report(@AuthenticationPrincipal AppUser actor,@RequestParam int propertyId,@RequestParam int days){
        admin(actor);Input.id(propertyId);
        if(days!=7&&days!=30)throw ApiErrors.invalid("Chọn kỳ 7 hoặc 30 ngày.");
        LocalDate today=HourlyStay.now(clock).toLocalDate();
        var from=today.minusDays(days);
        Timestamp start=Timestamp.valueOf(from.atStartOfDay()),end=Timestamp.valueOf(today.atStartOfDay());
        return transaction(c->{
            PropertyController.require(c,propertyId);
            var people=one(c,"""
                WITH visits AS (
                    SELECT b.booker_user_id,b.actual_checkout_at,b.scheduled_start_at,b.created_at,
                           MIN(b.actual_checkout_at) OVER (PARTITION BY b.booker_user_id) AS firstCheckout
                """+STAYS+"""
                    WHERE b.status='CheckedOut' AND posting.site=? AND b.actual_checkout_at<?
                """+REAL+"""
                )
                SELECT COUNT(*) AS stays,COUNT(DISTINCT b.booker_user_id) AS guests,
                    COUNT(DISTINCT CASE WHEN b.firstCheckout<b.actual_checkout_at THEN b.booker_user_id END) AS returningGuests,
                    AVG(CAST(CASE WHEN b.created_at<b.scheduled_start_at THEN DATEDIFF(hour,b.created_at,b.scheduled_start_at) ELSE 0 END AS FLOAT)) AS leadHours
                FROM visits b WHERE b.actual_checkout_at>=?
                """,propertyId,end,start);
            var popularity=rows(c,"""
                SELECT r.room_code AS code,views.n AS appearances,orders.n AS reservations
                FROM dbo.Rooms r
                CROSS APPLY(SELECT COUNT(*) AS n FROM dbo.RoomSearchViews v WHERE v.room_id=r.room_id AND v.viewed_utc>=DATEADD(hour,-7,CAST(? AS datetime2)) AND v.viewed_utc<DATEADD(hour,-7,CAST(? AS datetime2))) views
                CROSS APPLY(SELECT COUNT(*) AS n FROM dbo.Bookings b JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id
                    WHERE b.room_id=r.room_id AND b.status IN ('Confirmed','CheckedIn','CheckedOut')
                    AND g.accepted_at_utc>=DATEADD(hour,-7,CAST(? AS datetime2)) AND g.accepted_at_utc<DATEADD(hour,-7,CAST(? AS datetime2))
                """+REAL+"""
                ) orders WHERE r.property_id=? ORDER BY views.n DESC,orders.n,r.room_code
                """,start,end,start,end,propertyId);
            var receipts=one(c,"""
                SELECT COALESCE(SUM(CASE WHEN kind='Receipt' THEN amount ELSE -amount END),0) AS net
                FROM dbo.PaymentEntries WHERE posted_property_id=? AND created_at_utc>=DATEADD(hour,-7,CAST(? AS datetime2))
                    AND created_at_utc<DATEADD(hour,-7,CAST(? AS datetime2)) AND method NOT IN ('Simulator','VnpaySandbox')
                """,propertyId,start,end);
            var data=rows(c,"""
                SELECT b.billing_unit,b.status,b.scheduled_start_at,b.scheduled_end_at,b.checkin_date,b.checkout_date,
                    COALESCE(p.paid_at,b.scheduled_end_at) AS ends,
                    p.room_total AS moneyDue,b.checkin_at,b.checkout_at,b.extension_total,
                    COALESCE(TRY_CONVERT(decimal(12,0),JSON_VALUE(g.accepted_snapshot,'$.discountAmount')),0) AS discount,
                    b.price_per_night,b.price_per_hour,b.nightly_pricing_snapshot,b.hourly_packages_snapshot
                """+STAYS+"""
                LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id
                WHERE posting.site=? AND b.status IN ('CheckedOut','Confirmed','CheckedIn','Cancelled','NoShow')
                AND COALESCE(p.paid_at,b.scheduled_end_at)>=? AND COALESCE(p.paid_at,b.scheduled_end_at)<?
                """+REAL,propertyId,Timestamp.valueOf(today.minusDays(84).atStartOfDay()),Timestamp.valueOf(today.plusDays(30).atStartOfDay()));
            // No sold-room join here. The period query below already reads all occupied intervals.
            int capacity=number(one(c,"""
                SELECT COUNT(*) AS capacity FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id=r.property_id
                WHERE r.property_id=? AND p.accepting_bookings=1 AND r.status<>N'Bảo trì'
                """,propertyId),"capacity");
            var units=new ArrayList<Map<String,Object>>();
            for(String unit:List.of("Night","Hour")){
                Map<LocalDate,Long> history=new HashMap<>(),upcoming=new HashMap<>();
                int cancelled=0,completed=0,missing=0;
                for(var row:data){
                    if(!unit.equals(row.get("billing_unit")))continue;
                    var date=time(row,"ends").toLocalDate();
                    if(date.isBefore(today)){
                        if("CheckedOut".equals(row.get("status"))&&row.get("moneyDue")!=null){
                            history.merge(date,amount(row,"moneyDue").longValue(), (total, value) -> total + value);completed++;
                        }else if(Set.of("Cancelled","NoShow").contains(row.get("status")))cancelled++;
                    }else if(date.isBefore(today.plusDays(days))&&Set.of("Confirmed","CheckedIn").contains(row.get("status"))){
                        if("Hour".equals(unit)&&(row.get("checkin_at")==null||row.get("checkout_at")==null||row.get("price_per_hour")==null)){missing++;continue;}
                        upcoming.merge(date,confirmedAmount(row), (total, value) -> total + value);
                    }
                }
                var result=forecast(history,upcoming,days,today,cancelled,completed);
                result.put("unit",unit);result.put("missing",missing);
                units.add(result);
            }
            var load=rows(c,"""
                SELECT b.billing_unit,b.checkin_date,b.checkout_date,b.scheduled_start_at,b.scheduled_end_at
                FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id JOIN dbo.Properties p ON p.property_id=r.property_id
                WHERE r.property_id=? AND p.accepting_bookings=1 AND r.status<>N'Bảo trì' AND b.status IN ('Confirmed','CheckedIn')
                    AND b.scheduled_start_at<? AND b.scheduled_end_at>?
                """+REAL,propertyId,Timestamp.valueOf(today.plusDays(days).atStartOfDay()),end);
            long sold=0,minutes=0;
            long[] occupied=new long[24];
            for(var row:load){
                if("Night".equals(row.get("billing_unit"))){
                    var a=((java.sql.Date)row.get("checkin_date")).toLocalDate();
                    var b=time(row,"scheduled_end_at").toLocalDate();
                    sold+=Math.max(0,ChronoUnit.DAYS.between(a.isBefore(today)?today:a,b.isAfter(today.plusDays(days))?today.plusDays(days):b));
                }
                var a=time(row,"scheduled_start_at");var b=time(row,"scheduled_end_at");
                if(a.isBefore(today.atStartOfDay()))a=today.atStartOfDay();
                if(b.isAfter(today.plusDays(days).atStartOfDay()))b=today.plusDays(days).atStartOfDay();
                long duration=addOccupancy(occupied,a,b);
                if("Hour".equals(row.get("billing_unit")))minutes+=duration;
            }
            return Map.of("people",people,"rooms",popularity,"net",receipts.get("net"),"units",units,"sold",sold,
                "capacity",(long)capacity*days,"minutes",minutes,"occupied",occupied,"today",today.toString());
        });
    }
}
