package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
public class OperatingReport {
    private static Timestamp utcBoundary(LocalDate date){
        return Timestamp.valueOf(date.atStartOfDay(RoomSchedule.ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
    }
    static BigDecimal adjustment(BigDecimal total,BigDecimal before,BigDecimal refund){
        // Returning a deposit surplus does not reduce the value of a completed stay.
        return before.min(total).max(BigDecimal.ZERO).subtract(before.subtract(refund).min(total).max(BigDecimal.ZERO));
    }
    static BigDecimal result(BigDecimal completed,BigDecimal reductions,BigDecimal costs){
        return completed.subtract(reductions).subtract(costs);
    }
    private static final String INVOICE="""
        FROM dbo.Payments p JOIN dbo.Bookings b ON b.booking_id=p.booking_id JOIN dbo.Rooms r ON r.room_id=b.room_id
        CROSS APPLY (SELECT COALESCE(TRY_CONVERT(int,JSON_VALUE(p.invoice_snapshot,'$.propertyId')),r.property_id) AS site,
            CASE WHEN JSON_VALUE(p.invoice_snapshot,'$.simulated')='true'
                OR EXISTS(SELECT 1 FROM dbo.PaymentEntries test WHERE test.booking_id=p.booking_id AND test.method IN ('Simulator','VnpaySandbox'))
                THEN 1 ELSE 0 END AS demo) flags
        """;
    @GetMapping("/api/statistics/performance")
    public Map<String,Object> report(@AuthenticationPrincipal AppUser actor,@RequestParam int year,@RequestParam int month,
                                    @RequestParam(required=false) Integer propertyId){
        admin(actor);
        if(month<1||month>12||year<1900||year>9998)throw ApiErrors.invalid("Kỳ báo cáo không hợp lệ.");
        LocalDate from=LocalDate.of(year,month,1),until=from.plusMonths(1);
        Timestamp start=utcBoundary(from),end=utcBoundary(until);
        String site=propertyId==null?"":" AND flags.site="+Input.id(propertyId);
        String scope=propertyId==null?"":" AND property_id="+propertyId;
        return transaction(c->{
            if(propertyId!=null)PropertyController.require(c,propertyId);
            var expenses=OperatingExpenses.list(c,from,until,propertyId);
            var costs=expenses.stream().filter(e->!Boolean.TRUE.equals(e.get("voided")))
                .map(e->amount(e,"amount")).reduce(BigDecimal.ZERO,(total, amount) -> total.add(amount));
            var events=one(c,"""
                SELECT COUNT(CASE WHEN kind='Search' THEN 1 END) AS searches,
                       COUNT(CASE WHEN kind='Quote' THEN 1 END) AS quotes,
                       COUNT(CASE WHEN kind='Hold' THEN 1 END) AS holds,
                       COUNT(CASE WHEN kind='Paid' AND simulated=0 THEN 1 END) AS paid,
                       COUNT(CASE WHEN kind='Paid' AND simulated=1 THEN 1 END) AS demoPaid,
                       COUNT(CASE WHEN kind='Search' AND property_id IS NULL THEN 1 END) AS unscoped
                FROM dbo.GuestFunnelEvents WHERE event_at_utc>=? AND event_at_utc<?
                """+scope,start,end);
            var cash=rows(c,"""
                SELECT CASE WHEN method IN ('Simulator','VnpaySandbox') THEN 1 ELSE 0 END AS demo,
                    SUM(CASE WHEN kind='Receipt' THEN amount ELSE 0 END) AS received,
                    SUM(CASE WHEN kind='Refund' THEN amount ELSE 0 END) AS refunded
                FROM dbo.PaymentEntries WHERE created_at_utc>=? AND created_at_utc<?
                """+(propertyId==null?"":" AND posted_property_id="+propertyId)+"""
                 GROUP BY CASE WHEN method IN ('Simulator','VnpaySandbox') THEN 1 ELSE 0 END
                """,start,end);
            var stays=rows(c,"SELECT flags.demo,SUM(p.grand_total) AS completed "+INVOICE+"""
                WHERE b.status='CheckedOut' AND p.payment_status=N'Đã thanh toán' AND p.paid_at>=? AND p.paid_at<?
                """+site+" GROUP BY flags.demo",Timestamp.valueOf(from.atStartOfDay()),Timestamp.valueOf(until.atStartOfDay()));
            var refunds=rows(c,"SELECT flags.demo,p.grand_total AS total,e.amount,historyTotals.balance "+INVOICE+"""
                JOIN dbo.PaymentEntries e ON e.booking_id=p.booking_id
                CROSS APPLY (SELECT COALESCE(SUM(CASE WHEN t.kind='Receipt' THEN t.amount ELSE -t.amount END),0) AS balance
                    FROM dbo.PaymentEntries t WHERE t.booking_id=e.booking_id AND t.entry_id<e.entry_id) historyTotals
                WHERE b.status='CheckedOut' AND p.payment_status=N'Đã thanh toán' AND e.kind='Refund'
                    AND e.created_at_utc>=? AND e.created_at_utc<? AND DATEADD(HOUR,7,e.created_at_utc)>=p.paid_at
                """+site,start,end);
            var report=new LinkedHashMap<String,Object>();
            report.put("expenses",expenses);
            report.put("events",events);
            for(int mode=0;mode<=1;mode++){
                BigDecimal received=BigDecimal.ZERO,returned=BigDecimal.ZERO,completed=BigDecimal.ZERO,reduced=BigDecimal.ZERO;
                for(var row:cash)if(number(row,"demo")==mode){received=amount(row,"received");returned=amount(row,"refunded");}
                for(var row:stays)if(number(row,"demo")==mode)completed=amount(row,"completed");
                for(var row:refunds)if(number(row,"demo")==mode)
                    reduced=reduced.add(adjustment(amount(row,"total"),amount(row,"balance"),amount(row,"amount")));
                BigDecimal expense=mode==0?costs:BigDecimal.ZERO;
                report.put(mode==0?"real":"demo",Map.of("received",received.toPlainString(),"refunded",returned.toPlainString(),
                    "net",received.subtract(returned).toPlainString(),"completed",completed.toPlainString(),"reductions",reduced.toPlainString(),
                    "expenses",expense.toPlainString(),"result",result(completed,reduced,expense).toPlainString()));
            }
            return report;
        });
    }
}
