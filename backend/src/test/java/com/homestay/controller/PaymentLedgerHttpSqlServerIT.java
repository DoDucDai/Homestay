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

public final class PaymentLedgerHttpSqlServerIT {
    static final String SECRET="disposable-local-simulator-test-secret-0123456789";
    static HttpResponse<String> create(Client actor,int booking,boolean admin,Map<String,Object> body,String key)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(base+(admin?"/api/bookings/":"/api/guest/bookings/")+booking+"/payment-intents")).header("Content-Type","application/json").header("X-CSRF-TOKEN",actor.token).header("Idempotency-Key",key).POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();return actor.http.send(request,HttpResponse.BodyHandlers.ofString());
    }
    static void collect(Client actor,int booking)throws Exception{var summary=data(actor.get("/api/bookings/"+booking+"/ledger"));var created=create(actor,booking,true,Map.of("method","Cash","purpose","Balance","expectedTotal",summary.get("total")),UUID.randomUUID().toString());status(created,200);var intent=data(created);status(confirm(actor,booking,intent,""),200);}
    static HttpResponse<String> confirm(Client actor,int booking,Map<String,Object> intent,String ref)throws Exception{return actor.write("POST","/api/bookings/"+booking+"/payment-intents/"+intent.get("intentId")+"/confirm",Map.of("receivedAmount",intent.get("amount"),"externalReference",ref,"reason","Đã đối soát với sổ thu fixture"));}
    static HttpResponse<String> callback(Map<String,Object> event,String signature)throws Exception{return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(base+"/api/simulator/callback")).header("Content-Type","application/json").header("X-Simulator-Signature",signature).POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(event))).build(),HttpResponse.BodyHandlers.ofString());}
    static Map<String,Object> event(Map<String,Object> intent,String outcome){return new LinkedHashMap<>(Map.of("eventId",UUID.randomUUID().toString(),"intentId",intent.get("intentId"),"amount",intent.get("amount"),"outcome",outcome,"currency","VND","timestamp",TIME.instant().getEpochSecond()));}
    static HttpResponse<String> callback(Map<String,Object> event)throws Exception{return callback(event,PaymentSimulator.sign(PaymentSimulator.canonical(event),SECRET));}
    static Map<String,Object> simulationIntent(Client guest,int booking)throws Exception{var summary=data(guest.get("/api/guest/bookings/"+booking+"/ledger"));var response=create(guest,booking,false,Map.of("method","Simulator","purpose","Balance","expectedTotal",summary.get("total")),UUID.randomUUID().toString());status(response,200);return data(response);}
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--child")){require(System.getenv("DB_NAME").matches("HomestayLedgerTest_[a-f0-9]{32}"),"Unsafe child database");checks();return;}
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Local SQL required");String name="HomestayLedgerTest_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DBConnection.getConnection();var s=c.createStatement()){boolean created=false;try{execute(s,"CREATE DATABASE ["+name+"]");created=true;execute(s,"USE ["+name+"]");String schema=Files.readString(Path.of("../database/schema.sql"));for(String batch:schema.substring(schema.indexOf("CREATE TABLE Users")).split("(?im)^\\s*GO\\s*$"))if(!batch.isBlank())execute(s,batch);seed(c);PaymentLedgerMigration.migrate(c);PaymentLedgerMigration.migrate(c);
            var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",System.getProperty("java.class.path"),PaymentLedgerHttpSqlServerIT.class.getName(),"--child");builder.environment().put("DB_NAME",name);builder.inheritIO();var process=builder.start();if(!process.waitFor(300,TimeUnit.SECONDS)){process.destroyForcibly().waitFor();throw new AssertionError("Ledger checks timed out");}require(process.exitValue()==0,"Ledger checks failed");
        }finally{if(created){execute(s,"USE master");execute(s,"ALTER DATABASE ["+name+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");execute(s,"DROP DATABASE ["+name+"]");System.out.println("Disposed isolated payment database.");}}}
    }
    static void checks()throws Exception{
        var app=new SpringApplication(HomestayApplication.class);app.addInitializers(c->c.getBeanFactory().registerSingleton("ledgerTestClock",TIME));
        try(var context=(ServletWebServerApplicationContext)app.run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=ERROR","--homestay.booking.enabled=true","--homestay.payment.simulator-enabled=true","--homestay.payment.simulator-secret="+SECRET)){
            base="http://127.0.0.1:"+context.getWebServer().getPort();OperationsTestSupport.readyAll();Client admin=new Client(),alice=new Client(),bob=new Client();admin.login("admin");alice.login("alice");bob.login("bob");
            int booking=book(admin,1,"10:00","12:00");sql("UPDATE dbo.Bookings SET booker_user_id=2 WHERE booking_id="+booking);com.homestay.controller.OperationsTestSupport.inspectedGuest(booking);status(admin.write("PUT","/api/checkin/"+booking,com.homestay.controller.OperationsTestSupport.checkinRevision(booking)),200);
            var summary=data(admin.get("/api/bookings/"+booking+"/ledger"));long total=((Number)summary.get("total")).longValue();status(bob.get("/api/guest/bookings/"+booking+"/ledger"),404);status(alice.get("/api/bookings/"+booking+"/ledger"),403);
            status(create(alice,booking,false,Map.of("method","Cash","purpose","Balance","expectedTotal",total),UUID.randomUUID().toString()),403);
            status(admin.write("POST","/api/checkout/"+booking,Map.of("expectedGrandTotal",total,"expectedStayRevision",summary.get("stayRevision"))),409);require(value("SELECT COUNT(*) FROM dbo.Payments").equals("0"),"Checkout manufactured a receipt");
            String key=UUID.randomUUID().toString();var request=Map.<String,Object>of("method","Cash","purpose","Deposit","amount",50000,"expectedTotal",total);var created=create(admin,booking,true,request,key);status(created,200);var intent=data(created);status(create(admin,booking,true,request,key),200);var forged=new LinkedHashMap<>(request);forged.put("amount",50001);status(create(admin,booking,true,forged,key),409);
            status(confirm(alice,booking,intent,""),403);status(confirm(admin,booking,intent,""),200);status(confirm(admin,booking,intent,""),200);status(admin.write("PUT","/api/bookings/"+booking+"/cancel",null),409);summary=data(admin.get("/api/bookings/"+booking+"/ledger"));require(((Number)summary.get("netReceived")).longValue()==50000,"Partial receipt duplicated");require(value("SELECT COUNT(*) FROM dbo.Payments").equals("0"),"Deposit generated final invoice");
            status(admin.write("POST","/api/checkout/"+booking,Map.of("expectedGrandTotal",total,"expectedStayRevision",summary.get("stayRevision"))),409);
            pass("ownership, server amounts, durable keys and partial cash receipts are separate from checkout");
            created=create(admin,booking,true,Map.of("method","ManualTransfer","purpose","Balance","expectedTotal",total),UUID.randomUUID().toString());status(created,200);var balance=data(created);status(confirm(admin,booking,balance,""),400);
            status(admin.write("POST","/api/bookings/"+booking+"/payment-intents/"+balance.get("intentId")+"/confirm",Map.of("receivedAmount",1,"reason","Insufficient transfer","externalReference","BANK-0001")),400);
            var pool=Executors.newFixedThreadPool(2);try{var a=pool.submit(()->confirm(admin,booking,balance,"BANK-0001"));var b=pool.submit(()->confirm(admin,booking,balance,"BANK-0001"));status(a.get(),200);status(b.get(),200);}finally{pool.shutdownNow();}
            require(value("SELECT COUNT(*) FROM dbo.PaymentEntries WHERE booking_id="+booking).equals("2"),"Concurrent receipt duplicated");var preview=data(admin.get("/api/checkout/preview/"+booking));status(admin.write("POST","/api/checkout/"+booking,Map.of("expectedGrandTotal",preview.get("grandTotal"),"expectedStayRevision",preview.get("stayRevision"))),200);require(value("SELECT COUNT(*) FROM dbo.Payments WHERE booking_id="+booking).equals("1"),"Missing final invoice");require(value("SELECT SUM(amount) FROM dbo.PaymentEntries WHERE booking_id="+booking).startsWith(Long.toString(total)),"Settlement collected money again");
            pass("bank reference and exact received amount required; concurrent receipt applies once; checkout reuses funds without duplicate revenue");
            TIME.at("2031-01-15T10:00");facts(admin,2,2,"wifi");
            var voucher=GuestConfirmationHttpSqlServerIT.voucher("SAVE",5);
            status(admin.write("POST","/api/admin/vouchers",voucher),200);
            var choice=GuestConfirmationHttpSqlServerIT.choice(2);
            choice.put("voucherCode","SAVE");
            var priced=GuestQuoteHttpSqlServerIT.create(alice,choice);
            var held=GuestConfirmationHttpSqlServerIT.hold(alice,priced);
            require(GuestQuoteHttpSqlServerIT.money(held,"amountDue")==162000,"Unexpected voucher hold price");
            sql("UPDATE dbo.Vouchers SET discount_value=30,revision=revision+1 WHERE code='SAVE'");
            int heldId=GuestConfirmationHttpSqlServerIT.booking(held);var sim=simulationIntent(alice,heldId);var event=event(sim,"Succeeded");status(callback(event,"0".repeat(64)),403);var wrong=new LinkedHashMap<>(event);wrong.put("amount",1);status(callback(wrong),400);require(value("SELECT status FROM dbo.Bookings WHERE booking_id="+heldId).equals("PendingPayment"),"Bad callback confirmed booking");
            status(bob.write("POST","/api/simulator/bookings/"+heldId+"/intents/"+sim.get("intentId"),Map.of("outcome","Succeeded")),404);status(callback(event),200);status(callback(event),200);status(callback(event(sim,"Failed")),200);require(value("SELECT status FROM dbo.Bookings WHERE booking_id="+heldId).equals("Confirmed"),"Verified callback did not confirm effective hold");require(value("SELECT COUNT(*) FROM dbo.PaymentEntries WHERE booking_id="+heldId).equals("1"),"Replay duplicated money");
            require(GuestQuoteHttpSqlServerIT.money(sim,"amount")==162000,"Admin changes repriced the held order");
            require("Used".equals(value("SELECT state FROM dbo.VoucherRedemptions WHERE booking_id="+heldId)),"Voucher was not consumed");
            require("18000".equals(value("SELECT JSON_VALUE(document_snapshot,'$.discountAmount') FROM dbo.PaymentEntries WHERE booking_id="+heldId)),"Receipt lost voucher amount");
            var againChoice=GuestConfirmationHttpSqlServerIT.choice(6);
            againChoice.put("voucherCode","SAVE");
            facts(admin,6,2,"wifi");
            var overLimit=alice.write("POST","/api/guest/quotes",againChoice);
            status(overLimit,409);
            require("VOUCHER_ACCOUNT".equals(data(overLimit).get("code")),"Account quota bypassed");
            pass("simulator signature, exact amount and ownership enforced; success/replay/out-of-order failure preserve one receipt");
            facts(admin,5,2,"wifi");
            var partHold=GuestConfirmationHttpSqlServerIT.hold(alice,GuestQuoteHttpSqlServerIT.create(alice,GuestConfirmationHttpSqlServerIT.choice(5)));
            int partHoldId=GuestConfirmationHttpSqlServerIT.booking(partHold);
            String partPath="/api/guest/bookings/"+partHoldId;
            var unpaid=data(alice.get(partPath));
            require(Boolean.TRUE.equals(unpaid.get("canCancelHold"))&&unpaid.get("holdExpiresAt").toString().endsWith("+07:00"),"Missing unpaid hold actions or Vietnam expiry");
            var partialLedger=data(admin.get("/api/bookings/"+partHoldId+"/ledger"));
            var deposit=create(admin,partHoldId,true,Map.of("method","Cash","purpose","Deposit","amount",50000,"expectedTotal",partialLedger.get("total")),UUID.randomUUID().toString());
            status(deposit,200);status(confirm(admin,partHoldId,data(deposit),""),200);
            var partiallyPaid=data(alice.get(partPath));
            require("PendingPayment".equals(partiallyPaid.get("status"))&&Boolean.FALSE.equals(partiallyPaid.get("canCancelHold")),"Partial hold still advertised cancellation");
            var deny=alice.write("POST",partPath+"/cancel-hold",Map.of());status(deny,409);
            require("CANCELLATION_REVIEW_REQUIRED".equals(data(deny).get("code")),"Wrong paid hold conflict");
            held=GuestConfirmationHttpSqlServerIT.hold(bob,GuestQuoteHttpSqlServerIT.create(bob,againChoice));int lateId=GuestConfirmationHttpSqlServerIT.booking(held);sim=simulationIntent(bob,lateId);TIME.at("2031-01-15T10:16");status(callback(event(sim,"Succeeded")),200);require(value("SELECT status FROM dbo.Bookings WHERE booking_id="+lateId).equals("Expired"),"Late money revived expired room");summary=data(admin.get("/api/bookings/"+lateId+"/ledger"));require(((Number)summary.get("credit")).longValue()>0,"Late money disappeared instead of reconciliation credit");require(value("SELECT status FROM dbo.PaymentIntents WHERE intent_id='"+sim.get("intentId")+"'").equals("Review"),"Late money not flagged");
            require("Released".equals(value("SELECT state FROM dbo.VoucherRedemptions WHERE booking_id="+lateId)),"Late callback did not release hold");
            status(bob.write("POST","/api/guest/bookings/"+lateId+"/cancel-hold",Map.of()),409);pass("late verified money is recorded for reconciliation, cannot revive expired inventory or disappear through cancel-hold");
            String latePath="/api/bookings/"+lateId;
            var review=JSON.readTree(admin.get(latePath+"/ledger").body()).path("entries").get(0);
            require("Review".equals(review.path("intentStatus").asText()),"Ledger did not surface live review");
            var frozen=admin.get("/api/documents/entries/"+review.path("entryId").asInt()).body();
            var refund=BookingLifecycleHttpSqlServerIT.post(admin,latePath+"/refunds",Map.of("reason","Refund late receipt"));status(refund,200);
            status(admin.write("POST",latePath+"/refunds/"+data(refund).get("refundId")+"/resolve",Map.of("status","Refunded","method","Simulator","reason","Returned to guest")),200);
            status(admin.write("POST",latePath+"/reconcile",Map.of("reason","No remaining credit")),200);
            var reconciled=JSON.readTree(admin.get(latePath+"/ledger").body()).path("entries").get(1);
            require("Succeeded".equals(reconciled.path("intentStatus").asText())&&reconciled.path("document").path("reviewRequired").asBoolean(),"Live status must change without changing the captured document");
            require(frozen.equals(admin.get("/api/documents/entries/"+review.path("entryId").asInt()).body()),"Receipt changed after reconciliation");
            pass("owned hold exposes actual cancellation eligibility; reconciliation clears live flags while preserving the captured receipt");
            int other=book(admin,7,"11:00","12:00");summary=data(admin.get("/api/bookings/"+other+"/ledger"));created=create(admin,other,true,Map.of("method","ManualTransfer","purpose","Balance","expectedTotal",summary.get("total")),UUID.randomUUID().toString());status(created,200);status(confirm(admin,other,data(created),"BANK-0001"),409);require(value("SELECT COUNT(*) FROM dbo.PaymentEntries WHERE booking_id="+other).equals("0"),"Bank reference reused across bookings");
            try(var c=DBConnection.getConnection()){PaymentLedgerMigration.migrate(c);PaymentSimulatorMigration.migrate(c);}require(value("SELECT COUNT(*) FROM dbo.PaymentEntries WHERE booking_id="+booking).equals("2"),"Migration changed ledger");pass("external references are globally unique and migrations preserve receipts and legacy final invoices");
        }
        try(var _=GuestConfirmationHttpSqlServerIT.start(false)){Client admin=new Client();admin.login("admin");status(admin.write("POST","/api/simulator/bookings/1/intents/00000000-0000-0000-0000-000000000000",Map.of("outcome","Succeeded")),404);}pass("simulation endpoints are unavailable when simulation is disabled");
    }
}
