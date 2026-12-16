package com.homestay.controller;

import com.homestay.db.DBConnection;
import java.lang.reflect.Proxy;
import java.sql.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.springframework.boot.availability.*;

/** No SQL server required: probes use close-tracked JDBC doubles and an explicit clock. */
public final class DatabaseReadinessChecks {
    private static void check(boolean value,String message) { if(!value) throw new AssertionError(message); }
    private static final class Database {
        int opened,connectionsClosed,statementsClosed,resultsClosed;
        boolean available=true,hasRow=true,queryFails;
        int answer=1;
        Connection open() throws SQLException {
            opened++;
            if(!available) throw new SQLException("private SQL diagnostic must not appear in health");
            return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(_, m, _) -> {
                if(m.getName().equals("close")){connectionsClosed++;return null;}
                if(m.getName().equals("createStatement")) return statement();
                throw new UnsupportedOperationException(m.getName());
            });
        }
        Statement statement() {
            return (Statement)Proxy.newProxyInstance(Statement.class.getClassLoader(),new Class<?>[]{Statement.class}, (_, m, a) -> {
                if(m.getName().equals("close")){statementsClosed++;return null;}
                if(m.getName().equals("setQueryTimeout")){check(a[0].equals(2),"Query needs an explicit timeout");return null;}
                if(m.getName().equals("executeQuery")) {
                    String sql=(String)a[0];
                    check(sql.startsWith("SELECT CASE") && sql.contains("COL_LENGTH('dbo.Properties','accepting_bookings')")
                        && sql.contains("contact_phone") && sql.contains("RoomPhotos") && sql.contains("RoomReviews")
                        && sql.contains("Vouchers") && sql.contains("ArrivalCodes") && sql.contains("OperatingExpenses")
                        && sql.contains("RoomSearchViews"),"Readiness must check the deployed schema");
                    if(queryFails) throw new SQLException("private query diagnostic");
                    return Proxy.newProxyInstance(ResultSet.class.getClassLoader(),new Class<?>[]{ResultSet.class},(_, method, _) -> {
                        return switch(method.getName()) {
                            case "next" -> hasRow;
                            case "getInt" -> answer;
                            case "close" -> {resultsClosed++;yield null;}
                            default -> throw new UnsupportedOperationException(method.getName());
                        };
                    });
                }
                throw new UnsupportedOperationException(m.getName());
            });
        }
    }
    private static ApplicationAvailability availability(ReadinessState state) {
        return (ApplicationAvailability)Proxy.newProxyInstance(ApplicationAvailability.class.getClassLoader(),
            new Class<?>[]{ApplicationAvailability.class},(_, m, _) -> {
                if(m.getName().equals("getReadinessState")) return state;
                throw new UnsupportedOperationException(m.getName());
            });
    }
    public static void main(String[] args) throws Exception {
        var clock=new AtomicLong(1);var db=new Database();var probe=new DatabaseReadiness(db::open,clock::get);
        var starting=new HealthController(availability(ReadinessState.REFUSING_TRAFFIC),probe);
        check(starting.readiness().getStatusCode().value()==503 && db.opened==0,"Starting must not open SQL");
        var ready=new HealthController(availability(ReadinessState.ACCEPTING_TRAFFIC),probe);
        check(ready.health().getStatusCode().value()==200 && db.opened==0,"App-only health must stay cheap");
        check(ready.readiness().getStatusCode().value()==200,"Healthy SQL must be ready");
        var outdated=new Database();
        outdated.answer=0;
        var oldSchema=new HealthController(availability(ReadinessState.ACCEPTING_TRAFFIC),
                new DatabaseReadiness(outdated::open,clock::get));
        check(oldSchema.health().getStatusCode().value()==200 && oldSchema.readiness().getStatusCode().value()==503,
                "An outdated database must fail deployment readiness without failing liveness");
        check(db.opened==1 && db.connectionsClosed==1 && db.statementsClosed==1 && db.resultsClosed==1,"Resources must close");
        db.available=false;
        check(ready.readiness().getStatusCode().value()==200 && db.opened==1,"Cached health should avoid another query");
        clock.addAndGet(5_000_000_001L);
        var failed=ready.readiness();
        var failureBody = failed.getBody();
        if (failureBody == null) throw new AssertionError("Missing readiness response body");
        check(failed.getStatusCode().value()==503 && "database_unavailable".equals(failureBody.get("status")),"SQL outage must return generic 503");
        check(!failureBody.toString().contains("private"),"Private diagnostics must not leak");
        check(!probe.isReady() && db.opened==2,"Failures must also be cached");
        db.available=true;clock.addAndGet(5_000_000_001L);
        check(probe.isReady() && db.opened==3,"Recovery must be detected after cache expiry");
        for(int mode=0;mode<3;mode++) {
            var broken=new Database();broken.hasRow=mode!=0;broken.answer=mode==1?0:1;broken.queryFails=mode==2;
            check(!new DatabaseReadiness(broken::open,clock::get).isReady(),"Empty/wrong/failed queries must not be ready");
            check(broken.connectionsClosed==1 && broken.statementsClosed==1,"Error paths must close SQL resources");
        }
        var concurrent=new Database();var shared=new DatabaseReadiness(concurrent::open,clock::get);
        try(var pool=Executors.newFixedThreadPool(8)) {
            var start=new CountDownLatch(1);var tasks=new java.util.ArrayList<Future<Boolean>>();
            for(int n=0;n<8;n++) tasks.add(pool.submit(()->{start.await();return shared.isReady();}));
            start.countDown();for(var task:tasks) check(task.get(5,TimeUnit.SECONDS),"Concurrent health must succeed");
        }
        check(concurrent.opened==1,"Concurrent polls must share one probe");
        for(int timeout:new int[]{-1,0,16}) {
            try {DBConnection.getConnection(timeout);throw new AssertionError("Invalid timeout accepted");}
            catch(IllegalArgumentException expected) {}
        }
        System.out.println("PASS starting/liveness, SQL readiness, resource cleanup, cache/expiry/recovery, private errors, concurrency and timeout guards");
    }
}
