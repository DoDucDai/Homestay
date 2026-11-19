package com.homestay.controller;
import com.homestay.HomestayApplication;
import com.homestay.db.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;
import static com.homestay.controller.PaymentLedgerHttpSqlServerIT.*;

/** Local end-to-end acceptance for negotiation, refunds, operations and immutable documents. */
public final class BookingLifecycleHttpSqlServerIT {
    static String changes(int booking){return "/api/guest/bookings/"+booking+"/change-requests";}
    static HttpResponse<String> request(Client actor,int booking,Map<String,Object> body)throws Exception{return post(actor,changes(booking),body);}
    static HttpResponse<String> post(Client actor,String path,Map<String,Object> body)throws Exception{return actor.http.send(HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","application/json").header("X-CSRF-TOKEN",actor.token).header("Idempotency-Key",UUID.randomUUID().toString()).POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());}
    static int id(Map<String,Object> row){return ((Number)row.get("requestId")).intValue();}
    static HttpResponse<String> accept(Client actor,int booking,Map<String,Object> row)throws Exception{return actor.write("POST",changes(booking)+"/"+id(row)+"/accept",Map.of("accepted",true,"expectedRevision",row.get("revision")));}
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--demo-child")){InternshipDemo.run();return;}
        boolean demo=args.length==1&&args[0].equals("--demo");
        boolean preview=demo || args.length==1&&args[0].equals("--browser");
        if(args.length==1&&args[0].equals("--ui-child")){LifecycleUiFixture.run();return;}
        if(args.length==1&&args[0].equals("--child")){require(System.getenv("DB_NAME").matches("HomestayLifecycleTest_[a-f0-9]{32}"),"Unsafe child database");checks();return;}
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Local SQL required");String name="HomestayLifecycleTest_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DBConnection.getConnection();var s=c.createStatement()){boolean created=false;try{execute(s,"CREATE DATABASE ["+name+"]");created=true;execute(s,"USE ["+name+"]");String schema=Files.readString(Path.of("../database/schema.sql"));for(String batch:schema.substring(schema.indexOf("CREATE TABLE Users")).split("(?im)^\\s*GO\\s*$"))if(!batch.isBlank())execute(s,batch);if(demo)InternshipDemo.seed(c);else seed(c);
            var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",System.getProperty("java.class.path"),BookingLifecycleHttpSqlServerIT.class.getName(),demo?"--demo-child":preview?"--ui-child":"--child");builder.environment().put("DB_NAME",name);builder.inheritIO();var process=builder.start();if(!process.waitFor(preview?2800:300,TimeUnit.SECONDS)){process.destroyForcibly().waitFor();throw new AssertionError("Lifecycle checks timed out");}require(process.exitValue()==0,"Lifecycle checks failed");
        }finally{if(created){if(!c.getAutoCommit()){c.rollback();c.setAutoCommit(true);}execute(s,"USE master");execute(s,"ALTER DATABASE ["+name+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");execute(s,"DROP DATABASE ["+name+"]");System.out.println("Disposed isolated lifecycle database.");}}}
    }
    @SuppressWarnings("unchecked") static void checks()throws Exception{
        var app=new SpringApplication(HomestayApplication.class);app.addInitializers(c->c.getBeanFactory().registerSingleton("lifecycleTestClock",TIME));
        try(var context=(ServletWebServerApplicationContext)app.run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=ERROR","--homestay.booking.enabled=true","--homestay.payment.simulator-enabled=true","--homestay.payment.simulator-secret="+SECRET)){
            base="http://127.0.0.1:"+context.getWebServer().getPort();Client admin=new Client(),alice=new Client(),bob=new Client();admin.login("admin");alice.login("alice");bob.login("bob");facts(admin,1,3,"wifi");facts(admin,2,3,"wifi");facts(admin,6,3,"wifi");
            var held=GuestConfirmationHttpSqlServerIT.hold(alice,GuestQuoteHttpSqlServerIT.create(alice,GuestConfirmationHttpSqlServerIT.choice(1)));int booking=GuestConfirmationHttpSqlServerIT.booking(held);var sim=simulationIntent(alice,booking);status(callback(event(sim,"Succeeded")),200);
            String cashflow="/api/statistics/cashflow?month=1&year=2031&propertyId=";
            var northAfterFirstReceipt=data(admin.get(cashflow+42));
            var southBeforeChange=data(admin.get(cashflow+43));
            sql("UPDATE dbo.Rooms SET property_id=43 WHERE room_id=2");
            var selection=new LinkedHashMap<>(GuestConfirmationHttpSqlServerIT.choice(2));selection.put("guests",3);var response=request(alice,booking,Map.of("kind","Change","reason","Đổi phòng cho ba người","selection",selection));status(response,200);var proposed=data(response);status(bob.get(changes(booking)),404);status(accept(bob,booking,proposed),404);require(value("SELECT room_id FROM dbo.Bookings WHERE booking_id="+booking).equals("1"),"Preview moved inventory");
            sql("UPDATE dbo.Rooms SET hourly_price=100000 WHERE room_id=2");status(accept(alice,booking,proposed),409);require(value("SELECT room_id FROM dbo.Bookings WHERE booking_id="+booking).equals("1"),"Stale quote moved room");status(alice.write("POST",changes(booking)+"/"+id(proposed)+"/withdraw",Map.of()),200);
            response=request(alice,booking,Map.of("kind","Change","reason","Chấp thuận giá mới","selection",selection));status(response,200);var fresh=data(response);var pool=Executors.newFixedThreadPool(2);try{var a=pool.submit(()->accept(alice,booking,fresh));var b=pool.submit(()->accept(alice,booking,fresh));status(a.get(),200);status(b.get(),200);}finally{pool.shutdownNow();}
            require(value("SELECT room_id FROM dbo.Bookings WHERE booking_id="+booking).equals("2"),"Accepted change missing");require(((Number)data(alice.get("/api/guest/bookings/"+booking)).get("guests")).intValue()==3,"Guest count lost");require(value("SELECT COUNT(*) FROM dbo.BookingChangeRequests WHERE booking_id="+booking+" AND status='Accepted'").equals("1"),"Change applied twice");
            require(northAfterFirstReceipt.equals(data(admin.get(cashflow+42))) && southBeforeChange.equals(data(admin.get(cashflow+43))),
                "A room change moved a posted receipt between properties");
            var balance=simulationIntent(alice,booking);status(callback(event(balance,"Succeeded")),200);pass("changes keep inventory until consent, recheck price/capacity/ownership, and concurrent acceptance is idempotent");
            response=request(alice,booking,Map.of("kind","Cancel","reason","Không thể đến"));status(response,200);int cancel=id(data(response));var proposalBody=Map.<String,Object>of("expectedRevision",1,"fee",50000,"reason","Hai bên thỏa thuận phí cố định 50.000 VNĐ");status(alice.write("POST","/api/bookings/"+booking+"/change-requests/"+cancel+"/proposal",proposalBody),403);response=admin.write("POST","/api/bookings/"+booking+"/change-requests/"+cancel+"/proposal",proposalBody);status(response,200);var cancelQuote=data(response);
            require(value("SELECT status FROM dbo.Bookings WHERE booking_id="+booking).equals("Confirmed"),"Proposal cancelled without acceptance");status(accept(alice,booking,cancelQuote),200);status(accept(alice,booking,cancelQuote),200);require(value("SELECT status FROM dbo.Bookings WHERE booking_id="+booking).equals("Cancelled"),"Cancellation missing");require(value("SELECT COUNT(*) FROM dbo.PaymentEntries WHERE kind='Refund'").equals("0"),"Cancelled meant already refunded");var ledger=data(alice.get("/api/guest/bookings/"+booking+"/ledger"));require(((Number)ledger.get("total")).longValue()==50000,"Agreed fee lost");var refund=(Map<String,Object>)((List<?>)ledger.get("refunds")).getFirst();int refundId=((Number)refund.get("refundId")).intValue();
            var refundBody=Map.<String,Object>of("status","Refunded","method","Simulator","reason","Hoàn giả lập theo thỏa thuận");String resolve="/api/bookings/"+booking+"/refunds/"+refundId+"/resolve";status(alice.write("POST",resolve,refundBody),403);var real=new LinkedHashMap<>(refundBody);real.put("method","Cash");status(admin.write("POST",resolve,real),400);status(admin.write("POST",resolve,refundBody),200);status(admin.write("POST",resolve,refundBody),200);require(value("SELECT COUNT(*) FROM dbo.PaymentEntries WHERE booking_id="+booking+" AND kind='Refund'").equals("1"),"Refund duplicated");ledger=data(alice.get("/api/guest/bookings/"+booking+"/ledger"));require(((Number)ledger.get("netReceived")).longValue()==50000&&((Number)ledger.get("credit")).longValue()==0,"Refund did not reconcile");
            require(northAfterFirstReceipt.equals(data(admin.get(cashflow+42))),"Refund moved the first receipt");
            var south=data(admin.get(cashflow+43));
            require(Long.parseLong(south.get("refunded").toString())>0 && "50000".equals(south.get("fees")),
                "Refund and cancellation fee must be posted to the property at acceptance");
            sql("UPDATE dbo.Rooms SET property_id=42 WHERE room_id=2");
            require(south.equals(data(admin.get(cashflow+43))),"Changing a room's property moved historical entries");
            pass("receipt, refund and agreed fee retain their posting property after room changes");
            int refundEntry=Integer.parseInt(value("SELECT entry_id FROM dbo.PaymentEntries WHERE booking_id="+booking+" AND kind='Refund'"));status(bob.get("/api/documents/entries/"+refundEntry),404);String frozen=alice.get("/api/documents/entries/"+refundEntry).body();require(frozen.contains("\"simulated\":true")&&!frozen.contains("cccd"),"Receipt missing simulation marker or leaks ID");sql("UPDATE dbo.Rooms SET price=999999 WHERE room_id=2");require(frozen.equals(alice.get("/api/documents/entries/"+refundEntry).body()),"Receipt changed with room price");pass("cancel requires negotiated terms and owner consent; refund stays pending until admin action, cannot mix real/simulated money, and emits immutable private receipt");
            var notices=JSON.readTree(alice.get("/api/guest/notices").body());require(notices.size()>0,"No customer notifications");int notice=notices.get(0).get("noticeId").asInt();status(bob.write("POST","/api/guest/notices/"+notice+"/read",Map.of()),404);require(JSON.readTree(bob.get("/api/guest/notices").body()).isEmpty(),"Notice leaked to B");pass("in-app notices are scoped to the owner, including read mutations");
            var nightCreated=admin.write("POST","/api/bookings",Map.of("customerId",1,"bookerUserId",2,"roomId",6,"checkinDate","2031-01-15","checkoutDate","2031-01-16"));status(nightCreated,200);int night=((Number)data(nightCreated).get("bookingId")).intValue();String extension="/api/guest/bookings/"+night;var ext=data(alice.get(extension+"/extension-preview?checkoutAt=2031-01-17T12:00%2B07:00"));require(((Number)ext.get("extraNights")).intValue()==1,"Night extension missing");var acceptExt=Map.<String,Object>of("accepted",true,"checkoutAt","2031-01-17T12:00+07:00","expectedStayRevision",ext.get("stayRevision"),"expectedAmount",ext.get("extraAmount"));status(bob.write("POST",extension+"/extend",acceptExt),404);status(alice.write("POST",extension+"/extend",acceptExt),200);status(alice.write("POST",extension+"/extend",acceptExt),409);
            TIME.at("2031-01-15T14:00");status(admin.write("PUT","/api/checkin/"+night,com.homestay.controller.OperationsTestSupport.checkinRevision(night)),409);status(alice.write("POST","/api/rooms/6/housekeeping",Map.of("status","Ready","expectedRevision",0,"reason","Forged inspection")),403);status(admin.write("POST","/api/rooms/6/housekeeping",Map.of("status","Ready","expectedRevision",0,"reason","Đã kiểm tra thực tế fixture")),200);com.homestay.controller.OperationsTestSupport.inspectedGuest(night);status(admin.write("PUT","/api/checkin/"+night,com.homestay.controller.OperationsTestSupport.checkinRevision(night)),200);status(admin.write("POST","/api/rooms/6/housekeeping",Map.of("status","Dirty","expectedRevision",1,"reason","Occupied")),409);
            TIME.at("2031-01-17T12:00");collect(admin,night);var preview=data(admin.get("/api/checkout/preview/"+night));response=admin.write("POST","/api/checkout/"+night,Map.of("expectedGrandTotal",preview.get("grandTotal"),"expectedStayRevision",preview.get("stayRevision")));status(response,200);int statement=((Number)data(response).get("paymentId")).intValue();require(value("SELECT status FROM dbo.RoomHousekeeping WHERE room_id=6").equals("Dirty"),"Checkout auto-declared ready");status(admin.write("POST","/api/rooms/6/housekeeping",Map.of("status","Ready","expectedRevision",2,"reason","Skipped cleaning")),409);status(admin.write("POST","/api/rooms/6/housekeeping",Map.of("status","Cleaning","expectedRevision",2,"reason","Bắt đầu dọn")),200);status(admin.write("POST","/api/rooms/6/housekeeping",Map.of("status","Ready","expectedRevision",3,"reason","Đã dọn và kiểm tra")),200);status(admin.write("POST","/api/rooms/6/housekeeping",Map.of("status","Dirty","expectedRevision",3,"reason","Stale update")),409);
            pass("night extension uses captured price, owner checks and revision; check-in requires explicit readiness; checkout creates cleaning workflow with audit and stale-update protection");
            response=alice.get("/api/documents/statements/"+statement);status(response,200);String snapshot=response.body();status(bob.get("/api/documents/statements/"+statement),404);require(snapshot.contains("actualCheckoutAt")&&snapshot.contains("netReceived")&&!snapshot.contains("cccd")&&!snapshot.contains("customerAddress"),"Statement missing reconciliation or leaks private identity");sql("UPDATE dbo.Rooms SET price=777777 WHERE room_id=6");require(snapshot.equals(alice.get("/api/documents/statements/"+statement).body()),"Statement recalculated");status(alice.get("/api/operations"),403);status(admin.get("/api/operations?propertyId=43"),200);for(String page:List.of("guest-bookings.html","documents.html"))status(alice.get("/pages/"+page),200);for(String page:List.of("operations.html","payments.html")){status(alice.get("/pages/"+page),403);status(admin.get("/pages/"+page),200);}pass("final statements are immutable, private, reconcile receipt totals and include actual stay times; operations pages remain admin-only");
            TIME.at("2031-01-15T10:00");facts(admin,7,2,"wifi");facts(admin,8,2,"wifi");OperationsTestSupport.readyAll();
            InternshipAcceptance.checks(admin,alice,bob);
            int early=book(admin,7,"11:00","13:00");String exception="/api/bookings/"+early+"/stay-exception";
            status(admin.write("POST",exception,Map.of("kind","EarlyCheckin","expectedStayRevision",0,"accepted",true,"reason","Kiểm tra hồ sơ trước khi nhận sớm")),409);
            OperationsTestSupport.inspectedGuest(early);var earlyBody=Map.<String,Object>of("kind","EarlyCheckin","expectedStayRevision",1,"accepted",true,"reason","Khách đến sớm, đồng ý giữ nguyên giờ trả và miễn phụ phí");
            status(alice.write("POST",exception,earlyBody),403);status(admin.write("PUT","/api/checkin/"+early,com.homestay.controller.OperationsTestSupport.checkinRevision(early)),409);
            var noConsent=new LinkedHashMap<>(earlyBody);noConsent.put("accepted",false);status(admin.write("POST",exception,noConsent),400);
            status(admin.write("POST",exception,earlyBody),200);status(admin.write("POST",exception,earlyBody),409);
            require(value("SELECT CONVERT(varchar(16),actual_checkin_at,126) FROM dbo.Bookings WHERE booking_id="+early).equals("2031-01-15T10:00"),"Early arrival not captured");
            require(value("SELECT CONVERT(varchar(16),scheduled_start_at,126) FROM dbo.Bookings WHERE booking_id="+early).equals("2031-01-15T11:00"),"Early arrival rewrote agreed schedule");
            int blocked=book(admin,8,"12:00","14:00");var move=Map.<String,Object>of("kind","RoomMove","targetRoomId",8,"guests",2,"expectedStayRevision",2,"accepted",true,"reason","Khách đồng ý đổi phòng, giữ nguyên giá");
            status(admin.write("POST",exception,move),409);status(admin.write("PUT","/api/bookings/"+blocked+"/cancel",null),200);
            var crowded=new LinkedHashMap<>(move);crowded.put("guests",3);status(admin.write("POST",exception,crowded),400);
            sql("UPDATE dbo.Rooms SET hourly_price=99000 WHERE room_id=8");status(admin.write("POST",exception,move),200);status(admin.write("POST",exception,move),409);
            require(value("SELECT COUNT(*) FROM dbo.BookingStayEvents WHERE booking_id="+early).equals("2"),"Exception replay duplicated history");
            require(((Number)data(admin.get("/api/bookings/"+early+"/ledger")).get("total")).longValue()==140000,"Complimentary move repriced original stay");
            require(value("SELECT status FROM dbo.RoomHousekeeping WHERE room_id=7").equals("Dirty"),"Old room not marked dirty");
            OperationsTestSupport.cleaned(7);
            status(admin.write("POST","/api/bookings",Map.of("billingUnit","Hour","customerId",1,"roomId",7,"checkinAt","2031-01-15T10:15","checkoutAt","2031-01-15T11:15")),409);
            book(admin,7,"10:30","11:30");
            status(admin.write("POST","/api/bookings",Map.of("billingUnit","Hour","customerId",1,"roomId",8,"checkinAt","2031-01-15T10:15","checkoutAt","2031-01-15T11:00")),409);
            status(alice.get("/api/bookings/"+early+"/stay-events"),403);status(admin.get("/api/bookings/"+early+"/stay-events"),200);
            InternshipAcceptance.boardPages(admin);
            BookingPlanAcceptance.checks(admin,alice,bob);
            pass("admin early arrival and room move require consent, preserve prices, reject capacity/next-booking conflicts and replay; old room requires cleaning and buffer, new room blocks actual occupancy");

        }
    }
}
