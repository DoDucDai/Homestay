package com.homestay.controller;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;
import static java.math.BigDecimal.valueOf;

public final class ArrivalPerformanceChecks {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        Set<String> tokens=new HashSet<>();
        for(int i=0;i<1000;i++){
            String code=ArrivalCodes.token();
            check(code.matches("[0-9a-f]{32}")&&tokens.add(code)&&BookingWork.hash(code).length()==64);
        }
        var now=LocalDateTime.of(2031,1,1,10,0);
        var code=Map.<String,Object>of("room_id",1,"property_id",42,"stay_revision",4,"owner_id",7,
            "expires_at_utc",Timestamp.valueOf(now.plusMinutes(2)));
        var stay=new HashMap<String,Object>(Map.of("room_id",1,"stay_revision",4,"booker_user_id",7));
        check(ArrivalCodes.matches(code,stay,42,now));
        check(!ArrivalCodes.matches(code,stay,43,now));
        check(!ArrivalCodes.matches(code,stay,42,now.plusMinutes(2)));
        check(!ArrivalCodes.matches(null,stay,42,now));
        for(String key:List.of("room_id","stay_revision","booker_user_id")){
            Object old=stay.put(key,99);
            check(!ArrivalCodes.matches(code,stay,42,now));
            stay.put(key,old);
        }
        var bill=valueOf(1300000);
        check(OperatingReport.adjustment(bill,valueOf(1500000),valueOf(200000)).signum()==0);
        check(OperatingReport.adjustment(bill,valueOf(1500000),valueOf(250000)).longValueExact()==50000);
        check(OperatingReport.adjustment(bill,valueOf(100000),valueOf(150000)).longValueExact()==100000);
        check(OperatingReport.result(bill,valueOf(50000),valueOf(200000)).longValueExact()==1050000);
        check(OperatingReport.result(valueOf(0),valueOf(50000),valueOf(0)).longValueExact()==-50000);
        System.out.println("PASS arrival token, expiry, ownership, scope, revision, surplus refunds and monthly result");
    }
}
