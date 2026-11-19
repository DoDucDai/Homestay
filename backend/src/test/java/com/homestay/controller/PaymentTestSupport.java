package com.homestay.controller;
import com.homestay.security.AppUser;
import java.util.*;
import java.time.*;
/** Explicit collection fixture; checkout itself must never manufacture money. */
final class PaymentTestSupport {
    static void collect(int booking,Map<String,Object> preview,AppUser admin){
        Clock clock=Clock.fixed(OffsetDateTime.parse(preview.get("previewedAt").toString()).toInstant(),RoomSchedule.ZONE);
        var ledger=new PaymentLedger(clock,false);var totals=ledger.read(admin,booking,true);
        var intent=ledger.create(admin,booking,Map.of("method","Cash","purpose","Balance","expectedTotal",totals.get("total")),UUID.randomUUID().toString(),true);
        ledger.confirm(admin,booking,intent.get("intentId").toString(),Map.of("receivedAmount",intent.get("amount"),"reason","Explicit fixture receipt before checkout"));
    }
}
