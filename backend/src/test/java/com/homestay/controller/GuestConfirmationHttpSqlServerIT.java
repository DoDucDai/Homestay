package com.homestay.controller;
import com.homestay.HomestayApplication;
import com.homestay.db.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;

/** Payment-required holds use real HTTP, account sessions, SQL locks and restart-stable keys. */
public final class GuestConfirmationHttpSqlServerIT {
    static Map<String,Object> choice(int room){var choice=GuestQuoteHttpSqlServerIT.hour(room);choice.put("services",List.of());return choice;}
    static Map<String,Object> quote(Client who,int room)throws Exception{return GuestQuoteHttpSqlServerIT.create(who,choice(room));}
    static Map<String,Object> body(Map<String,Object> quote){return new LinkedHashMap<>(Map.of("quoteId",quote.get("quoteId"),"expectedVersion",quote.get("version"),"acceptedTermsVersion",child(quote,"terms").get("version"),"acceptedTerms",true,"contact",Map.of("fullName","PRIVATE_BOOKER <script>","phone","0901234567","email","booker@example.org","companions",List.of("PRIVATE_COMPANION"))));}
    static HttpResponse<String> send(Client who,Map<String,Object> body,String key)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(base+"/api/guest/bookings")).timeout(Duration.ofSeconds(25)).header("Content-Type","application/json").header("X-CSRF-TOKEN",who.token);
        if(key!=null)request.header("Idempotency-Key",key);
        return who.http.send(request.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    static String key(){return UUID.randomUUID().toString();}
    static int booking(Map<String,Object> receipt){return ((Number)receipt.get("bookingId")).intValue();}
    static Map<String,Object> hold(Client who,Map<String,Object> quote)throws Exception{var response=send(who,body(quote),key());status(response,200);return data(response);}
    static ServletWebServerApplicationContext start(boolean enabled){var app=new SpringApplication(HomestayApplication.class);app.addInitializers(c->c.getBeanFactory().registerSingleton("confirmationClock",TIME));var context=(ServletWebServerApplicationContext)app.run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=ERROR","--server.servlet.session.cookie.secure=false","--homestay.booking.enabled="+enabled);GuestRoomSearchHttpSqlServerIT.base="http://127.0.0.1:"+context.getWebServer().getPort();return context;}
    static Map<String,Object> voucher(String code,int total){
        return new LinkedHashMap<>(Map.of("code",code,"discountType","Percent","discountValue",10,"maxDiscount",100000,
            "minRoomTotal",0,"startsAt","2031-01-01T00:00","endsAt","2031-01-16T00:00",
            "totalLimit",total,"accountLimit",1,"enabled",true));
    }

    static void voucherRace(Client admin,Client alice,Client bob)throws Exception{
        TIME.at("2031-01-15T10:50");
        String url="/api/admin/vouchers";
        var rule=voucher("LAST",1);
        status(alice.write("POST",url,rule),403);
        status(alice.get(url),403);
        var created=admin.write("POST",url,rule);
        status(created,200);
        var edit=url+"/"+data(created).get("voucherId");
        status(admin.write("POST",url,rule),409);
        var first=choice(1);
        first.put("voucherCode","last");
        var second=choice(6);
        second.put("voucherCode","LAST");
        var old=GuestQuoteHttpSqlServerIT.create(alice,first);
        rule.put("revision",1);
        rule.put("discountValue",15);
        status(admin.write("PUT",edit,rule),200);
        status(admin.write("PUT",edit,rule),409);
        var changed=send(alice,body(old),key());
        status(changed,409);
        require("QUOTE_CHANGED".equals(data(changed).get("code")),"Price change accepted silently");
        var a=child(data(changed),"replacementQuote");
        var b=GuestQuoteHttpSqlServerIT.create(bob,second);
        require("0".equals(value("SELECT COUNT(*) FROM dbo.VoucherRedemptions")),"Quote used quota");
        var start=new CyclicBarrier(2);
        String ka=key(),kb=key();
        try(var pool=Executors.newFixedThreadPool(2)){
            var fa=pool.submit(()->{start.await(5,TimeUnit.SECONDS);return send(alice,body(a),ka);});
            var fb=pool.submit(()->{start.await(5,TimeUnit.SECONDS);return send(bob,body(b),kb);});
            var ra=fa.get();var rb=fb.get();
            boolean won=ra.statusCode()==200;
            status(won?ra:rb,200);
            status(won?rb:ra,409);
            var owner=won?alice:bob;
            int id=booking(data(won?ra:rb));
            var replay=send(owner,body(won?a:b),won?ka:kb);
            status(replay,200);
            require(booking(data(replay))==id,"Duplicate hold on retry");
            require("1".equals(value("SELECT COUNT(*) FROM dbo.VoucherRedemptions WHERE state='Held'")),"Incorrect final quota");
            for(int i=0;i<2;i++)status(owner.write("POST","/api/guest/bookings/"+id+"/cancel-hold",Map.of()),200);
            require("1".equals(value("SELECT COUNT(*) FROM dbo.VoucherRedemptions WHERE state='Released'")),"Release replay");
        }
        var expiring=GuestQuoteHttpSqlServerIT.create(alice,first);
        rule.put("revision",2);rule.put("endsAt","2031-01-15T10:51");
        status(admin.write("PUT",edit,rule),200);
        TIME.at("2031-01-15T10:51");
        var expired=send(alice,body(expiring),key());
        status(expired,409);
        require("QUOTE_UNAVAILABLE".equals(data(expired).get("code")),"Voucher expiry was ignored");
        pass("voucher permissions, reapproval, last quota across rooms, retry, cancellation and exact expiry");
    }

    public static void main(String[] args)throws Exception{
        if(args.length==1&&"--child".equals(args[0])){require(System.getenv("DB_NAME").matches("HomestayConfirmTest_[a-f0-9]{32}"),"Unsafe test database");checks();return;}
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Local SQL required");String name="HomestayConfirmTest_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()){
            boolean created=false;try{
                execute(statement,"CREATE DATABASE ["+name+"]");created=true;execute(statement,"USE ["+name+"]");String schema=Files.readString(Path.of("../database/schema.sql"));for(String batch:schema.substring(schema.indexOf("CREATE TABLE Users")).split("(?im)^\\s*GO\\s*$"))if(!batch.isBlank())execute(statement,batch);
                seed(connection);execute(statement,"INSERT dbo.Services(service_name,unit_price,status) VALUES(N'Test service',50000,N'Hoạt động')");GuestBookingMigration.migrate(connection);GuestBookingMigration.migrate(connection);
                var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",System.getProperty("java.class.path"),GuestConfirmationHttpSqlServerIT.class.getName(),"--child");process.environment().put("DB_NAME",name);process.inheritIO();var child=process.start();if(!child.waitFor(240,TimeUnit.SECONDS)){child.destroyForcibly().waitFor();throw new AssertionError("Confirmation checks timed out");}require(child.exitValue()==0,"Confirmation checks failed");
            }finally{if(created){execute(statement,"USE master");execute(statement,"ALTER DATABASE ["+name+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");execute(statement,"DROP DATABASE ["+name+"]");System.out.println("Disposed isolated guest confirmation database.");}}
        }
    }
    static void checks()throws Exception{
        Map<String,Object> firstQuote,firstReceipt,firstBody;String firstKey=key();
        try(var _=start(true)){
            Client admin=new Client(),alice=new Client(),bob=new Client(),anonymous=new Client();admin.login("admin");alice.login("alice");bob.login("bob");for(int room:List.of(1,2,6,7,8))facts(admin,room,2,"wifi");GuestQuoteHttpSqlServerIT.configureService(admin);
            sql("UPDATE dbo.Rooms SET hourly_package_2=250000,hourly_package_4=350000,hourly_package_8=550000 WHERE room_id=1");
            firstQuote=quote(alice,1);firstBody=body(firstQuote);
            status(anonymous.send("POST","/api/guest/bookings",firstBody,false),401);status(alice.send("POST","/api/guest/bookings",firstBody,false),403);status(send(alice,firstBody,null),400);
            for(String field:List.of("grandTotal","ownerUserId","customerId","status","holdExpiresAt")){var forged=new LinkedHashMap<>(firstBody);forged.put(field,1);status(send(alice,forged,key()),400);}
            var noTerms=new LinkedHashMap<>(firstBody);noTerms.put("acceptedTerms",false);status(send(alice,noTerms,key()),400);var wrongTerms=new LinkedHashMap<>(firstBody);wrongTerms.put("acceptedTermsVersion","forged");status(send(alice,wrongTerms,key()),409);status(send(bob,firstBody,key()),404);
            var first=send(alice,firstBody,firstKey);status(first,200);firstReceipt=data(first);require("PendingPayment".equals(firstReceipt.get("status"))&&"Unpaid".equals(firstReceipt.get("paymentStatus"))&&Boolean.FALSE.equals(firstReceipt.get("paymentAvailable")),"Client success treated as confirmed or paid");require("2031-01-15T10:15+07:00".equals(firstReceipt.get("holdExpiresAt")),"Hold TTL is not 15 minutes");require(((Number)firstReceipt.get("amountDue")).longValue()==250000,"Amount did not come from quote");
            int id=booking(firstReceipt);require(value("SELECT customer_id FROM dbo.Bookings WHERE booking_id="+id)==null,"Unverified contact linked to customer");require("1".equals(value("SELECT COUNT(*) FROM dbo.Customers")),"Guest confirmation created/inferred verified identity");require("0".equals(value("SELECT COUNT(*) FROM dbo.Payments")),"Hold manufactured payment");
            status(bob.get("/api/guest/bookings/"+id),404);status(bob.write("POST","/api/guest/bookings/"+id+"/cancel-hold",Map.of()),404);status(admin.write("PUT","/api/checkin/"+id,com.homestay.controller.OperationsTestSupport.checkinRevision(id)),409);
            status(alice.write("POST","/api/guest/bookings/"+id+"/pay",Map.of("paid",true)),403);
            var adminList=admin.get("/api/bookings?status=PendingPayment");status(adminList,200);require(adminList.body().contains("PRIVATE_BOOKER"),"Admin cannot see pending contact without directory join");
            pass("confirmation binds session/CSRF/terms, captures private contacts separately, creates an unpaid hold and denies early check-in/payment forgery");
            var again=send(alice,firstBody,firstKey);status(again,200);require(booking(data(again))==id&&Boolean.TRUE.equals(data(again).get("replayed")),"Retry duplicated hold");var changedContact=new LinkedHashMap<>(firstBody);changedContact.put("contact",Map.of("fullName","Different","phone","0901234567"));var mismatch=send(alice,changedContact,firstKey);status(mismatch,409);require("IDEMPOTENCY_MISMATCH".equals(data(mismatch).get("code")),"Key reused for different contact");status(send(alice,firstBody,key()),409);
            var unavailable=data(anonymous.get(availability(1,"13:00","15:00","&guests=2")));require(!Boolean.TRUE.equals(child(child(unavailable,"room"),"availability").get("available")),"Active hold did not block public availability");status(admin.write("POST","/api/bookings",Map.of("roomId",1,"customerId",1,"billingUnit","Hour","checkinAt","2031-01-15T13:00","checkoutAt","2031-01-15T15:00")),409);
            require(((Number)data(mismatch).get("bookingId")).intValue()==id,"Changed retry cannot reconcile its own existing booking");
            status(admin.write("PUT","/api/rooms/1/status",Map.of("status","Bảo trì")),409);
            pass("same-key retries and same-quote duplicates are safe; changed payload reconciles its owned booking; active holds block legacy booking and maintenance");
            var aq=quote(alice,2);var bq=quote(bob,2);var pool=Executors.newFixedThreadPool(2);try{var a=pool.submit(()->send(alice,body(aq),key()));var b=pool.submit(()->send(bob,body(bq),key()));var ra=a.get();var rb=b.get();require(List.of(ra.statusCode(),rb.statusCode()).containsAll(List.of(200,409)),"Both customers acquired same room or concurrency failed");}finally{pool.shutdownNow();}
            require("1".equals(value("SELECT COUNT(*) FROM dbo.Bookings WHERE room_id=2 AND status='PendingPayment'")),"Race created two live holds");pass("two customers confirming the same room receive one hold and one conflict");
            var priceQuote=quote(alice,7);sql("UPDATE dbo.Rooms SET hourly_price=hourly_price+10000 WHERE room_id=7");var repriced=send(alice,body(priceQuote),key());status(repriced,409);var replacement=child(data(repriced),"replacementQuote");require(replacement!=null&&((Number)replacement.get("version")).intValue()==2,"Changed price silently accepted");
            var tooMany=body(replacement);tooMany.put("contact",Map.of("fullName","Valid","phone","0901234567","companions",List.of("A","B")));status(send(alice,tooMany,key()),400);
            var service=choice(8);service.put("services",List.of(Map.of("serviceId",1,"quantity",1,"serviceAt","2031-01-15T13:00+07:00")));var serviceQuote=GuestQuoteHttpSqlServerIT.create(alice,service);var serviceHold=hold(alice,serviceQuote);status(alice.write("POST","/api/guest/bookings/"+booking(serviceHold)+"/cancel-hold",Map.of()),200);require("0".equals(value("SELECT COUNT(*) FROM dbo.Booking_Services")),"Unprovided service was recorded as used");
            pass("changed quote returns a reviewable replacement; companion count and prebook services remain requests without manufacturing fulfillment");
            var concurrentQuote=quote(alice,8);String sameKey=key();var samePool=Executors.newFixedThreadPool(2);try{
                var a=samePool.submit(()->send(alice,body(concurrentQuote),sameKey));var b=samePool.submit(()->send(alice,body(concurrentQuote),sameKey));var one=a.get();var two=b.get();status(one,200);status(two,200);require(booking(data(one))==booking(data(two)),"Concurrent same-key submits duplicated holds");
            }finally{samePool.shutdownNow();}
            pass("concurrent same-key submissions return the same committed hold");
            String snapshot=value("SELECT accepted_snapshot FROM dbo.GuestBookingReservations WHERE booking_id="+id);sql("UPDATE dbo.Rooms SET hourly_package_2=290000 WHERE room_id=1");try(var connection=DBConnection.getConnection()){GuestBookingMigration.migrate(connection);GuestBookingMigration.migrate(connection);}require(snapshot.equals(value("SELECT accepted_snapshot FROM dbo.GuestBookingReservations WHERE booking_id="+id)),"Migration or price edit changed accepted snapshot");
        }
        // Sessions are new; the DB key and payload hash must survive a different context lifecycle.
        try(var context=start(true)){
            Client alice=new Client(),bob=new Client(),admin=new Client(),anonymous=new Client();alice.login("alice");bob.login("bob");admin.login("admin");
            TIME.at("2031-01-15T10:11");var replay=send(alice,firstBody,firstKey);status(replay,200);require("PendingPayment".equals(data(replay).get("status")),"Quote expiry invalidated already-created hold");require(booking(data(replay))==booking(firstReceipt),"Restart duplicated booking or hash is unstable");pass("accepted snapshot and idempotency survive restart, migration replay and later price changes");
            TIME.at("2031-01-15T10:15");var expired=data(alice.get("/api/guest/bookings/"+booking(firstReceipt)));require("Expired".equals(expired.get("status")),"Exact hold deadline not expired");require("PendingPayment".equals(value("SELECT status FROM dbo.Bookings WHERE booking_id="+booking(firstReceipt))),"Expiry test unexpectedly depended on sweeper");
            var publicRoom=data(anonymous.get(availability(1,"13:00","15:00","&guests=2")));require(Boolean.TRUE.equals(child(child(publicRoom,"room"),"availability").get("available")),"Expired hold still blocks inventory before sweeper");
            var oldRetry=send(alice,firstBody,firstKey);status(oldRetry,200);require("Expired".equals(data(oldRetry).get("status")),"Retry revived expired hold");
            var expiredList=alice.get("/api/guest/bookings?status=Expired");status(expiredList,200);require(expiredList.body().contains(firstReceipt.get("reference").toString()),"Expired list omitted unswept hold");
            status(admin.write("PUT","/api/rooms/1/status",Map.of("status","Bảo trì")),200);status(admin.write("PUT","/api/rooms/1/status",Map.of("status","Trống")),200);
            var fresh=hold(bob,quote(bob,1));require(booking(fresh)!=booking(firstReceipt),"New customer reused expired booking");require(context.getBean(GuestConfirmationService.class).expireDue()>=1,"Expiry job did not persist expired state");
            pass("exact deadline releases room before housekeeping runs; retry does not revive, and another account can reserve it");
            TIME.at("2031-01-15T10:16");var now=GuestQuoteHttpSqlServerIT.create(alice,Map.of("roomId",6,"billingUnit","Hour","startMode","Now","durationMinutes",120,"guests",2));TIME.at("2031-01-15T10:18");var received=hold(alice,now);require("2031-01-15T10:18+07:00".equals(received.get("scheduledStartAt"))&&"2031-01-15T12:18+07:00".equals(received.get("scheduledEndAt")),"Now used stale quote start");require(value("SELECT actual_checkin_at FROM dbo.Bookings WHERE booking_id="+booking(received))==null,"Hold checked guest in");
            var cancelled=alice.write("POST","/api/guest/bookings/"+booking(received)+"/cancel-hold",Map.of());status(cancelled,200);require("Cancelled".equals(data(cancelled).get("status")),"Hold not cancelled");status(alice.write("POST","/api/guest/bookings/"+booking(received)+"/cancel-hold",Map.of()),200);
            var shortQuote=GuestQuoteHttpSqlServerIT.create(alice,Map.of("roomId",6,"billingUnit","Hour","startMode","Now","durationMinutes",1,"guests",2));var shortHold=hold(alice,shortQuote);require("2031-01-15T10:19+07:00".equals(shortHold.get("holdExpiresAt")),"Hold outlived selected short stay");TIME.at("2031-01-15T10:19");require("Expired".equals(data(alice.get("/api/guest/bookings/"+booking(shortHold))).get("status")),"Short stay did not expire at end");
            pass("receive-now resolves at confirmation; cancellation is owned/idempotent; a short stay expires before 15 minutes");
            var expiryQuote=quote(alice,7);TIME.at("2031-01-15T10:29");var expiredQuote=send(alice,body(expiryQuote),key());status(expiredQuote,409);require("QUOTE_EXPIRED".equals(data(expiredQuote).get("code")),"Expired quote created hold");
            for(int i=0;i<3;i++){var choice=choice(7);choice.put("checkinAt","2031-01-16T"+(10+i*3)+":00+07:00");choice.put("checkoutAt","2031-01-16T"+(11+i*3)+":00+07:00");hold(alice,GuestQuoteHttpSqlServerIT.create(alice,choice));}
            var limitQuote=quote(alice,8);var limited=send(alice,body(limitQuote),key());status(limited,429);require("HOLD_LIMIT".equals(data(limited).get("code")),"Hold limit missing");
            pass("expired quotes cannot reserve; persisted per-account active-hold limit bounds inventory abuse");
            var nightQuote=GuestQuoteHttpSqlServerIT.create(bob,Map.of("roomId",6,"billingUnit","Night","checkinDate","2031-01-17","checkoutDate","2031-01-19","guests",2));
            var nightResponse=send(bob,body(nightQuote),firstKey);status(nightResponse,200);var night=data(nightResponse);
            require(booking(night)!=booking(firstReceipt),"One account's idempotency key leaked another account's booking");
            require("2031-01-17T14:00+07:00".equals(night.get("scheduledStartAt"))&&"2031-01-19T12:00+07:00".equals(night.get("scheduledEndAt")),"Night confirmation lost property check-in/out times");
            require(((Number)night.get("amountDue")).longValue()==((Number)nightQuote.get("grandTotal")).longValue(),"Night total differs from accepted quote");
            require("Night".equals(value("SELECT billing_unit FROM dbo.Bookings WHERE booking_id="+booking(night)))&&value("SELECT checkin_at FROM dbo.Bookings WHERE booking_id="+booking(night))==null,"Night booking corrupted hourly compatibility fields");
            status(admin.write("PUT","/api/bookings/"+booking(night)+"/cancel",Map.of()),200);
            require("Cancelled".equals(data(bob.get("/api/guest/bookings/"+booking(night))).get("status")),"Admin hold cancellation not visible to owner");
            voucherRace(admin,alice,bob);
            pass("nightly holds retain property times and accepted totals; keys are scoped per account and admin can cancel unpaid holds");
        }
        try(var _=start(false)){
            Client alice=new Client(),bob=new Client();alice.login("alice");bob.login("bob");var disabled=quote(bob,8);require(Boolean.FALSE.equals(disabled.get("bookingEnabled")),"Incomplete online payment flow enabled by default");var rejected=send(bob,body(disabled),key());status(rejected,503);require("BOOKING_NOT_OPEN".equals(data(rejected).get("code")),"Disabled flow created hold");status(send(alice,firstBody,firstKey),200);
            pass("payment-required flow remains closed without configured provider while prior request replay remains available");
        }
        System.out.println("Passed "+passed+" guest confirmation groups.");
    }
}
