package com.homestay.controller;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;
import static com.homestay.controller.PaymentLedgerHttpSqlServerIT.*;

final class BookingPlanAcceptance {
    private BookingPlanAcceptance() {}

    static void checks(Client admin,Client alice,Client bob) throws Exception {
        TIME.at("2031-01-20T09:00");
        facts(admin,9,3,"wifi");
        facts(admin,2,3,"wifi");
        sql("INSERT dbo.Services(service_name,unit_price) VALUES(N'Tiện ích cho ca quá hạn',50000)");
        var servicePolicy=GuestQuoteHttpSqlServerIT.servicePolicy();
        servicePolicy.put("propertyIds",List.of(1));
        status(admin.write("PUT","/api/services/1/guest-policy",Map.of("expectedRevision",0,"policy",servicePolicy)),200);
        var choice=new LinkedHashMap<String,Object>(Map.of("roomId",9,"billingUnit","Hour","guests",2,
            "checkinAt","2031-01-20T10:00+07:00","checkoutAt","2031-01-20T12:00+07:00",
            "services",List.of(Map.of("serviceId",1,"serviceAt","2031-01-20T10:30+07:00","quantity",1))));
        var quote=GuestQuoteHttpSqlServerIT.create(alice,choice);
        var currentPolicy=data(new Client().get("/api/public/rooms/booking-terms"));
        require(currentPolicy.equals(child(quote,"terms")),"Published and quoted terms differ");
        int online=GuestConfirmationHttpSqlServerIT.booking(GuestConfirmationHttpSqlServerIT.hold(alice,quote));
        status(callback(event(simulationIntent(alice,online),"Succeeded")),200);
        var guestPath="/api/guest/bookings/"+online;
        require(currentPolicy.equals(child(data(alice.get(guestPath)),"acceptedTerms")),"Accepted terms missing");
        status(bob.get(guestPath),404);
        status(BookingLifecycleHttpSqlServerIT.request(alice,online,Map.of("kind","Cancel","reason","Yêu cầu chờ xử lý")),200);
        String onlinePath="/api/bookings/"+online;
        var closure=new LinkedHashMap<>(OperationsTestSupport.checkinRevision(online));
        closure.put("reason","Đã liên hệ khách, khách không đến");
        var deskClosure=Map.of("expectedRevision",0,"reason","Đã liên hệ khách, khách không đến");
        TIME.at("2031-01-20T11:59:59");
        status(admin.write("POST",onlinePath+"/no-show",closure),409);
        require(boardContains(admin,"group=arrivals&q=BK"+online,online),"In-window arrival missing");
        var arrived=admin.write("POST","/api/bookings",Map.of("roomId",2,"customerId",1,"billingUnit","Hour","startMode","Now","durationMinutes",60));
        status(arrived,200);
        int lateArrival=((Number)data(arrived).get("bookingId")).intValue();
        OperationsTestSupport.inspectedGuest(lateArrival);
        TIME.at("2031-01-20T12:00");
        status(admin.write("PUT","/api/checkin/"+lateArrival,OperationsTestSupport.checkinRevision(lateArrival)),200);
        require(boardContains(admin,"group=departures&q=BK"+lateArrival,lateArrival),"Today's checkout is missing");
        require(boardContains(admin,"group=overdue&q=BK"+online,online),"Deadline boundary missing on board");
        status(admin.write("PUT","/api/checkin/"+online,closure),409);
        status(alice.write("POST",onlinePath+"/no-show",closure),403);
        status(admin.write("POST",onlinePath+"/no-show",Map.of("expectedRevision",0,"reason","Bản cũ")),409);

        Client secondStaff=new Client();
        secondStaff.login("admin");
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->admin.write("POST",onlinePath+"/no-show",closure));
            var b=pool.submit(()->secondStaff.write("POST",onlinePath+"/no-show",closure));
            var outcomes=List.of(a.get().statusCode(),b.get().statusCode());
            require(outcomes.containsAll(List.of(200,409)),"Competing no-show outcomes: "+outcomes);
        }
        var ledger=data(alice.get(guestPath+"/ledger"));
        require("NoShow".equals(ledger.get("bookingStatus")) && number(ledger,"credit")==50000
            && number(ledger,"total")==number(quote,"roomTotal"),"Wrong no-show fee or refund");
        require(!child(ledger,"noShow").containsKey("actorUserId"),"Guest ledger leaked staff identifier");
        require(child(data(admin.get(onlinePath+"/ledger")),"noShow").containsKey("actorUserId"),"Staff audit is missing");
        require(boardContains(admin,"group=finance&q=BK"+online,online),"Pending refund missing");
        require(calendarRefund(admin,online).equals("Pending"),"Calendar missed the pending refund");
        require(value("SELECT COUNT(*) FROM dbo.BookingNoShows WHERE booking_id="+online).equals("1")
            && value("SELECT COUNT(*) FROM dbo.PaymentRefundRequests WHERE booking_id="+online).equals("1"),"Duplicate no-show or refund");
        require("Cancelled".equals(value("SELECT status FROM dbo.GuestServiceRequests WHERE booking_id="+online))
            && "Rejected".equals(value("SELECT status FROM dbo.BookingChangeRequests WHERE booking_id="+online)),"Booking tasks were left open");
        status(admin.write("PUT","/api/checkin/"+online,OperationsTestSupport.checkinRevision(online)),409);
        var request=((List<?>)ledger.get("refunds")).getFirst();
        status(admin.write("POST",onlinePath+"/refunds/"+((Map<?,?>)request).get("refundId")+"/resolve",
            Map.of("status","Refunded","method","Simulator","reason","Hoàn giả lập")),200);
        require(calendarRefund(admin,online).equals("Refunded"),"Calendar missed the issued refund");
        require(!boardContains(admin,"group=finance&q=BK"+online,online)
            && boardContains(admin,"view=history&q=BK"+online,online),"Resolved no-show didn't move to history");
        pass("no-show shares the check-in cutoff, serializes with arrivals, keeps captured room charges, and queues a single auditable refund");

        TIME.at("2031-01-21T09:00");
        int unpaid=book(admin,9,"10:00","12:00","2031-01-21");
        var night=admin.write("POST","/api/bookings",Map.of("roomId",6,"customerId",1,"checkinDate","2031-01-21","checkoutDate","2031-01-22"));
        status(night,200);
        int deposit=((Number)data(night).get("bookingId")).intValue();
        String depositPath="/api/bookings/"+deposit;
        var summary=data(admin.get(depositPath+"/ledger"));
        var intent=create(admin,deposit,true,Map.of("amount",50000,"expectedTotal",summary.get("total"),"purpose","Deposit","method","Cash"),UUID.randomUUID().toString());
        status(intent,200);
        status(confirm(admin,deposit,data(intent),""),200);
        TIME.at("2031-01-21T12:00");
        status(admin.write("POST","/api/bookings/"+unpaid+"/no-show",deskClosure),200);
        require(number(data(admin.get("/api/bookings/"+unpaid+"/ledger")),"credit")==0,"Unpaid closure created a refund");
        TIME.at("2031-01-22T11:59:59");
        status(admin.write("POST",depositPath+"/no-show",deskClosure),409);
        TIME.at("2031-01-22T12:00");
        var closed=admin.write("POST",depositPath+"/no-show",deskClosure);
        status(closed,200);
        require(number(data(closed),"credit")==50000 && number(data(closed),"total")==0,"Deposit without a captured rule was withheld");
        pass("unpaid hourly and desk deposit/night cases close at the scheduled deadline without inventing legacy fees");

        sql("UPDATE dbo.GuestBookingReservations SET accepted_snapshot=JSON_MODIFY(accepted_snapshot,'$.terms',JSON_QUERY(N'{\"version\":\"quote-terms-v2-pay-now-20261116\",\"cancellation\":\"Điều kiện đã lưu từ bản cũ\"}')) WHERE booking_id="+online);
        var saved=child(data(alice.get(guestPath)),"acceptedTerms");
        require("quote-terms-v2-pay-now-20261116".equals(saved.get("version")) && !currentPolicy.equals(saved),"Old booking relabeled with current terms");
        var name=URLEncoder.encode("private_guest_name",StandardCharsets.UTF_8);
        require(boardContains(admin,"group=finance&q="+name,deposit),"Customer name search is not case-insensitive");
        pass("accepted old policy survives publication of a newer policy, and server work filters can search by guest name");
    }

    private static boolean boardContains(Client admin,String query,int booking) throws Exception {
        var response=admin.get("/api/operations?"+query);
        status(response,200);
        return ((List<?>)data(response).get("bookings")).stream().anyMatch(row->((Map<?,?>)row).get("bookingId").equals(booking));
    }

    private static String calendarRefund(Client admin,int booking) throws Exception {
        var response=admin.get("/api/bookings?status=NoShow");
        status(response,200);
        for(var item:JSON.readTree(response.body())) {
            if(item.get("bookingId").asInt()==booking) return item.path("refundStatus").asText();
        }
        throw new AssertionError("Closed booking is missing from the calendar");
    }

    private static int book(Client actor,int room,String start,String end,String date) throws Exception {
        var response=actor.write("POST","/api/bookings",Map.of("billingUnit","Hour","customerId",1,"roomId",room,
            "checkinAt",date+"T"+start,"checkoutAt",date+"T"+end));
        status(response,200);
        return ((Number)data(response).get("bookingId")).intValue();
    }

    private static long number(Map<String,Object> object,String key) {
        return ((Number)object.get(key)).longValue();
    }
}
