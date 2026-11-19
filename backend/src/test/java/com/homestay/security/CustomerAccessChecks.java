package com.homestay.security;

import com.homestay.db.DBConnection;
import java.net.http.HttpResponse;
import java.util.*;

/** Phase 1 negative HTTP checks, executed inside the SEC-01 disposable database. */
final class CustomerAccessChecks {
    @FunctionalInterface interface Sender {
        HttpResponse<String> send(String method,String path,Map<String,Object> body) throws Exception;
    }
    private static String snapshot() throws Exception {
        StringBuilder snapshot=new StringBuilder();
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()) {
            for(String table:List.of("Rooms","Customers","Bookings","Services","Booking_Services","Payments")) {
                try(var rows=statement.executeQuery("SELECT * FROM dbo."+table+" FOR JSON PATH")) {
                    while(rows.next())snapshot.append(rows.getString(1));
                }
            }
        }
        return snapshot.toString();
    }
    private static void denied(Sender client,String method,String path,Map<String,Object> body) throws Exception {
        var response=client.send(method,path,body);
        if(response.statusCode()!=403)throw new AssertionError(method+" "+path+" expected 403, got "+response.statusCode());
        if(!method.equals("HEAD") && path.startsWith("/api/") && !response.body().contains("\"code\":\"FORBIDDEN\""))
            throw new AssertionError("Request reached controller instead of role boundary: "+path);
        if(path.startsWith("/pages/") && !response.body().contains("explore.html"))
            throw new AssertionError("Old page has no clear recovery link: "+path);
    }
    static void verify(Sender client,int customer,int room,int booking,int service,int line,int payment) throws Exception {
        String before=snapshot();
        for(String path:List.of(
                "/api/rooms","/api/rooms/"+room,"/api/rooms?propertyId=1&search=SEC",
                "/api/customers","/api/customers?search=Test","/api/customers/"+customer,
                "/api/customers/"+customer+"/history","/api/customers/"+customer+"/bookings",
                "/api/bookings","/api/bookings?status=CheckedOut&propertyId=1&customerId="+customer,
                "/api/bookings/"+booking,"/api/bookings/"+booking+"/services",
                "/api/bookings/"+booking+"/extension-preview?checkoutAt=2031-01-15T15:00",
                "/api/checkout/preview/"+booking,"/api/payments","/api/payments/"+payment,
                "/api/payments?bookingId="+booking,"/api/statistics/overview","/api/statistics/revenue",
                "/api/statistics/yearly","/api/assistant/documents",
                "/api/bookings/export","/api/customers/export.csv","/api/payments/"+payment+"/invoice.pdf")) {
            denied(client,"GET",path,null);
            denied(client,"HEAD",path,null);
        }
        for(String page:List.of("bookings","customers","services","checkin","checkout","rooms","statistics","rag-documents"))
            denied(client,"GET","/pages/"+page+".html",null);
        denied(client,"GET","/pages/customers.html?workspace=admin",null);
        Map<String,Object> forged=Map.of("role","admin","userId",1,"ownerUserId",1,"paymentStatus","Đã thanh toán");
        for(var action:List.of(
                List.of("POST","/api/rooms"),List.of("PUT","/api/rooms/"+room),List.of("PUT","/api/rooms/"+room+"/status"),
                List.of("DELETE","/api/rooms/"+room),List.of("POST","/api/customers"),
                List.of("PUT","/api/customers/"+customer),List.of("DELETE","/api/customers/"+customer),
                List.of("POST","/api/services"),List.of("PUT","/api/services/"+service),List.of("DELETE","/api/services/"+service),
                List.of("POST","/api/bookings"),List.of("PUT","/api/bookings/"+booking+"/cancel"),List.of("POST","/api/bookings/"+booking+"/extend"),
                List.of("PUT","/api/checkin/"+booking),List.of("POST","/api/checkout/"+booking),
                List.of("POST","/api/bookings/"+booking+"/services"),List.of("DELETE","/api/bookings/services/"+line),
                List.of("PUT","/api/payments/"+payment),List.of("POST","/api/assistant/documents"),
                List.of("POST","/api/assistant/support/reply"))) denied(client,action.get(0),action.get(1),forged);
        if(!before.equals(snapshot()))throw new AssertionError("Denied customer requests changed operational data");
        for(String path:List.of("/api/services","/api/services/"+service,"/api/public/rooms","/api/auth/me","/pages/account.html"))
            if(client.send("GET",path,null).statusCode()!=200)throw new AssertionError("Allowed customer route blocked: "+path);
        var today=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        var available=client.send("GET","/api/bookings/available-rooms?checkin="+today.plusDays(10)+"&checkout="+today.plusDays(11),null);
        if(available.statusCode()!=200 || available.body().contains("customerId") || available.body().contains("cccd"))
            throw new AssertionError("Mochi availability route blocked or leaked guest identity");
    }
}
