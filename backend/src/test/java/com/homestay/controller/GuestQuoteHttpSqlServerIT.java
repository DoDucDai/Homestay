package com.homestay.controller;

import com.homestay.HomestayApplication;
import com.homestay.db.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;

/** Real HTTP/session/CSRF and SQL snapshots, never the application's database. */
public final class GuestQuoteHttpSqlServerIT {
    static Map<String,Object> hour(int room){return new LinkedHashMap<>(Map.of("roomId",room,"billingUnit","Hour","startMode","Scheduled","checkinAt","2031-01-15T13:00+07:00","checkoutAt","2031-01-15T15:00+07:00","guests",2,"services",List.of(Map.of("serviceId",1,"quantity",2,"serviceAt","2031-01-15T13:00+07:00"))));}
    static Map<String,Object> create(Client client,Map<String,Object> request)throws Exception{var response=client.write("POST","/api/guest/quotes",request);status(response,200);return data(response);}
    static String path(Map<String,Object> quote){return "/api/guest/quotes/"+quote.get("quoteId");}
    static java.net.http.HttpResponse<String> review(Client client,Map<String,Object> quote)throws Exception{return client.write("POST",path(quote)+"/review",Map.of("expectedVersion",quote.get("version")));}
    static Map<String,Object> servicePolicy(){return new LinkedHashMap<>(Map.ofEntries(Map.entry("enabled",true),Map.entry("group","Tiện ích"),Map.entry("description","Dịch vụ thử đã cấu hình"),Map.entry("icon","other"),Map.entry("unit","use"),Map.entry("propertyIds",List.of(42,43)),Map.entry("weekdays",List.of(1,2,3,4,5,6,7)),Map.entry("opensAt","00:00"),Map.entry("closesAt","23:59"),Map.entry("maxQuantity",999),Map.entry("requiresConfirmation",true)));}
    static void configureService(Client admin)throws Exception{status(admin.write("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",0,"policy",servicePolicy())),200);}
    static long money(Map<String,Object> quote,String key){return ((Number)quote.get(key)).longValue();}
    @SuppressWarnings("unchecked") static void totals(Map<String,Object> quote){long sum=((List<Map<String,Object>>)quote.get("lineItems")).stream().mapToLong(line->money(line,"total")).sum();require(sum+money(quote,"additionalFees")==money(quote,"grandTotal"),"Line items do not reconcile");}
    public static void main(String[] args)throws Exception{
        if(args.length==1&&"--child".equals(args[0])){require(System.getenv("DB_NAME").matches("HomestayQuoteTest_[a-f0-9]{32}"),"Unsafe child DB");checks();return;}
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Local SQL required");
        String name="HomestayQuoteTest_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()){
            boolean created=false;try{
                execute(statement,"CREATE DATABASE ["+name+"]");created=true;execute(statement,"USE ["+name+"]");
                String schema=Files.readString(Path.of("../database/schema.sql"));
                for(String batch:schema.substring(schema.indexOf("CREATE TABLE Users")).split("(?im)^\\s*GO\\s*$"))if(!batch.isBlank())execute(statement,batch);
                seed(connection);execute(statement,"INSERT dbo.Services(service_name,unit_price,status) VALUES(N'Test breakfast',50000,N'Hoạt động'),(N'Stopped',10000,N'Ngừng')");
                GuestQuoteMigration.migrate(connection);GuestQuoteMigration.migrate(connection);
                var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",System.getProperty("java.class.path"),GuestQuoteHttpSqlServerIT.class.getName(),"--child");
                process.environment().put("DB_NAME",name);process.inheritIO();var child=process.start();
                if(!child.waitFor(240,TimeUnit.SECONDS)){child.destroyForcibly().waitFor();throw new AssertionError("Quote tests timed out");}require(child.exitValue()==0,"Quote tests failed");
            }finally{if(created){execute(statement,"USE master");execute(statement,"ALTER DATABASE ["+name+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");execute(statement,"DROP DATABASE ["+name+"]");System.out.println("Disposed isolated guest quote database.");}}
        }
    }
    static void checks()throws Exception{
        var app=new SpringApplication(HomestayApplication.class);app.addInitializers(c->c.getBeanFactory().registerSingleton("quoteTestClock",TIME));
        try(var context=(ServletWebServerApplicationContext)app.run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=ERROR","--server.servlet.session.cookie.secure=false")){
            GuestRoomSearchHttpSqlServerIT.base="http://127.0.0.1:"+context.getWebServer().getPort();
            Client anonymous=new Client(),admin=new Client(),alice=new Client(),bob=new Client();admin.login("admin");alice.login("alice");bob.login("bob");
            configureService(admin);
            facts(admin,1,2,"wifi");facts(admin,2,4,"wifi");facts(admin,6,2,"wifi");facts(admin,7,2,"wifi");
            sql("UPDATE dbo.Rooms SET hourly_package_2=250000,hourly_package_4=350000,hourly_package_8=550000 WHERE room_id=1");
            status(anonymous.send("POST","/api/guest/quotes",hour(1),false),401);status(alice.send("POST","/api/guest/quotes",hour(1),false),403);
            var quote=create(alice,hour(1));require(money(quote,"creatorUserId")==2&&money(quote,"grandTotal")==350000,"Incorrect creator or server price");totals(quote);
            status(alice.get(path(quote)),200);status(alice.send("HEAD",path(quote),null,false),200);status(bob.get(path(quote)),404);status(admin.get(path(quote)),404);status(review(bob,quote),404);status(anonymous.get(path(quote)),401);
            for(String field:List.of("grandTotal","roomTotal","ownerUserId","creatorUserId","version","expiresAt")){var forged=hour(1);forged.put(field,1);status(alice.write("POST","/api/guest/quotes",forged),400);}
            require("1".equals(value("SELECT COUNT(*) FROM dbo.GuestQuotes")),"Rejected request saved a quote");
            pass("session ownership, CSRF and allowlisted input prevent cross-account reads/review and forged price, owner or expiry");
            for(Object services:List.of(List.of(Map.of("serviceId",1,"quantity",0,"serviceAt","2031-01-15T13:00+07:00")),List.of(Map.of("serviceId",1,"quantity",1000,"serviceAt","2031-01-15T13:00+07:00")),List.of(Map.of("serviceId",1,"quantity",1,"serviceAt","2031-01-15T13:00+07:00"),Map.of("serviceId",1,"quantity",2,"serviceAt","2031-01-15T13:00+07:00")),List.of(Map.of("serviceId",1,"quantity",1,"unitPrice",1)))){var bad=hour(1);bad.put("services",services);status(alice.write("POST","/api/guest/quotes",bad),400);}
            var stopped=hour(1);stopped.put("services",List.of(Map.of("serviceId",2,"quantity",1,"serviceAt","2031-01-15T13:00+07:00")));status(alice.write("POST","/api/guest/quotes",stopped),409);
            var large=hour(1);large.put("guests",3);status(alice.write("POST","/api/guest/quotes",large),409);
            var unknown=hour(3);status(alice.write("POST","/api/guest/quotes",unknown),409);
            pass("service quantity, duplicate IDs, stopped services, capacity and absent hourly rates are validated by server");
            status(alice.write("POST",path(quote)+"/review",Map.of("expectedVersion",2)),409);status(review(alice,quote),200);
            sql("UPDATE dbo.Rooms SET hourly_package_2=260000 WHERE room_id=1; UPDATE dbo.Services SET unit_price=60000 WHERE service_id=1");
            var persisted=data(alice.get(path(quote)));require(money(persisted,"grandTotal")==350000,"Read recalculated old snapshot");
            var changed=review(alice,quote);status(changed,409);require("QUOTE_CHANGED".equals(data(changed).get("code")),"Missing explicit conflict");
            var next=child(data(changed),"replacementQuote");require(money(next,"version")==2&&money(next,"grandTotal")==380000,"Replacement incorrect");totals(next);
            require(path(next).equals(path(child(data(review(alice,quote)),"replacementQuote"))),"Retry created another revision");status(review(alice,next),200);
            require("Superseded".equals(data(alice.get(path(quote))).get("state")),"Old quote not marked superseded");
            pass("snapshots stay immutable; changed prices return a new explicit version, and retry reuses that version");
            sql("UPDATE dbo.Services SET unit_price=70000 WHERE service_id=1");var pool=Executors.newFixedThreadPool(2);try{
                var a=pool.submit(()->review(alice,next));var b=pool.submit(()->review(alice,next));var ra=a.get();var rb=b.get();status(ra,409);status(rb,409);
                require(path(child(data(ra),"replacementQuote")).equals(path(child(data(rb),"replacementQuote"))),"Concurrent reviews forked revision");
            }finally{pool.shutdownNow();}
            pass("concurrent reviews produce exactly one replacement snapshot");
            var guestChange=hour(2);guestChange.put("guests",3);var guestQuote=create(alice,guestChange);require(money(guestQuote,"guests")==3&&!path(guestQuote).equals(path(quote)),"New selection reused old quote");
            var serviceChange=hour(2);serviceChange.put("services",List.of());var empty=create(alice,serviceChange);require(money(empty,"serviceTotal")==0,"Removed services retained");
            book(admin,2,"13:00","15:00");var unavailable=review(alice,empty);status(unavailable,409);require("QUOTE_UNAVAILABLE".equals(data(unavailable).get("code")),"Availability change not explicit");
            String bookings=value("SELECT COUNT(*) FROM dbo.Bookings");require("1".equals(bookings)&&"0".equals(value("SELECT COUNT(*) FROM dbo.Payments")),"Quotes wrote bookings/payments");
            pass("room, guest and service changes produce separate choices; quotes do not hold rooms or create bookings/payments");
            var now=new LinkedHashMap<String,Object>(Map.of("roomId",6,"billingUnit","Hour","startMode","Now","durationMinutes",120,"guests",2));var receiveNow=create(alice,now);
            require("2031-01-15T10:00+07:00".equals(child(receiveNow,"selection").get("scheduledStartAt")),"Receive-now ignored server clock");
            TIME.at("2031-01-15T10:02");var nowReview=review(alice,receiveNow);status(nowReview,200);require("2031-01-15T10:02+07:00".equals(child(data(nowReview),"reviewedSelection").get("scheduledStartAt")),"Receive-now did not recheck actual current interval");
            TIME.at("2031-01-15T10:10");var expired=review(alice,receiveNow);status(expired,409);require("QUOTE_EXPIRED".equals(data(expired).get("code")),"Exact TTL boundary accepted");require("Expired".equals(data(alice.get(path(receiveNow))).get("state")),"Expired quote not readable as expired");
            pass("receive-now rechecks the current interval without endless revisions; exact server TTL boundary expires");
            sql("UPDATE dbo.Rooms SET weekend_price=600000,weekend_days='6,7' WHERE room_id=1");
            var night=create(alice,Map.of("roomId",1,"billingUnit","Night","guests",2,"checkinDate","2031-01-18","checkoutDate","2031-01-20"));
            require(money(night,"grandTotal")==1200000,"Weekend quote wrong");totals(night);
            require("2031-01-18T17:00+07:00".equals(child(night,"selection").get("scheduledStartAt"))&&"2031-01-20T11:00+07:00".equals(child(night,"selection").get("scheduledEndAt")),"Property schedule ignored");status(review(alice,night),200);
            sql("UPDATE dbo.Properties SET grace_minutes=20 WHERE property_id=42");status(review(alice,night),409);
            pass("night totals reconcile with weekend lines and property schedule; changed stay terms require a new version");
            var utc=hour(7);utc.put("checkinAt","2031-01-15T06:00Z");utc.put("checkoutAt","2031-01-15T08:00Z");var utcQuote=create(alice,utc);require("2031-01-15T13:00+07:00".equals(child(utcQuote,"selection").get("scheduledStartAt")),"Offset changed schedule");status(review(alice,utcQuote),200);
            sql("UPDATE dbo.Services SET status=N'Ngừng' WHERE service_id=1");status(review(alice,utcQuote),409);
            var noServices=hour(7);noServices.put("services",List.of());var capacity=create(alice,noServices);facts(admin,7,1,"wifi");status(review(alice,capacity),409);
            require(bookings.equals(value("SELECT COUNT(*) FROM dbo.Bookings")),"Quote checking changed inventory");
            for(String secret:List.of("PRIVATE_GUEST_NAME","990123456789","0909999999","password","cccd"))require(!JSON.writeValueAsString(quote).contains(secret),"Quote leaks "+secret);
            pass("offset timestamps, discontinued services and reduced capacity revalidate; snapshots contain no guest identity or operational PII");
            // Rate limit is persisted and account-specific, including after restart.
            sql("UPDATE dbo.GuestQuotes SET created_at_utc=DATEADD(day,-1,created_at_utc)");
            for(int i=0;i<30;i++)create(bob,Map.of("roomId",6,"billingUnit","Hour","startMode","Now","durationMinutes",60,"guests",1));
            status(bob.write("POST","/api/guest/quotes",Map.of("roomId",6,"billingUnit","Hour","startMode","Now","durationMinutes",60,"guests",1)),429);
            create(alice,Map.of("roomId",6,"billingUnit","Hour","startMode","Now","durationMinutes",60,"guests",1));
            pass("persisted per-account rate limit bounds quote creation without blocking a second account");
            System.out.println("Passed "+passed+" guest quote groups.");
        }
    }
}
