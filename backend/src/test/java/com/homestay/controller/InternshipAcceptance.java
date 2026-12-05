package com.homestay.controller;

import java.util.*;
import java.util.concurrent.Executors;
import java.net.URI;
import java.net.http.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;
import static com.homestay.controller.PaymentLedgerHttpSqlServerIT.*;

final class InternshipAcceptance {
    static void checks(Client admin, Client alice, Client bob) throws Exception {
        var choice=GuestConfirmationHttpSqlServerIT.choice(1);
        choice.put("checkinAt","2031-01-15T10:00+07:00");choice.put("checkoutAt","2031-01-15T12:00+07:00");
        int online=GuestConfirmationHttpSqlServerIT.booking(GuestConfirmationHttpSqlServerIT.hold(alice,GuestQuoteHttpSqlServerIT.create(alice,choice)));
        status(callback(event(simulationIntent(alice,online),"Succeeded")),200);
        String path="/api/bookings/"+online+"/arrival";
        status(admin.write("PUT","/api/checkin/"+online,com.homestay.controller.OperationsTestSupport.checkinRevision(online)),409);
        require(!Boolean.TRUE.equals(data(admin.get(path)).get("verified")),"Auto-verified new booking");
        int revision=((Number)data(admin.get(path)).get("revision")).intValue();
        status(admin.write("PUT","/api/checkin/"+online,null),400);
        var profile=Map.<String,Object>of("customerId",1,"guests",2,"expectedRevision",revision,"verified",true,"birthDate","1992-05-17");
        var invalidBirth=new LinkedHashMap<>(profile);invalidBirth.put("birthDate","2099-12-31");
        status(admin.write("POST",path,invalidBirth),400);
        status(alice.write("POST",path,profile),403);status(bob.get("/api/guest/bookings/"+online+"/room-options"),404);
        sql("INSERT dbo.Customers(full_name,cccd,phone) VALUES(N'Demo B','990000000002','0900000002')");
        var other=new LinkedHashMap<>(profile);other.put("customerId",2);
        Client secondStaff=new Client();secondStaff.login("admin");
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->admin.write("POST",path,profile));var b=pool.submit(()->secondStaff.write("POST",path,other));
            var statuses=List.of(a.get().statusCode(),b.get().statusCode());
            require(statuses.contains(200)&&statuses.contains(409),"Competing arrivals: "+statuses);
        }
        status(admin.write("PUT","/api/checkin/"+online,Map.of("expectedRevision",revision)),409);
        status(admin.write("PUT","/api/checkin/"+online,Map.of("expectedRevision",revision+1)),200);
        require(value("SELECT COUNT(*) FROM dbo.Bookings b JOIN dbo.BookingArrivalProfiles a ON a.booking_id=b.booking_id AND a.customer_id=b.customer_id WHERE b.booking_id="+online).equals("1"),"Lost inspected occupant");
        var arrival=data(admin.get(path));
        require(Boolean.TRUE.equals(arrival.get("verified")) && child(arrival,"verification").get("verifiedAt").toString().endsWith("Z"),
            "Missing historical verification after checkin");
        require("1992-05-17".equals(child(arrival,"verification").get("birthDate")),"Missing verified birth date");
        require("1992-05-17".equals(data(admin.get("/api/customers/"+arrival.get("customerId"))).get("birthDate")),"Missing birth date in occupant profile");
        var cancelCheckedIn=admin.write("PUT","/api/bookings/"+online+"/cancel",null);
        status(cancelCheckedIn,409);require("CHECKOUT_REQUIRED".equals(data(cancelCheckedIn).get("code")),"Checked-in cancellation must direct staff to checkout");
        var customers=data(admin.get("/api/customers/lookup?q=0900000002"));
        var matches=(List<?>)customers.get("customers");
        require(matches.size()==1 && ((Map<?,?>)matches.getFirst()).keySet().equals(Set.of("customerId","fullName","phone")),
            "Customer lookup returned unnecessary profile details");
        status(alice.get("/api/customers/lookup"),403);
        var walkIn=admin.write("POST","/api/customers",Map.of("fullName","Khách tại quầy","documentType","PASSPORT","cccd","P1234907","phone","0901397521","birthDate","1988-02-29"));
        status(walkIn,200);var walkInId=data(walkIn).get("customerId");
        require("1988-02-29".equals(data(admin.get("/api/customers/"+walkInId)).get("birthDate")),"New customer identity or birth date missing");
        var staleDesk=admin.write("POST","/api/bookings",Map.of("customerId",1,"roomId",8,"billingUnit","Hour",
            "checkinAt","2031-01-15T18:00","checkoutAt","2031-01-15T20:00","expectedRoomTotal",1));
        status(staleDesk,409);require("QUOTE_CHANGED".equals(data(staleDesk).get("code")),"Desk price change must be accepted before creating a booking");
        pass("online check-in requires an inspected occupant, blocks stale/concurrent revisions, and preserves ownership");
        String report="/api/statistics/cashflow?month=1&year=2031&propertyId=42";
        status(alice.get(report),403);status(admin.get(report),200);
        var before=data(admin.get(report));
        for(int[] scenario:new int[][]{{50000,20000},{0,0},{50000,0},{50000,50000},{140000,20000}}){
            int received=scenario[0],fee=scenario[1];
            int booking=book(admin,8,"18:00","20:00");
            String prefix="/api/bookings/"+booking;
            var summary=data(admin.get(prefix+"/ledger"));
            if(received>0){
                var intent=create(admin,booking,true,Map.of("amount",received,"expectedTotal",summary.get("total"),"purpose","Deposit","method","Cash"),UUID.randomUUID().toString());
                status(intent,200);status(confirm(admin,booking,data(intent),""),200);
            }
            var body=new LinkedHashMap<String,Object>(Map.of("expectedRevision",0,"expectedReceived",received,"fee",fee,"reason","Thỏa thuận với khách DEMO","accepted",true));
            String cancel=prefix+"/desk-cancellation", key=UUID.randomUUID().toString();
            status(sendDesk(alice,cancel,body,key),403);
            var invalid=new LinkedHashMap<>(body);invalid.put("fee",received+1);status(sendDesk(admin,cancel,invalid,key),400);
            invalid.put("fee",fee);invalid.put("expectedReceived",received+1);status(sendDesk(admin,cancel,invalid,key),409);
            try(var pool=Executors.newFixedThreadPool(2)){
                var a=pool.submit(()->sendDesk(admin,cancel,body,key));var b=pool.submit(()->sendDesk(secondStaff,cancel,body,key));
                status(a.get(),200);status(b.get(),200);require(data(a.get()).get("requestId").equals(data(b.get()).get("requestId")),"Duplicated consent");
            }
            require(value("SELECT status FROM dbo.Bookings WHERE booking_id="+booking).equals("Cancelled"),"Desk booking still open");
            int refund=received-fee;
            if(refund>0){
                require(value("SELECT amount FROM dbo.PaymentRefundRequests WHERE booking_id="+booking+" AND status='Pending'").equals(""+refund),"Wrong pending refund");
                String id=value("SELECT refund_id FROM dbo.PaymentRefundRequests WHERE booking_id="+booking);
                var settled=Map.of("status","Refunded","reason","Hoàn tiền DEMO","method","Cash");
                status(admin.write("POST",prefix+"/refunds/"+id+"/resolve",settled),200);status(admin.write("POST",prefix+"/refunds/"+id+"/resolve",settled),200);
            }
            require(((Number)data(admin.get(prefix+"/ledger")).get("netReceived")).longValue()==fee,"Refund mismatch");
            var after=data(admin.get(report));
            for(String field:List.of("received","refunded","net","fees")){
                long delta=Long.parseLong(after.get(field).toString())-Long.parseLong(before.get(field).toString());
                require(delta==switch(field){case "received"->received;case "refunded"->refund;default->fee;},"Cashflow "+field+" mismatch");
            }
            before=after;
        }
        pass("five desk-cancellation scenarios reconcile receipts, agreed fees, refunds and property cashflow; retry is idempotent");
    }
    static void boardPages(Client admin)throws Exception {
        sql("""
            WITH days AS (SELECT 0 AS n UNION ALL SELECT n+1 FROM days WHERE n<100)
            INSERT dbo.Bookings(customer_id,room_id,checkin_date,checkout_date,status,price_per_night,scheduled_start_at,scheduled_end_at)
            SELECT 1,6,DATEADD(day,n,'20310701'),DATEADD(day,n+1,'20310701'),'Confirmed',300000,
                   DATEADD(day,n,'20310701 14:00'),DATEADD(day,n+1,'20310701 12:00') FROM days OPTION(MAXRECURSION 101)
            """);
        var seen=new HashSet<Integer>();
        String path="/api/operations?propertyId=43&status=Confirmed";
        for(int offset=0;;offset+=15){
            var page=data(admin.get(path+"&bookingOffset="+offset));
            require(((Number)page.get("offset")).intValue()==0,"Booking pagination moved room page");
            var bookings=(List<?>)page.get("bookings");
            for(var booking:bookings) require(seen.add(((Number)((Map<?,?>)booking).get("bookingId")).intValue()),"Booking repeated across pages");
            if(!Boolean.TRUE.equals(page.get("bookingHasMore")))break;
            require(bookings.size()==15 && offset<150,"Invalid next page");
        }
        int last=Integer.parseInt(value("SELECT MAX(booking_id) FROM dbo.Bookings WHERE room_id=6"));
        require(seen.size()>=101 && seen.contains(last),"Missing bookings beyond the first 100");
        status(admin.get("/api/bookings/"+last+"/arrival"),200);
        require(((List<?>)data(admin.get(path+"&date=2031-07-01")).get("bookings")).size()==1,"Date filter mismatch");
        pass("101 consecutive reservations are reachable, with independent room pagination and a stay-date filter");

        String list="/api/bookings?propertyId=43&status=Confirmed";
        var first=admin.get(list+"&limit=20");status(first,200);
        var firstRows=JSON.readTree(first.body());
        require(firstRows.size()==20 && firstRows.get(0).get("bookingId").asInt()==last,"Unexpected first booking page");
        int cursor=firstRows.get(19).get("bookingId").asInt();
        var second=admin.get(list+"&limit=20&beforeId="+cursor);status(second,200);
        var secondRows=JSON.readTree(second.body());
        require(secondRows.size()==20 && secondRows.get(0).get("bookingId").asInt()<cursor,"Booking cursor repeated a record");
        int expected=secondRows.get(0).get("bookingId").asInt();
        var search=admin.get(list+"&q=BK"+expected);status(search,200);
        Set<Integer> found=new HashSet<>();
        for(var row:JSON.readTree(search.body()))found.add(row.get("bookingId").asInt());
        require(found.contains(expected),"Booking search missed records on later pages");
        var dated=admin.get(list+"&from=2031-07-01&to=2031-07-02");status(dated,200);
        require(JSON.readTree(dated.body()).size()==1,"Booking list returned rows outside the selected dates");
        status(admin.get(list+"&limit=201"),400);
        pass("booking list is bounded, cursor pages do not repeat records, and search and date filters work on the server");
    }
    static HttpResponse<String> sendDesk(Client client,String path,Map<String,Object> body,String key)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","application/json")
                .header("X-CSRF-TOKEN",client.token).header("Idempotency-Key",key)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
        return client.http.send(request,HttpResponse.BodyHandlers.ofString());
    }
}
