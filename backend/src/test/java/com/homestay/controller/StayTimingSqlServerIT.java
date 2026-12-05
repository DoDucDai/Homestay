package com.homestay.controller;

import com.homestay.api.ApiProblem;
import com.homestay.db.*;
import com.homestay.security.AppUser;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Fixed clocks and real SQL; every write stays inside a disposable database. */
public final class StayTimingSqlServerIT {
    private static int passed;
    private static final AppUser ADMIN=new AppUser(1,"admin","","Admin","admin",0);
    private static class Time extends Clock {
        final AtomicReference<Instant> instant=new AtomicReference<>();
        Time(String local) { at(local); }
        void at(String local) { instant.set(HourlyStay.parse(local).atZone(RoomSchedule.ZONE).toInstant()); }
        public ZoneId getZone() { return RoomSchedule.ZONE; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        public Instant instant() { return instant.get(); }
    }
    private static void require(boolean value,String message) { if(!value) throw new AssertionError(message); }
    private static void pass(String message) { passed++;System.out.println("PASS "+message); }
    private static boolean ok(Map<String,Object> value) { return Boolean.TRUE.equals(value.get("success")); }
    private static int id(Map<String,Object> value) { require(ok(value),value.toString());return ((Number)value.get("bookingId")).intValue(); }
    private static void execute(Statement statement,String sql) throws SQLException {
        boolean rows=statement.execute(sql);
        while(rows || statement.getUpdateCount()!=-1) {
            if(rows) try(var result=statement.getResultSet()) { while(result.next()) {} }
            rows=statement.getMoreResults();
        }
    }
    private static void sql(String sql) throws Exception { try(var connection=DBConnection.getConnection();var statement=connection.createStatement()) { execute(statement,sql); } }
    private static String value(String sql) throws Exception {
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement();var rows=statement.executeQuery(sql)) {
            require(rows.next(),"Missing SQL result");return rows.getString(1);
        }
    }
    private static long money(Map<String,Object> quote,String field) { return ((Number)quote.get(field)).longValue(); }
    private static int book(BookingController app,int room,String start,String end) {
        return id(app.createBooking(Map.of("billingUnit","Hour","customerId",1,"roomId",room,"checkinAt",start,"checkoutAt",end)));
    }
    private static Map<String,Object> checkout(BookingController app,int booking) {
        var quote=app.previewCheckout(booking);require(ok(quote),quote.toString());
        PaymentTestSupport.collect(booking,quote,ADMIN);
        return app.checkOutHttp(booking,Map.of("expectedGrandTotal",quote.get("grandTotal"),"expectedStayRevision",quote.get("stayRevision")),ADMIN);
    }
    public static void main(String[] args) throws Exception {
        unit();
        if(args.length==1 && "--child".equals(args[0])) {
            require(System.getenv("DB_NAME").matches("HomestayTimingTest_[a-f0-9]{32}"),"Unsafe DB");checks();return;
        }
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Local SQL Server required");
        String database="HomestayTimingTest_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()) {
            boolean created=false;
            try {
                execute(statement,"CREATE DATABASE ["+database+"]");created=true;execute(statement,"USE ["+database+"]");
                String schema=Files.readString(Path.of("../database/schema.sql"));
                // Start from the old schema to verify migration preservation and idempotence.
                schema=schema.substring(schema.indexOf("CREATE TABLE Users"),schema.indexOf("-- Phase 3: planned and actual stay times."));
                for(String batch:schema.split("(?im)^\\s*GO\\s*$")) if(!batch.isBlank()) execute(statement,batch);
                execute(statement,"INSERT dbo.Customers(full_name,cccd,phone) VALUES(N'Timing guest','991234567890','0901111111'); INSERT dbo.Users(username,password,full_name,role) VALUES('admin','test-only',N'Admin','admin'); INSERT dbo.Rooms(room_code,room_name,room_type,price,hourly_price) VALUES('LEGACY','Legacy','Single',400000,80000); INSERT dbo.Bookings(customer_id,room_id,checkin_date,checkout_date,status,price_per_night,billing_unit,checkin_at,checkout_at,price_per_hour) VALUES(1,1,'2031-01-15','2031-01-16','CheckedIn',0,'Hour','2031-01-15T10:00:00','2031-01-15T12:00:00',80000)");
                StayTimingMigration.migrate(connection);StayTimingMigration.migrate(connection);HourlyPricingMigration.migrate(connection);
                com.homestay.db.RoomGuestDetailsMigration.migrate(connection);GuestQuoteMigration.migrate(connection);GuestBookingMigration.migrate(connection);GuestServicesMigration.migrate(connection);OperationsReleaseMigration.migrate(connection);OperationsReleaseMigration.migrate(connection);
                connection.setAutoCommit(true);
                try(var rows=statement.executeQuery("SELECT actual_checkin_at,actual_checkout_at,pricing_policy_snapshot,scheduled_start_at FROM dbo.Bookings WHERE booking_id=1")) {
                    require(rows.next() && rows.getObject(1)==null && rows.getObject(2)==null && rows.getObject(3)==null && rows.getTimestamp(4)!=null,"Migration invented historical facts/terms");
                }
                var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString(),
                    "-cp",System.getProperty("java.class.path"),StayTimingSqlServerIT.class.getName(),"--child");
                child.environment().put("DB_NAME",database);child.inheritIO();var process=child.start();
                if(!process.waitFor(180,TimeUnit.SECONDS)) {process.destroyForcibly().waitFor();throw new AssertionError("Timing suite timed out");}
                require(process.exitValue()==0,"Timing checks failed");
            } finally {
                if(created) {
                    if(!connection.getAutoCommit()){connection.rollback();connection.setAutoCommit(true);}
                    execute(statement,"USE master");execute(statement,"ALTER DATABASE ["+database+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");execute(statement,"DROP DATABASE ["+database+"]");System.out.println("Disposed isolated timing database.");
                }
            }
        }
    }
    private static void unit() throws Exception {
        var policy=new StayPolicy.Policy(StayPolicy.VERSION,LocalTime.of(14,0),LocalTime.NOON,30,30);
        LocalDateTime start=LocalDateTime.parse("2031-01-15T10:00"),end=start.plusHours(2);
        for(int minutes:new int[]{59,60,61}) require(HourlyStay.billedHours(start,start.plusMinutes(minutes))==(minutes<=60?1:2),"Minute ceiling");
        require(HourlyStay.billedHours(start,start.plusHours(1).plusNanos(1))==2,"Fractional second rounded down");
        for(int seconds:new int[]{1799,1800,1801,5399,5400,5401}) {
            long expected=seconds<=1800?0:seconds<=5400?80000:160000;
            require(StayPolicy.overstay(policy,true,BigDecimal.valueOf(80000),end,end.plusSeconds(seconds)).total().longValueExact()==expected,"Grace boundary "+seconds);
        }
        require(HourlyStay.parse("2031-01-15T03:00:00Z").equals(start),"UTC conversion");
        require(HourlyStay.parse("2031-01-15T11:00:00+08:00").equals(start),"Browser timezone conversion");
        for(String[] range:new String[][]{{"2031-12-31T23:30","2032-01-01T00:31"},{"2032-02-29T23:30","2032-03-01T00:31"}})
            require(HourlyStay.billedHours(HourlyStay.parse(range[0]),HourlyStay.parse(range[1]))==2,"Calendar boundary");
        for(String invalid:new String[]{"2031-02-29T10:00","2031-01-15T10:00:00.1+07:00","bad"}) {
            try {HourlyStay.parse(invalid);throw new AssertionError("Accepted "+invalid);}catch(ApiProblem expected){}
        }
        require(StayPolicy.overstay(policy,false,BigDecimal.valueOf(400000),end,end.plusMinutes(30)).total().signum()==0,"Night grace");
        require(StayPolicy.overstay(policy,false,BigDecimal.valueOf(400000),end,end.withHour(18)).total().longValue()==200000,"18:00 night tier");
        require(StayPolicy.overstay(policy,false,BigDecimal.valueOf(400000),end,end.withHour(18).plusSeconds(1)).total().longValue()==400000,"18:00:01 night tier");
        require(StayPolicy.overstay(policy,false,BigDecimal.valueOf(400000),end,end.plusDays(1).plusMinutes(31)).total().longValue()==600000,"Multi-day night tier");
        try {StayPolicy.overstay(policy,true,new BigDecimal("999999999999"),end,end.plusHours(5));throw new AssertionError("Money overflow accepted");}catch(ApiProblem expected){}
        pass("minute/second/grace/18:00 boundaries, leap/new-year, browser offsets and money limits");
    }
    private static void checkHourlyOverview() {
        Time time = new Time("2031-01-15T08:59:59");
        book(new BookingController(time), 12, "2031-01-15T09:00", "2031-01-15T11:00");
        var rooms = new RoomController(time);
        var stats = new ServiceStatController(time);
        var start = LocalTime.of(9, 0);
        var end = LocalTime.of(11, 0);
        for (var at : List.of(start.minusSeconds(1), start, LocalTime.of(10, 0), end)) {
            time.at(LocalDate.of(2031, 1, 15).atTime(at).toString());
            int booked = !at.isBefore(start) && at.isBefore(end) ? 1 : 0;
            require(rooms.getAllRooms(null, "Đã đặt", null, 1).size() == booked, "Room list at " + at);
            require(stats.getOverview(1).get("bookedRooms").equals(booked), "Property overview at " + at);
            require(stats.getOverview().get("bookedRooms").equals(booked), "All-property overview at " + at);
        }
        pass("room list and overview agree before, during and at the end of an hourly booking");
    }
    private static void checks() throws Exception {
        Time time=new Time("2031-01-15T10:00");BookingController app=new BookingController(time);
        sql("INSERT dbo.Rooms(room_code,room_name,room_type,price,hourly_price,hourly_package_2,hourly_package_4,hourly_package_8) SELECT 'T'+CAST(n AS varchar),N'Timing room','Single',400000,80000,250000,350000,550000 FROM (VALUES(2),(3),(4),(5),(6),(7),(8),(9),(10),(11),(12)) numbers(n)");
        OperationsTestSupport.readyAll();
        checkHourlyOverview();
        var legacy=new BookingController(Clock.fixed(Instant.parse("2031-01-15T07:00:00Z"),RoomSchedule.ZONE)).previewCheckout(1);
        require(ok(legacy)&&money(legacy,"roomTotal")==160000&&legacy.get("stayPolicy")==null,"Legacy booking repriced");
        pass("migration keeps old unknown actual times and old hourly terms unchanged");

        int now=id(app.createBooking(Map.of("billingUnit","Hour","startMode","Now","durationMinutes",120,"customerId",1,"roomId",2,
            "checkinAt","1999-01-01T00:00","checkoutAt","2099-01-01T00:00")));
        require("2031-01-15T10:00:00".equals(value("SELECT CONVERT(varchar(19),scheduled_start_at,126) FROM dbo.Bookings WHERE booking_id="+now)),"Immediate booking used a stale client time");
        time.at("2031-01-15T10:20");OperationsTestSupport.inspectedGuest(now);require(ok(app.checkInHttp(now,ADMIN)),"Late arrival rejected");
        require(value("SELECT actual_checkin_at FROM dbo.Bookings WHERE booking_id="+now).contains("10:20"),"Actual arrival not recorded");
        require(value("SELECT scheduled_end_at FROM dbo.Bookings WHERE booking_id="+now).contains("12:00"),"Arrival shifted deadline");
        require("1".equals(value("SELECT checked_in_by_user_id FROM dbo.Bookings WHERE booking_id="+now)),"Arrival actor missing");
        time.at("2031-01-15T11:00");var early=app.previewCheckout(now);require(money(early,"roomTotal")==250000,"Early departure discounted a package");
        require(ok(checkout(app,now)),"Early checkout failed");
        require(value("SELECT room_ready_at FROM dbo.Bookings WHERE booking_id="+now).contains("11:30"),"Cleaning window missing");
        require(!ok(app.createBooking(Map.of("billingUnit","Hour","startMode","Now","durationMinutes",60,"customerId",1,"roomId",2))),"Cleaning room sold immediately");
        time.at("2031-01-15T11:30");id(app.createBooking(Map.of("billingUnit","Hour","startMode","Now","durationMinutes",60,"customerId",1,"roomId",2)));
        pass("server-time immediate booking, late arrival, early full-price departure, actor audit and exact 30-minute cleaning boundary");

        time.at("2031-01-15T10:00");int late=book(app,3,"2031-01-15T10:00","2031-01-15T13:00");OperationsTestSupport.inspectedGuest(late);require(ok(app.checkIn(late)),"Check-in failed");
        int next=book(app,3,"2031-01-15T14:00","2031-01-15T15:00");
        require(!ok(app.createBooking(Map.of("billingUnit","Hour","customerId",1,"roomId",3,"checkinAt","2031-01-15T13:59:59","checkoutAt","2031-01-15T15:00"))),"Grace/cleaning buffer ignored");
        time.at("2031-01-15T13:30");var free=app.previewCheckout(late);require(money(free,"roomTotal")==330000,"Exactly 30 minutes not free");
        sql("UPDATE dbo.Rooms SET hourly_price=999999,price=999999,hourly_package_2=1,hourly_package_4=2,hourly_package_8=3 WHERE room_id=3; UPDATE dbo.Properties SET grace_minutes=0,cleaning_minutes=1 WHERE property_id=1");
        time.at("2031-01-15T13:30:01");var stale=app.checkOut(late,Map.of("expectedGrandTotal",free.get("grandTotal"),"expectedStayRevision",free.get("stayRevision")));
        require(!ok(stale)&&"QUOTE_CHANGED".equals(stale.get("code")),"Stale preview silently increased bill");
        require("0".equals(value("SELECT COUNT(*) FROM dbo.Payments WHERE booking_id="+late)),"Stale quote charged money");
        var beyond=app.previewCheckout(late);require(money(beyond,"roomTotal")==410000&&money(beyond,"overstayTotal")==80000,"Overstay changed captured package or rate");
        require(Boolean.TRUE.equals(beyond.get("nextBookingConflict")),"Next arrival conflict not exposed to admin");
        var paid=checkout(app,late);require(ok(paid),paid.toString());int payment=((Number)paid.get("paymentId")).intValue();
        Object frozen=app.getPayment(payment).get("invoice");time.at("2031-01-16T22:00");
        require(frozen.equals(app.getPayment(payment).get("invoice")),"Paid invoice recalculated with time/catalog changes");
        time.at("2031-01-15T14:00");require(!ok(app.checkIn(next)),"Next guest checked into an unclean room");
        time.at("2031-01-15T14:00:01");OperationsTestSupport.cleaned(3);OperationsTestSupport.inspectedGuest(next);require(ok(app.checkIn(next)),"Next guest blocked after cleaning deadline");
        sql("UPDATE dbo.Properties SET grace_minutes=30,cleaning_minutes=30 WHERE property_id=1");
        pass("captured terms survive edits; stale fee preview rolls back; overstay does not switch packages; future arrival conflict and invoice immutability");

        time.at("2031-01-15T10:00");int extension=book(app,4,"2031-01-15T10:00","2031-01-15T12:00");
        OperationsTestSupport.inspectedGuest(extension);require(ok(app.checkIn(extension)),"Extension check-in failed");
        var quote=app.previewExtension(extension,"2031-01-15T14:00+07:00");require(ok(quote)&&money(quote,"extraAmount")==160000,"Extension quote wrong");
        Map<String,Object> accepted=Map.of("checkoutAt","2031-01-15T14:00+07:00","expectedAmount",quote.get("extraAmount"),"expectedStayRevision",quote.get("stayRevision"),"accepted",true);
        require(!ok(app.extendStay(extension,new HashMap<>(Map.of("checkoutAt","2031-01-15T14:00","expectedAmount",160000,"expectedStayRevision",quote.get("stayRevision"),"accepted",false)),1)),"Unaccepted extension persisted");
        require(ok(app.extendStay(extension,accepted,1)),"Accepted extension failed");require(!ok(app.extendStay(extension,accepted,1)),"Extension replay charged twice");
        require("1".equals(value("SELECT COUNT(*) FROM dbo.BookingStayExtensions WHERE booking_id="+extension)),"Extension duplicated");
        require(value("SELECT checkout_at FROM dbo.Bookings WHERE booking_id="+extension).contains("12:00"),"Extension rewrote original price interval");
        time.at("2031-01-15T14:30");require(money(app.previewCheckout(extension),"roomTotal")==410000,"Extended grace/deadline calculation wrong");
        require(!ok(app.previewExtension(extension,"2031-01-15T15:00")),"Overdue extension erased an overstay");
        pass("extension requires accepted captured-rate quote, preserves original booked interval and rejects replay or overdue rewrite");

        time.at("2031-01-15T10:00");int race=book(app,5,"2031-01-15T10:00","2031-01-15T11:00");
        var raceQuote=app.previewExtension(race,"2031-01-15T12:00");
        var results=concurrent(() -> app.extendStay(race,Map.of("checkoutAt","2031-01-15T12:00","expectedAmount",raceQuote.get("extraAmount"),"expectedStayRevision",raceQuote.get("stayRevision"),"accepted",true),1),
            () -> app.createBooking(Map.of("billingUnit","Hour","customerId",1,"roomId",5,"checkinAt","2031-01-15T12:00","checkoutAt","2031-01-15T13:00")));
        require(results.stream().filter(StayTimingSqlServerIT::ok).count()==1,"Extension/new reservation oversold the same room");
        pass("concurrent extension and next reservation serialize on room then booking locks");

        time.at("2031-01-15T10:00");int night=id(app.createBooking(Map.of("customerId",1,"roomId",6,"checkinDate","2031-01-15","checkoutDate","2031-01-16")));
        require(!ok(app.checkIn(night)),"Nightly guest checked in before 14:00");time.at("2031-01-15T14:00");OperationsTestSupport.inspectedGuest(night);require(ok(app.checkIn(night)),"14:00 check-in blocked");
        time.at("2031-01-16T12:30");require(money(app.previewCheckout(night),"roomTotal")==400000,"Night grace charged");
        time.at("2031-01-16T12:30:01");require(money(app.previewCheckout(night),"roomTotal")==600000,"Half-night tier wrong");
        time.at("2031-01-16T18:00");require(money(app.previewCheckout(night),"roomTotal")==600000,"18:00 boundary wrong");
        time.at("2031-01-16T18:00:01");require(money(app.previewCheckout(night),"roomTotal")==800000,"Full-night tier wrong");
        var invoice=app.previewCheckout(night);
        var approved=Map.<String,Object>of("expectedGrandTotal",invoice.get("grandTotal"),"expectedStayRevision",invoice.get("stayRevision"));
        PaymentTestSupport.collect(night,invoice,ADMIN);
        var checkouts=concurrent(() -> app.checkOut(night,approved),() -> app.checkOut(night,approved));
        require(checkouts.stream().filter(StayTimingSqlServerIT::ok).count()==1&&"1".equals(value("SELECT COUNT(*) FROM dbo.Payments WHERE booking_id="+night)),"Checkout charged twice");
        pass("night check-in/out and grace/tier boundaries use captured prices; concurrent checkout creates one payment");
        System.out.println("Passed "+passed+" timing groups.");
    }
    private static List<Map<String,Object>> concurrent(Supplier<Map<String,Object>> first,Supplier<Map<String,Object>> second) throws Exception {
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var a=pool.submit(() -> {start.await();return first.get();});var b=pool.submit(() -> {start.await();return second.get();});
            start.countDown();return List.of(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS));
        } finally {pool.shutdownNow();}
    }
}
