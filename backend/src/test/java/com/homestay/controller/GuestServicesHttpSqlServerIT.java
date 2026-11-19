package com.homestay.controller;

import com.homestay.db.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;

/** Real SQL, HTTP, CSRF and A/B accounts; all writes use a disposable local database. */
public final class GuestServicesHttpSqlServerIT {
    static String requests(int id){return "/api/guest/bookings/"+id+"/service-requests";}
    static Map<String,Object> item(int quantity,String at){return Map.of("serviceId",1,"quantity",quantity,"serviceAt",at+"+07:00");}
    static Map<String,Object> policy(){var value=GuestQuoteHttpSqlServerIT.servicePolicy();value.put("propertyIds",List.of(42));value.put("maxQuantity",10);value.put("opensAt","09:00");value.put("closesAt","18:00");return value;}
    static void save(Client admin,int version,Map<String,Object> policy)throws Exception{status(admin.write("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",version,"policy",policy)),200);}
    static Map<String,Object> serviceBody(int version,long price){var result=new LinkedHashMap<>(item(1,"2031-01-15T10:30"));result.put("expectedUnitPrice",price);result.put("expectedPolicyRevision",version);result.put("accepted",true);return result;}
    static HttpResponse<String> send(Client actor,int booking,Map<String,Object> body,String key)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(base+requests(booking))).timeout(Duration.ofSeconds(20)).header("Content-Type","application/json").header("X-CSRF-TOKEN",actor.token).header("Idempotency-Key",key).POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        return actor.http.send(request.build(),HttpResponse.BodyHandlers.ofString());
    }
    static HttpResponse<String> change(Client actor,int booking,int request,String state,int version,String reason,boolean admin)throws Exception{
        return actor.write("POST",(admin?"/api/bookings/"+booking+"/service-requests/":requests(booking)+"/")+request+(admin?"/status":"/cancel"),Map.of("status",state,"expectedRevision",version,"reason",reason));
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--child")){require(System.getenv("DB_NAME").matches("HomestayServicesTest_[a-f0-9]{32}"),"Unsafe child database");checks();return;}
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Local SQL required");String name="HomestayServicesTest_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()){
            boolean created=false;try{
                execute(statement,"CREATE DATABASE ["+name+"]");created=true;execute(statement,"USE ["+name+"]");String schema=Files.readString(Path.of("../database/schema.sql"));for(String batch:schema.substring(schema.indexOf("CREATE TABLE Users")).split("(?im)^\\s*GO\\s*$"))if(!batch.isBlank())execute(statement,batch);
                seed(connection);execute(statement,"INSERT dbo.Services(service_name,unit_price,status) VALUES(N'Service <script> fixture',50000,N'Hoạt động'),(N'Unconfigured service',40000,N'Hoạt động')");GuestServicesMigration.migrate(connection);GuestServicesMigration.migrate(connection);
                var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",System.getProperty("java.class.path"),GuestServicesHttpSqlServerIT.class.getName(),"--child");builder.environment().put("DB_NAME",name);builder.inheritIO();var process=builder.start();if(!process.waitFor(240,TimeUnit.SECONDS)){process.destroyForcibly().waitFor();throw new AssertionError("Service checks timed out");}require(process.exitValue()==0,"Service checks failed");
            }finally{if(created){execute(statement,"USE master");execute(statement,"ALTER DATABASE ["+name+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");execute(statement,"DROP DATABASE ["+name+"]");System.out.println("Disposed isolated guest service database.");}}
        }
    }
    @SuppressWarnings("unchecked") static void checks()throws Exception{
        try(var _=GuestConfirmationHttpSqlServerIT.start(true)){OperationsTestSupport.readyAll();
            Client admin=new Client(),alice=new Client(),bob=new Client(),anonymous=new Client();admin.login("admin");alice.login("alice");bob.login("bob");for(int room:List.of(1,2,6,7))facts(admin,room,2,"wifi");
            var empty=anonymous.get("/api/public/services?roomId=1");status(empty,200);require(JSON.readTree(empty.body()).isEmpty(),"Unconfigured services were guessed and published");
            status(alice.write("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",0,"policy",policy())),403);status(alice.get("/api/services/1/guest-policy"),403);status(admin.send("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",0,"policy",policy()),false),403);
            var bad=policy();bad.put("weekdays",List.of(1,1));status(admin.write("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",0,"policy",bad)),400);
            bad=policy();bad.put("propertyIds",List.of(99999));status(admin.write("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",0,"policy",bad)),400);
            save(admin,0,policy());status(admin.write("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",0,"policy",policy())),409);
            var published=anonymous.get("/api/public/services?roomId=1");status(published,200);require(JSON.readTree(published.body()).size()==1,"Public catalog missing configured active service");require(JSON.readTree(anonymous.get("/api/public/services?roomId=6").body()).isEmpty(),"Catalog leaked outside configured property");
            pass("catalog starts unpublished, policy edits require admin/CSRF, validate properties and versions, and public cards respect property scope");
            var choice=GuestConfirmationHttpSqlServerIT.choice(1);choice.put("services",List.of(item(2,"2031-01-15T13:00")));var quote=GuestQuoteHttpSqlServerIT.create(alice,choice);require(GuestQuoteHttpSqlServerIT.money(quote,"serviceTotal")==100000,"Service quote does not use server price");
            for(var item:List.of(item(11,"2031-01-15T13:00"),item(1,"2031-01-15T15:00"),item(1,"2031-01-15T08:00"))){var invalid=new LinkedHashMap<>(choice);invalid.put("services",List.of(item));status(alice.write("POST","/api/guest/quotes",invalid),400);}
            var p=policy();p.put("weekdays",List.of(1));save(admin,1,p);status(GuestQuoteHttpSqlServerIT.review(alice,quote),409);
            p=policy();p.put("unit","guest");save(admin,2,p);var wrong=new LinkedHashMap<>(choice);wrong.put("services",List.of(item(1,"2031-01-15T13:00")));status(alice.write("POST","/api/guest/quotes",wrong),400);GuestQuoteHttpSqlServerIT.create(alice,choice);
            p=policy();p.put("unit","night");save(admin,3,p);status(alice.write("POST","/api/guest/quotes",choice),400);
            var nights=Map.<String,Object>of("roomId",7,"billingUnit","Night","guests",2,"checkinDate","2031-01-16","checkoutDate","2031-01-18","services",List.of(item(2,"2031-01-16T17:00")));var nightly=GuestQuoteHttpSqlServerIT.create(alice,nights);require(GuestQuoteHttpSqlServerIT.money(nightly,"serviceTotal")==100000,"Per-night billing wrong");
            save(admin,4,policy());pass("quote quantities, half-open stay times, weekdays, property scope and per-guest/per-night units are server validated");
            var prebook=GuestQuoteHttpSqlServerIT.create(alice,choice);var held=GuestConfirmationHttpSqlServerIT.hold(alice,prebook);int heldId=GuestConfirmationHttpSqlServerIT.booking(held);var preRequests=data(alice.get(requests(heldId)));var pre=(Map<String,Object>)((List<?>)preRequests.get("requests")).getFirst();int preId=((Number)pre.get("requestId")).intValue();require(pre.get("status").equals("Requested"),"Prebook required service was treated as supplied");require(value("SELECT COUNT(*) FROM dbo.Booking_Services").equals("0"),"Prebooking manufactured a charge");status(change(admin,heldId,preId,"Accepted",1,"Not paid",true),409);status(bob.get(requests(heldId)),404);status(alice.write("POST","/api/guest/bookings/"+heldId+"/cancel-hold",Map.of()),200);
            pass("accepted quote creates private service requests atomically, without fulfilled charges or operations on an unpaid booking");
            var created=admin.write("POST","/api/bookings",Map.of("customerId",1,"bookerUserId",2,"roomId",2,"billingUnit","Hour","checkinAt","2031-01-15T10:00","checkoutAt","2031-01-15T12:00"));status(created,200);int booking=((Number)data(created).get("bookingId")).intValue();com.homestay.controller.OperationsTestSupport.inspectedGuest(booking);status(admin.write("PUT","/api/checkin/"+booking,com.homestay.controller.OperationsTestSupport.checkinRevision(booking)),200);
            var body=serviceBody(5,50000);String key=UUID.randomUUID().toString();status(alice.send("POST",requests(booking),body,false),403);var forged=new LinkedHashMap<>(body);forged.put("grandTotal",1);status(send(alice,booking,forged,key),400);
            var response=send(alice,booking,body,key);status(response,200);int request=((Number)data(response).get("requestId")).intValue();status(bob.get(requests(booking)),404);status(send(bob,booking,body,UUID.randomUUID().toString()),404);status(change(bob,booking,request,"Cancelled",1,"Forged owner",false),404);status(change(alice,booking,request,"Fulfilled",1,"Forged fulfillment",true),403);
            var openCheckout=admin.write("POST","/api/checkout/"+booking,Map.of());status(openCheckout,409);require(data(openCheckout).get("code").equals("SERVICE_REQUESTS_OPEN"),"Checkout abandoned pending service requests");require(value("SELECT COUNT(*) FROM dbo.Payments").equals("0"),"Unresolved requests caused a payment");
            var pendingPreview=JSON.readTree(admin.get("/api/checkout/preview/"+booking).body());
            require(pendingPreview.path("serviceTotal").asInt(-1)==0&&pendingPreview.path("ledger").path("pendingServiceTotal").asInt()==50000,"Pending service money entered the supplied invoice");
            sql("UPDATE dbo.Services SET unit_price=60000 WHERE service_id=1");status(send(alice,booking,body,key),200);var different=new LinkedHashMap<>(body);different.put("quantity",2);status(send(alice,booking,different,key),409);status(send(alice,booking,body,UUID.randomUUID().toString()),409);
            require(value("SELECT COUNT(*) FROM dbo.GuestServiceRequests WHERE booking_id="+booking).equals("1"),"Retry or price mismatch created another request");pass("in-stay ownership, CSRF, input allowlist, accepted-price checks and durable idempotency prevent forged or duplicate requests");
            status(change(admin,booking,request,"Fulfilled",1,"Not accepted",true),409);status(change(admin,booking,request,"Accepted",1,"Cơ sở nhận phục vụ",true),200);status(change(admin,booking,request,"Fulfilled",2,"Too early",true),400);TIME.at("2031-01-15T10:30");
            var pool=Executors.newFixedThreadPool(2);try{var a=pool.submit(()->change(admin,booking,request,"Fulfilled",2,"Đã cung cấp",true));var b=pool.submit(()->change(admin,booking,request,"Fulfilled",2,"Đã cung cấp",true));status(a.get(),200);status(b.get(),200);}finally{pool.shutdownNow();}
            require(value("SELECT COUNT(*) FROM dbo.Booking_Services WHERE booking_id="+booking).equals("1"),"Concurrent fulfillment charged twice");var invoice=data(admin.get("/api/checkout/preview/"+booking));require(((Number)invoice.get("serviceTotal")).longValue()==50000,"Fulfillment used changed catalog price");
            require(JSON.valueToTree(invoice).path("services").get(0).path("guestServiceRequestId").asInt()==request,"Checkout preview did not point to the original guest request");
            int line=Integer.parseInt(value("SELECT id FROM dbo.Booking_Services WHERE booking_id="+booking));status(admin.write("DELETE","/api/bookings/services/"+line,null),409);status(change(alice,booking,request,"Cancelled",3,"Cannot erase fulfilled",false),409);status(change(admin,booking,request,"Voided",3,"",true),400);status(change(admin,booking,request,"Voided",3,"Điều chỉnh do ghi nhận nhầm",true),200);status(change(admin,booking,request,"Voided",3,"Retry",true),200);
            require(((Number)data(admin.get("/api/checkout/preview/"+booking)).get("serviceTotal")).longValue()==0,"Void still billed");require(value("SELECT COUNT(*) FROM dbo.Booking_Services WHERE id="+line).equals("1"),"Void erased historical line");require(value("SELECT COUNT(*) FROM dbo.GuestServiceRequestEvents WHERE request_id="+request).equals("4"),"Missing audit or duplicate transitions");
            try(var connection=DBConnection.getConnection()){GuestServicesMigration.migrate(connection);GuestServicesMigration.migrate(connection);}require(value("SELECT unit_price_snapshot FROM dbo.Booking_Services WHERE id="+line).startsWith("50000"),"Migration changed captured service price");
            pass("concurrent fulfillment charges once at accepted price; reasoned void preserves original line/audit and legacy delete cannot bypass history");
            sql("UPDATE dbo.Services SET status=N'Ngừng' WHERE service_id=1");status(send(alice,booking,body,key),200);body=serviceBody(5,60000);body.put("serviceAt","2031-01-15T10:40+07:00");status(send(alice,booking,body,UUID.randomUUID().toString()),409);require(JSON.readTree(anonymous.get("/api/public/services?roomId=2").body()).isEmpty(),"Stopped service still public");
            sql("UPDATE dbo.Services SET status=N'Hoạt động' WHERE service_id=1");p=policy();p.put("unit","guest");save(admin,5,p);var guestBody=serviceBody(6,60000);guestBody.put("serviceAt","2031-01-15T10:40+07:00");status(send(alice,booking,guestBody,UUID.randomUUID().toString()),400);
            p=policy();p.put("requiresConfirmation",false);save(admin,6,p);var automatic=serviceBody(7,60000);automatic.put("serviceAt","2031-01-15T10:40+07:00");var accepted=send(alice,booking,automatic,UUID.randomUUID().toString());status(accepted,200);int automaticId=((Number)data(accepted).get("requestId")).intValue();require(value("SELECT status FROM dbo.GuestServiceRequests WHERE request_id="+automaticId).equals("Accepted"),"Automatic acceptance missing");require(value("SELECT COUNT(*) FROM dbo.Booking_Services WHERE booking_id="+booking).equals("1"),"Automatic acceptance manufactured fulfillment");status(change(alice,booking,automaticId,"Cancelled",1,"Không còn nhu cầu",false),200);
            var finalPreview=data(admin.get("/api/checkout/preview/"+booking));PaymentLedgerHttpSqlServerIT.collect(admin,booking);status(admin.write("POST","/api/checkout/"+booking,Map.of("expectedGrandTotal",finalPreview.get("grandTotal"),"expectedStayRevision",finalPreview.get("stayRevision"))),200);
            status(send(alice,booking,automatic,UUID.randomUUID().toString()),409);status(change(admin,booking,request,"Voided",4,"Already voided replay",true),200);
            pass("stopped services reject new requests while replay survives; unknown guest counts are not guessed; checkout requires resolved requests and closed stays cannot add services");
            System.out.println("Passed "+passed+" guest service groups.");
        }
    }
}
