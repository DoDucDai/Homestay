package com.homestay.controller;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import static java.math.BigDecimal.valueOf;

public final class ArrivalPerformanceChecks {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void concurrentReads() throws Exception {
        var reads = new ConcurrentReads<String,Integer>();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(3)) {
            var first = pool.submit(() -> reads.read("site-a", () -> {
                started.countDown();
                try { check(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                return 1;
            }));
            try {
                check(started.await(5, TimeUnit.SECONDS));
                var next = pool.submit(() -> reads.read("site-a", () -> 2));
                var other = pool.submit(() -> reads.read("site-b", () -> 3));
                check(other.get(5, TimeUnit.SECONDS) == 3);
                release.countDown();
                check(first.get(5, TimeUnit.SECONDS) == 1);
                check(next.get(5, TimeUnit.SECONDS) == 2);
                check(reads.read("site-a", () -> 4) == 4);
            } finally { release.countDown(); }
        }
        try {
            reads.read("site-a", () -> { throw new IllegalStateException(); });
            throw new AssertionError("Read failure suppressed");
        } catch (IllegalStateException expected) {
            check(reads.read("site-a", () -> 5) == 5);
        }
        System.out.println("PASS independent filters, fresh reads and recovery after query failure");
    }

    public static void main(String[] args) throws Exception {
        concurrentReads();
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
