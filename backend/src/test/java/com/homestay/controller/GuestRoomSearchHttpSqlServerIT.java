package com.homestay.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.HomestayApplication;
import com.homestay.db.*;
import com.homestay.security.PasswordHashing;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.lang.NonNull;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Public HTTP reads and verified metadata writes against real, disposable SQL Server. */
public final class GuestRoomSearchHttpSqlServerIT {
    static final ObjectMapper JSON=new ObjectMapper();
    static final String PASSWORD="RoomSearchTest@123";
    static final class Time extends Clock {
        final AtomicReference<Instant> value=new AtomicReference<>();Time(){at("2031-01-15T10:00");}
        void at(String local){value.set(HourlyStay.parse(local).atZone(RoomSchedule.ZONE).toInstant());}
        public ZoneId getZone(){return RoomSchedule.ZONE;}public Clock withZone(ZoneId zone){return Clock.fixed(instant(),zone);}public Instant instant(){return value.get();}
    }
    static String base;static int passed;@NonNull static final Time TIME=new Time();
    static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    static void pass(String message){passed++;System.out.println("PASS "+message);}
    static void execute(Statement statement,String sql)throws SQLException {
        boolean rows=statement.execute(sql);while(rows||statement.getUpdateCount()!=-1){if(rows)try(var result=statement.getResultSet()){while(result.next()){}}rows=statement.getMoreResults();}
    }
    static void sql(String sql)throws Exception{try(var c=DBConnection.getConnection();var s=c.createStatement()){execute(s,sql);}}
    static String value(String sql)throws Exception{try(var c=DBConnection.getConnection();var s=c.createStatement();var r=s.executeQuery(sql)){require(r.next(),"Missing SQL result");return r.getString(1);}}
    static void status(HttpResponse<String> response,int expected){require(response.statusCode()==expected,"Expected "+expected+" got "+response.statusCode()+": "+response.body());}
    @SuppressWarnings("unchecked") static Map<String,Object> data(HttpResponse<String> response)throws Exception{return JSON.readValue(response.body(),Map.class);}
    @SuppressWarnings("unchecked") static List<Map<String,Object>> rooms(HttpResponse<String> response)throws Exception{status(response,200);return (List<Map<String,Object>>)data(response).get("rooms");}
    @SuppressWarnings("unchecked") static Map<String,Object> child(Map<String,Object> object,String key){return (Map<String,Object>)object.get(key);}
    static List<Integer> ids(List<Map<String,Object>> rooms){return rooms.stream().map(r->((Number)r.get("roomId")).intValue()).toList();}
    static final class Client {
        final HttpClient http=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).followRedirects(HttpClient.Redirect.NEVER).build();String token;
        HttpResponse<String> send(String method,String path,Object body,boolean csrf)throws Exception {
            var request=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(20));if(csrf)request.header("X-CSRF-TOKEN",token);if(body!=null)request.header("Content-Type","application/json");
            return http.send(request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
        }
        HttpResponse<String> get(String path)throws Exception{return send("GET",path,null,false);}
        HttpResponse<String> write(String method,String path,Object body)throws Exception{return send(method,path,body,true);}
        HttpResponse<String> writeKey(String path,Object body,String key)throws Exception {
            var request=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(20))
                    .header("X-CSRF-TOKEN",token).header("Content-Type","application/json").header("Idempotency-Key",key)
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            return http.send(request,HttpResponse.BodyHandlers.ofString());
        }
        void csrf()throws Exception{var response=get("/api/auth/csrf");status(response,200);token=(String)data(response).get("token");}
        void login(String name)throws Exception{login(name,PASSWORD);}
        void login(String name,String password)throws Exception{csrf();status(write("POST","/api/auth/login",Map.of("username",name,"password",password)),200);csrf();}
    }
    public static void main(String[] args)throws Exception {
        if(args.length==1&&"--child".equals(args[0])){require(System.getenv("DB_NAME").matches("HomestayRoomSearchTest_[a-f0-9]{32}"),"Unsafe child DB");checks();return;}
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Local SQL Server required");
        String name="HomestayRoomSearchTest_"+UUID.randomUUID().toString().replace("-","");
        try(var c=DBConnection.getConnection();var s=c.createStatement()) {
            boolean created=false;
            try {
                execute(s,"CREATE DATABASE ["+name+"]");created=true;execute(s,"USE ["+name+"]");
                String schema=Files.readString(Path.of("../database/schema.sql"));
                for(String batch:schema.substring(schema.indexOf("CREATE TABLE Users")).split("(?im)^\\s*GO\\s*$"))if(!batch.isBlank())execute(s,batch);
                seed(c);
                var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString(),"-cp",System.getProperty("java.class.path"),GuestRoomSearchHttpSqlServerIT.class.getName(),"--child");
                process.environment().put("DB_NAME",name);process.inheritIO();var child=process.start();
                if(!child.waitFor(240,TimeUnit.SECONDS)){child.destroyForcibly().waitFor();throw new AssertionError("Search tests timed out");}
                require(child.exitValue()==0,"Public search tests failed");
            }finally{if(created){if(!c.getAutoCommit()){c.rollback();c.setAutoCommit(true);}execute(s,"USE master");execute(s,"ALTER DATABASE ["+name+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");execute(s,"DROP DATABASE ["+name+"]");System.out.println("Disposed isolated public room search database.");}}
        }
    }
    static void seed(Connection c)throws Exception {
        try(var s=c.createStatement()) {
            execute(s,"INSERT dbo.Properties(property_id,property_name,address,night_checkin_time,night_checkout_time) VALUES(42,N'Test North',N'Public North address','17:00','11:00'),(43,N'Test South',N'Public South address','14:00','12:00'); INSERT dbo.Customers(full_name,cccd,phone) VALUES(N'PRIVATE_GUEST_NAME','990123456789','0909999999'); INSERT dbo.Rooms(room_code,property_id,room_name,room_type,price,hourly_price,status) VALUES('GS-A',42,N'Available A','Double',400000,80000,N'Trống'),('GS-B',42,N'Illustration suggestion','Double',450000,90000,N'Trống'),('GS-C',42,N'Confirmed family','Family',500000,NULL,N'Trống'),('GS-M',42,N'Maintenance','Single',300000,70000,N'Bảo trì'),('GS-U',42,N'Family for 8 without verified capacity','Family',350000,70000,N'Trống'),('GS-SOUTH',43,N'South room','Single',300000,70000,N'Trống'),('GS-CLEAN',42,N'Cleaning test','Single',300000,70000,N'Trống'),('GS-LATE',42,N'Overdue test','Single',300000,70000,N'Trống'),('Room 103',1,N'Poster studio','Family',400000,80000,N'Trống')");
        }
        try(var p=c.prepareStatement("INSERT dbo.Users(username,password,full_name,role) VALUES(?,?,?,?)")){
            for(String user:List.of("admin","alice","bob")){p.setString(1,user);p.setString(2,PasswordHashing.encoder().encode(PASSWORD));p.setString(3,user);p.setString(4,"admin".equals(user)?"admin":"customer");p.executeUpdate();}
        }
    }
    static String hour(String start,String end,String extra){return "/api/public/rooms/search?propertyId=42&billingUnit=Hour&checkinAt="+URLEncoder.encode("2031-01-15T"+start+"+07:00",java.nio.charset.StandardCharsets.UTF_8)+"&checkoutAt="+URLEncoder.encode("2031-01-15T"+end+"+07:00",java.nio.charset.StandardCharsets.UTF_8)+extra;}
    static String availability(int id,String start,String end,String extra){return hour(start,end,extra).replace("/api/public/rooms/search","/api/public/rooms/"+id+"/availability");}
    static Map<String,Object> facts(Client admin,int id,int guests,String...amenities)throws Exception{
        int revision=((Number)data(admin.get("/api/rooms/"+id+"/guest-details")).get("revision")).intValue();
        var result=admin.write("PUT","/api/rooms/"+id+"/guest-details",Map.of("verified",true,"maxGuests",guests,"bedCount",1,"bedType","Verified test bed","amenities",List.of(amenities),"expectedRevision",revision));status(result,200);return data(result);
    }
    static int book(Client admin,int room,String start,String end)throws Exception {
        var response=admin.write("POST","/api/bookings",Map.of("billingUnit","Hour","customerId",1,"roomId",room,"checkinAt","2031-01-15T"+start,"checkoutAt","2031-01-15T"+end,"note","PRIVATE_OPERATIONAL_NOTE"));status(response,200);return ((Number)data(response).get("bookingId")).intValue();
    }
    static void checks()throws Exception {
        var app=new SpringApplication(HomestayApplication.class);app.addInitializers(c->c.getBeanFactory().registerSingleton("searchTestClock",TIME));
        try(var context=(ServletWebServerApplicationContext)app.run("--server.port=0","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=ERROR","--server.servlet.session.cookie.secure=false",
                "--homestay.payment.vnpay-enabled=true","--homestay.payment.vnpay-merchant=FIXTURE1",
                "--homestay.payment.vnpay-secret=fixture-only-vnpay-key","--APP_PUBLIC_URL=https://example.test","--homestay.reminder.email-enabled=false")) {
            base="http://127.0.0.1:"+context.getWebServer().getPort();OperationsTestSupport.readyAll();Client anonymous=new Client(),admin=new Client(),alice=new Client(),bob=new Client();admin.login("admin");alice.login("alice");bob.login("bob");
            facts(admin,1,2,"wifi","air_conditioning","kitchen");facts(admin,3,4,"wifi","bathtub");facts(admin,4,2,"wifi");facts(admin,6,1,"wifi");facts(admin,7,1,"wifi");facts(admin,8,1,"wifi");
            sql("UPDATE dbo.Rooms SET guest_details=N'{\"maxGuests\":null,\"suggestedGuests\":2,\"bedCount\":1,\"bedType\":\"Double in illustration\",\"amenities\":[\"wifi\",\"balcony\"],\"evidenceNote\":\"Illustration, not verified\"}',guest_details_source='image' WHERE room_id=2; UPDATE dbo.Rooms SET hourly_package_2=250000,hourly_package_4=350000,hourly_package_8=550000 WHERE room_id=1");
            book(admin,1,"10:00","12:00");
            String query=hour("10:00","12:00","&guests=2&includeSuggestions=true");
            var found=anonymous.get(query);require(ids(rooms(found)).equals(List.of(2)),"Search returned unavailable/maintenance/unconfirmed capacity rooms");
            Map<String,Object> suggested=rooms(found).get(0);require(!Boolean.TRUE.equals(child(suggested,"facts").get("verified"))&&child(suggested,"facts").get("maxGuests")==null,"Illustration presented as verified capacity");
            require("suggested".equals(child(suggested,"availability").get("capacityBasis")),"Missing provisional label");
            require(rooms(anonymous.get(hour("10:00","12:00","&guests=2"))).isEmpty(),"Strict capacity filter accepted suggestions");
            require(rooms(anonymous.get(hour("10:00","12:00","&guests=8&includeSuggestions=true"))).isEmpty(),"Capacity inferred from Family or room name");
            status(anonymous.send("HEAD",query,null,false),200);
            for(String secret:List.of("PRIVATE_GUEST_NAME","PRIVATE_OPERATIONAL_NOTE","990123456789","0909999999","bookingId","customerId","checked_in_by","password"))require(!found.body().contains(secret),"Public data leaked "+secret);
            pass("anonymous read-only hour search hides private data and distinguishes image suggestions from confirmed capacity");

            var tooSoon=data(anonymous.get(availability(1,"12:59:59","14:00","&guests=2")));require(!Boolean.TRUE.equals(child(child(tooSoon,"room"),"availability").get("available")),"60-minute buffer ignored");
            var adjacent=data(anonymous.get(availability(1,"13:00","14:00","&guests=2")));require(Boolean.TRUE.equals(child(child(adjacent,"room"),"availability").get("available")),"Exact buffer boundary blocked");
            require(((Number)child(adjacent,"room").get("estimatedRoomTotal")).longValue()==250000,"Server package estimate incorrect");
            require(ids(rooms(anonymous.get(hour("13:00","14:00","&guests=2&roomCode=GS-A")))).equals(List.of(1)),"Exact room code did not match");
            require(rooms(anonymous.get(hour("13:00","14:00","&guests=2&roomCode=GS"))).isEmpty(),"Exact room code accepted a prefix");
            var utc=anonymous.get("/api/public/rooms/search?propertyId=42&billingUnit=Hour&checkinAt=2031-01-15T06:00Z&checkoutAt=2031-01-15T07:00Z&guests=2");
            require(ids(rooms(utc)).equals(List.of(1)),"UTC selection differs from Vietnam time");
            pass("hour availability shares booking buffer rules, accepts offsets and computes server package prices");

            String nearby=hour("12:30","13:30","&guests=2&maxTotal=300000").replace("/search?","/alternatives?");
            var alternativesResponse=anonymous.get(nearby);status(alternativesResponse,200);
            var alternatives=(List<?>)data(alternativesResponse).get("alternatives");
            require(!alternatives.isEmpty()&&alternatives.size()<=3,"Missing bounded alternatives after an occupied window");
            var nearest=(Map<?,?>)alternatives.getFirst();var optionRoom=(Map<?,?>)nearest.get("room");
            require(Integer.valueOf(30).equals(nearest.get("shiftMinutes"))&&Integer.valueOf(1).equals(optionRoom.get("roomId")),"Nearest capacity-verified room was not chosen");
            require(((Number)optionRoom.get("estimatedRoomTotal")).longValue()==250000,"Alternative price disagrees with scheduled cost");
            require(((Map<?,?>)nearest.get("filters")).get("propertyId").equals("42"),"Alternative lost selected property");
            require(!alternativesResponse.body().contains("PRIVATE_GUEST_NAME"),"Alternative response contains private data");
            require(((List<?>)data(anonymous.get(nearby.replace("maxTotal=300000","maxTotal=1000"))).get("alternatives")).isEmpty(),"Alternative exceeded budget");
            String sameSlot=hour("13:00","14:00","&guests=1&type=Single&rebookRoomId=7&includeSuggestions=true").replace("/search?","/alternatives?");
            var options=JSON.readTree(anonymous.get(sameSlot).body()).path("alternatives");
            var exact=options.path(0);
            require(exact.path("shiftMinutes").asInt(-1)==0 && exact.at("/room/roomId").asInt()==8,
                "Expected another verified single at the same property and time");
            require(exact.at("/filters/guests").asText().equals("1") && exact.at("/filters/includeSuggestions").asText().equals("false")
                && exact.at("/room/estimatedRoomTotal").asInt()==70000 && options.size()<=3,"Unexpected alternative price, filters or count");
            status(anonymous.get(sameSlot.replace("rebookRoomId=7","rebookRoomId=0")),400);
            status(anonymous.get(sameSlot.replace("guests=1&","")),400);
            status(anonymous.send("POST","/api/assistant/public-chat",Map.of("message","Tìm phòng"),false),403);
            status(anonymous.get("/api/assistant/support"),401);
            pass("nearby options respect cleaning buffers, verified capacity, exact price and budget");

            String night="/api/public/rooms/search?propertyId=42&billingUnit=Night&checkinDate=2031-01-15&checkoutDate=2031-01-16&guests=4";
            var family=rooms(anonymous.get(night));require(ids(family).equals(List.of(3)),"Night/property/capacity selection wrong");
            require("2031-01-15T17:00+07:00".equals(child(family.get(0),"selection").get("scheduledStartAt")),"Property check-in policy ignored");
            require("2031-01-16T11:00+07:00".equals(child(family.get(0),"selection").get("scheduledEndAt")),"Property check-out policy ignored");
            require(((Number)family.get(0).get("estimatedRoomTotal")).longValue()==500000,"Night quote wrong");
            require(rooms(anonymous.get(night.replace("propertyId=42","propertyId=43"))).isEmpty(),"Property boundary bypassed");
            require(rooms(anonymous.get(hour("13:00","14:00","&amenities=wifi,kitchen&guests=2"))).size()==1,"Confirmed amenity filter failed");
            require(rooms(anonymous.get(hour("13:00","14:00","&amenities=balcony&includeSuggestions=false"))).isEmpty(),"Unverified amenity accepted without opt-in");
            require(ids(rooms(anonymous.get(hour("13:00","14:00","&amenities=balcony&includeSuggestions=true")))).equals(List.of(2)),"Illustrative amenity opt-in failed");
            require(rooms(anonymous.get(night+"&maxTotal=499999")).isEmpty(),"Total-stay budget ignored");
            pass("night search respects each property schedule, guest count, amenity provenance and total-stay budget");

            var summaryResponse = anonymous.get("/api/public/rooms/summary");
            var cardsResponse = anonymous.get("/api/public/rooms?view=cards");
            var catalogResponse = anonymous.get("/api/public/rooms");
            status(summaryResponse, 200); status(cardsResponse, 200); status(catalogResponse, 200);
            var summary = data(summaryResponse);
            var cards = JSON.readTree(cardsResponse.body());
            var catalog = JSON.readTree(catalogResponse.body());
            Set<String> expectedTypes = new HashSet<>();
            Set<Integer> expectedProperties = new HashSet<>();
            require(cards.size() == catalog.size() && !cards.isEmpty(), "Incomplete card catalog");
            for (int i = 0; i < cards.size(); i++) {
                var full = catalog.get(i);
                var card = cards.get(i);
                expectedTypes.add(full.get("roomType").asText());
                expectedProperties.add(full.get("propertyId").asInt());
                require(!card.has("photos") && !card.has("stayPolicy"), "Card returned detail payload");
                for (String key : List.of("roomId","price","hourlyPackages","nightlyPricing","propertyAddress")) {
                    require(full.get(key).equals(card.get(key)), "Card differs from catalog for " + key);
                }
            }
            require(((Number)summary.get("roomCount")).intValue() == cards.size(), "Summary room count differs");
            require(((Number)summary.get("propertyCount")).intValue() == expectedProperties.size(), "Summary property count differs");
            require(expectedTypes.equals(new HashSet<>((List<?>) summary.get("roomTypes"))), "Summary room types differ");
            pass("compact catalog and anonymous summary agree with the full public inventory");

            var maintenance=anonymous.get("/api/public/rooms/4");status(maintenance,200);require(Boolean.FALSE.equals(data(maintenance).get("acceptingGuests")),"Maintenance detail has no explanation state");
            var hidden=data(anonymous.get(availability(4,"13:00","14:00","")));require("MAINTENANCE".equals(child(child(hidden,"room"),"availability").get("reasonCode")),"Maintenance reason not returned");
            var noRate=data(anonymous.get(availability(3,"13:00","14:00","")));require("NO_HOURLY_RATE".equals(child(child(noRate,"room"),"availability").get("reasonCode")),"Missing hourly price not explained");
            status(anonymous.get("/api/public/rooms/2147483647"),404);
            pass("maintenance and missing hourly prices are explicit while unknown IDs stay 404");

            var poster=data(anonymous.get("/api/public/rooms/9"));var posterFacts=child(poster,"facts");
            require("image".equals(posterFacts.get("source"))&&((Number)posterFacts.get("suggestedGuests")).intValue()==4&&posterFacts.get("maxGuests")==null&&posterFacts.get("bedCount")==null,"Poster group size fabricated bed count or verified occupancy");
            require(!((List<?>)poster.get("photos")).isEmpty(),"Approved gallery metadata missing");
            require(((List<?>)data(anonymous.get("/api/public/rooms/5")).get("photos")).isEmpty(),"Unknown room borrowed a photo");
            String demoSearch=hour("13:00","14:00","&guests=4&includeSuggestions=false").replace("propertyId=42","propertyId=1");
            var demoRooms=rooms(anonymous.get(demoSearch));
            require(ids(demoRooms).equals(List.of(9))&&"demo".equals(child(demoRooms.get(0),"availability").get("capacityBasis")),"Demo capacity missing");
            require(rooms(anonymous.get(demoSearch.replace("guests=4","guests=5"))).isEmpty(),"Demo limit exceeded");
            facts(admin,9,3,"wifi");
            require(rooms(anonymous.get(demoSearch)).isEmpty(),"Admin capacity ignored");
            try(var connection=DBConnection.getConnection()){RoomGuestDetailsMigration.migrate(connection);RoomGuestDetailsMigration.migrate(connection);}
            require(((Number)child(data(anonymous.get("/api/public/rooms/9")),"facts").get("maxGuests")).intValue()==3,"Re-import overwrote admin verification");
            require("1".equals(value("SELECT guest_details_updated_by FROM dbo.Rooms WHERE room_id=9")),"Metadata author not bound to session");
            pass("reviewed poster facts keep source and unknowns; photo library matches room IDs; repeat migration preserves admin edits");

            int revision=((Number)data(admin.get("/api/rooms/1/guest-details")).get("revision")).intValue();
            Map<String,Object> edit=Map.of("verified",true,"maxGuests",2,"bedCount",1,"bedType","Safe <script> text","amenities",List.of("wifi"),"expectedRevision",revision,"userId",3);
            var denied=alice.write("PUT","/api/rooms/1/guest-details",edit);status(denied,403);status(bob.get("/api/rooms/1/guest-details"),403);
            status(anonymous.send("PUT","/api/rooms/1/guest-details",edit,false),401);
            status(admin.send("PUT","/api/rooms/1/guest-details",edit,false),403);
            status(admin.write("PUT","/api/rooms/1/guest-details",Map.of("verified",true,"maxGuests",21,"expectedRevision",revision)),400);
            status(admin.write("PUT","/api/rooms/1/guest-details",Map.of("verified",true,"maxGuests",2,"amenities",List.of("invented"),"expectedRevision",revision)),400);
            status(admin.write("PUT","/api/rooms/1/guest-details",Map.of("verified",true,"expectedRevision",revision)),400);
            var pool=Executors.newFixedThreadPool(2);try{
                var a=pool.submit(()->admin.write("PUT","/api/rooms/1/guest-details",edit));var b=pool.submit(()->admin.write("PUT","/api/rooms/1/guest-details",edit));
                var codes=List.of(a.get().statusCode(),b.get().statusCode());require(codes.contains(200)&&codes.contains(409),"Concurrent metadata edit overwrote a revision");
            }finally{pool.shutdownNow();}
            require("1".equals(value("SELECT guest_details_updated_by FROM dbo.Rooms WHERE room_id=1")),"Forged metadata author accepted");
            pass("admin-only fact edits enforce CSRF, bounds, allowlisted amenities, session authorship and optimistic concurrency");

            String future="/api/public/rooms/search?propertyId=42&billingUnit=Night&checkinDate=2031-02-01&checkoutDate=2031-02-02";
            var first=rooms(anonymous.get(future+"&limit=1"));var second=rooms(anonymous.get(future+"&limit=1&offset=1"));
            require(first.size()==1&&second.size()==1&&!ids(first).equals(ids(second)),"Pagination repeated page");
            var ascending=rooms(anonymous.get(future+"&sort=price-up"));for(int i=1;i<ascending.size();i++)require(((Number)ascending.get(i-1).get("estimatedRoomTotal")).longValue()<=((Number)ascending.get(i).get("estimatedRoomTotal")).longValue(),"Price sort wrong");
            require(rooms(anonymous.get(future+"&q=%27%20OR%201%3D1--")).isEmpty(),"Search term interpreted as SQL");
            for(String extra:List.of("guests=0","guests=21","limit=0","limit=101","offset=-1","includeSuggestions=maybe","amenities=wifi,wifi","amenities=unknown","minTotal=100&maxTotal=1","sort=hack"))status(anonymous.get(future+"&"+extra),400);
            status(anonymous.get("/api/public/rooms/search?billingUnit=Hour&startMode=Now&durationMinutes=0"),400);
            status(anonymous.get("/api/public/rooms/search?billingUnit=Hour&checkinAt=2031-01-15T08:00&checkoutAt=2031-01-15T09:00"),400);
            status(anonymous.get("/api/public/rooms/search?checkinDate=2031-01-15&checkoutDate=2031-06-15"),400);
            status(anonymous.get("/api/public/rooms/search?checkinDate=2031-02-29&checkoutDate=2031-03-02"),400);
            pass("pagination, sorting and literal query search work; malformed, excessive and contradictory criteria are rejected");

            int cleaning=book(admin,7,"10:00","11:00");com.homestay.controller.OperationsTestSupport.inspectedGuest(cleaning);status(admin.write("PUT","/api/checkin/"+cleaning,com.homestay.controller.OperationsTestSupport.checkinRevision(cleaning)),200);
            sql("UPDATE dbo.Properties SET accepting_bookings=0 WHERE property_id=42");
            TIME.at("2031-01-15T10:10");var quote=data(admin.get("/api/checkout/preview/"+cleaning));
            PaymentLedgerHttpSqlServerIT.collect(admin,cleaning);status(admin.write("POST","/api/checkout/"+cleaning,Map.of("expectedGrandTotal",quote.get("grandTotal"),"expectedStayRevision",quote.get("stayRevision"))),200);
            sql("UPDATE dbo.Properties SET accepting_bookings=1 WHERE property_id=42");
            String now="/api/public/rooms/7/availability?propertyId=42&billingUnit=Hour&startMode=Now&durationMinutes=30&guests=1";
            require(Boolean.FALSE.equals(child(child(data(anonymous.get(now)),"room"),"availability").get("available")),"Room exposed during actual cleaning");
            TIME.at("2031-01-15T10:40");require(Boolean.TRUE.equals(child(child(data(anonymous.get(now)),"room"),"availability").get("available")),"Exact actual cleaning boundary unavailable");
            int overdue=book(admin,8,"10:40","11:40");com.homestay.controller.OperationsTestSupport.inspectedGuest(overdue);status(admin.write("PUT","/api/checkin/"+overdue,com.homestay.controller.OperationsTestSupport.checkinRevision(overdue)),200);TIME.at("2031-01-15T12:11");
            var late=data(anonymous.get("/api/public/rooms/8/availability?propertyId=42&checkinDate=2031-02-01&checkoutDate=2031-02-02"));
            require("UNAVAILABLE".equals(child(child(late,"room"),"availability").get("reasonCode")),"Overdue occupied room sold into future");
            String count=value("SELECT COUNT(*) FROM dbo.Bookings");anonymous.get(future);anonymous.get(future);require(count.equals(value("SELECT COUNT(*) FROM dbo.Bookings")),"Search created a hold/booking");
            pass("receive-now uses server time; real cleanup and overdue occupancy block search without search creating reservations");
            roomWatches(context.getBean(RoomAvailabilityWatches.class),anonymous,admin,alice,bob);
            sandboxCallbacks(anonymous,admin,alice);
            propertyAndPhotos(anonymous,admin,alice);
            roomInteractions(cleaning,overdue,anonymous,admin,alice,bob);
            reminderAndDesk(context.getBean(BookingReminders.class),admin,alice,bob);
            System.out.println("Passed "+passed+" public room search groups.");
        }
    }

    private static void roomWatches(RoomAvailabilityWatches worker,Client anonymous,Client admin,Client alice,Client bob)throws Exception {
        String url="/api/guest/room-watches";
        var hourly=Map.of("billingUnit","Hour","checkinAt","2031-01-15T19:00+07:00","checkoutAt","2031-01-15T22:00+07:00",
                "propertyId","42","room","7","guests","1","amenities","wifi");
        int occupied=book(admin,7,"19:00","22:00");
        status(anonymous.get(url),401);
        var unauthenticated=alice.send("POST",url,hourly,false);status(unauthenticated,403);
        var created=alice.write("POST",url,hourly);status(created,200);
        int id=((Number)data(created).get("watchId")).intValue();
        require(data(alice.write("POST",url,hourly)).get("watchId").equals(id),"Retry created a duplicate watch");
        status(bob.write("POST",url+"/"+id+"/cancel",Map.of()),404);
        require(bob.get(url).body().equals("[]"),"Another guest's watch was disclosed");
        worker.checkDue();
        require(value("SELECT state FROM dbo.RoomAvailabilityWatches WHERE watch_id="+id).equals("Watching"),"Unavailable room generated a notice");
        sql("UPDATE dbo.Bookings SET status='Cancelled' WHERE booking_id="+occupied);
        TIME.at("2031-01-15T12:13");
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var a=executor.submit(worker::checkDue);var b=executor.submit(worker::checkDue);a.get();b.get();
        }
        require(alice.get(url).body().contains("Notified"),"Cancelled booking did not produce a notice");
        require(value("SELECT COUNT(*) FROM dbo.RoomAvailabilityNotices WHERE watch_id="+id).equals("1"),"Worker produced a duplicate notice");
        status(bob.write("POST",url+"/"+id+"/read",Map.of()),404);
        status(alice.write("POST",url+"/"+id+"/read",Map.of()),200);
        require(Boolean.TRUE.equals(data(alice.write("POST",url,hourly)).get("available")),"A newly available room should open the normal search flow");

        var nightly=Map.of("billingUnit","Night","checkinDate","2031-01-15","checkoutDate","2031-01-16","room","8");
        var overnight=alice.write("POST",url,nightly);status(overnight,200);
        int nightId=((Number)data(overnight).get("watchId")).intValue();
        status(alice.write("POST",url+"/"+nightId+"/cancel",Map.of()),200);
        TIME.at("2031-01-15T17:01");worker.checkDue();
        require(value("SELECT state FROM dbo.RoomAvailabilityWatches WHERE watch_id="+nightId).equals("Cancelled"),"Cancelled watch was advanced by the worker");
        status(alice.write("POST",url,nightly),400);
        pass("room watch preserves dates and ownership, suppresses duplicate notices and stops cancelled or expired schedules");
    }

    private static void sandboxCallbacks(Client anonymous,Client admin,Client alice)throws Exception {
        int booking=book(admin,6,"18:00","19:00");
        sql("UPDATE dbo.Bookings SET status='PendingPayment',booker_user_id=(SELECT user_id FROM dbo.Users WHERE username='alice'),hold_expires_at='2031-01-15T17:11:00' WHERE booking_id="+booking);
        sql("UPDATE dbo.Properties SET accepting_bookings=0 WHERE property_id=43");
        String basePath="/api/guest/bookings/"+booking;
        Object total=data(alice.get(basePath+"/ledger")).get("total");
        var request=alice.writeKey(basePath+"/vnpay",Map.of("expectedTotal",total),"fixture-vnpay-order-0001");
        status(request,200);
        String redirect=(String)data(request).get("url");
        require(redirect.startsWith("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?"),"Wrong sandbox destination");
        String raw=URI.create(redirect).getRawQuery();
        String ref=Arrays.stream(raw.split("&")).filter(v->v.startsWith("vnp_TxnRef=")).findFirst().orElseThrow().split("=")[1];
        var event=new HashMap<>(Map.of("vnp_TmnCode","FIXTURE1","vnp_TxnRef",ref,"vnp_TransactionNo","301",
                "vnp_ResponseCode","00","vnp_TransactionStatus","00","vnp_Amount",Long.toString(((Number)total).longValue()*100)));
        String ipn="/api/vnpay/ipn?";
        status(anonymous.get("/api/vnpay/return?"+signed(event)),303);
        require("PendingPayment".equals(value("SELECT status FROM dbo.Bookings WHERE booking_id="+booking)),"Browser return confirmed a booking");
        require("97".equals(data(anonymous.get(ipn+VnpaySandbox.canonical(event))).get("RspCode")),"Unsigned notice accepted");
        var wrongAmount=new HashMap<>(event);wrongAmount.put("vnp_Amount","100");
        require("04".equals(data(anonymous.get(ipn+signed(wrongAmount))).get("RspCode")),"Mismatched amount accepted");
        require("00".equals(data(anonymous.get(ipn+signed(event))).get("RspCode")),"Valid sandbox notice rejected");
        require("02".equals(data(anonymous.get(ipn+signed(event))).get("RspCode")),"Repeated callback did not report prior receipt");
        require("Confirmed".equals(value("SELECT status FROM dbo.Bookings WHERE booking_id="+booking)),"IPN did not confirm paid hold");
        sql("UPDATE dbo.Properties SET accepting_bookings=1 WHERE property_id=43");
        require("1".equals(value("SELECT COUNT(*) FROM dbo.PaymentEntries WHERE booking_id="+booking+" AND method='VnpaySandbox'")),"IPN created duplicate receipts");
        pass("sandbox redirects to its own host and only a signed exact IPN confirms a booking once");
    }

    private static String signed(Map<String,String> fields) {
        String payload=VnpaySandbox.canonical(fields);
        return payload+"&vnp_SecureHash="+VnpaySandbox.sign(payload,"fixture-only-vnpay-key");
    }

    private static void propertyAndPhotos(Client guest,Client admin,Client customer)throws Exception {
        String properties="/api/admin/properties";
        status(guest.get(properties),401);
        status(customer.write("POST",properties,Map.of()),403);
        int max=Integer.parseInt(value("SELECT MAX(property_id) FROM dbo.Properties"));
        var body=new HashMap<String,Object>(Map.of("propertyName","Bờ Hồ","propertyAddress","Hà Nội",
                "phone","0901234567","email","stay@example.com","acceptingBookings",true));
        var created=admin.write("POST",properties,body);
        status(created,200);
        int property=((Number)data(created).get("propertyId")).intValue();
        require(property>max,"Property id collision after seed");
        status(admin.write("POST","/api/rooms",Map.of("roomCode","SKY-A","roomName","Room with a view",
                "roomType","Double","price",400000,"hourlyPrice",90000,"propertyId",property)),200);
        int room=Integer.parseInt(value("SELECT room_id FROM dbo.Rooms WHERE room_code='SKY-A'"));
        facts(admin,room,2,"wifi");
        String album="/api/admin/rooms/"+room+"/photos", detail="/api/public/rooms/"+room;
        status(customer.write("PUT",album,Map.of()),403);
        byte[] source=RoomImageChecks.sample("png");
        for(int i=0;i<3;i++){
            var upload=HttpRequest.newBuilder(URI.create(base+album)).header("Content-Type","image/png")
                    .header("X-CSRF-TOKEN",admin.token).POST(HttpRequest.BodyPublishers.ofByteArray(source)).build();
            status(admin.http.send(upload,HttpResponse.BodyHandlers.ofString()),200);
        }
        var original=JSON.readTree(admin.get(album).body());
        var photos=original.get("photos");
        require(photos.size()==3,"Upload count");
        int cover=photos.get(2).get("photoId").asInt();
        var update=Map.of("revision",original.get("revision").asText(),"photos",List.of(
                Map.of("photoId",cover,"caption","Ban công"),photos.get(0),photos.get(1)));
        status(admin.write("PUT",album,update),200);
        status(admin.write("PUT",album,update),409);
        try(var c=DBConnection.getConnection()){
            String migration=Files.readString(Path.of("../database/migrations/032_property_room_photos.sql"));
            try(var st=c.createStatement()){execute(st,migration);execute(st,migration);}
        }
        var gallery=JSON.readTree(guest.get(detail).body()).get("photos");
        require(gallery.get(0).get("photoId").asInt()==cover && "Ban công".equals(gallery.get(0).get("caption").asText()),"Cover lost");
        String image=gallery.get(0).get("url").asText();
        status(guest.get(image+"?thumb=true"),200);
        status(guest.get(image),200);
        var night=Map.of("roomId",room,"billingUnit","Night","guests",1,"checkinDate","2031-02-02","checkoutDate","2031-02-03");
        var quote=customer.write("POST","/api/guest/quotes",night);
        status(quote,200);
        body.put("revision",1);body.put("acceptingBookings",false);
        status(admin.write("PUT",properties+"/"+property,body),200);
        status(admin.write("PUT",properties+"/"+property,body),409);
        status(guest.get(detail),404);
        require(rooms(guest.get("/api/public/rooms/search?propertyId="+property+"&checkinDate=2031-02-02&checkoutDate=2031-02-03")).isEmpty(),"Paused room offered");
        status(customer.write("POST","/api/guest/quotes",night),409);
        status(customer.write("POST","/api/guest/quotes/"+data(quote).get("quoteId")+"/review",Map.of("expectedVersion",1)),409);
        status(customer.write("POST","/api/guest/room-watches",Map.of("room",String.valueOf(room),"billingUnit","Night",
                "checkinDate","2031-02-02","checkoutDate","2031-02-03")),409);
        status(admin.write("POST","/api/bookings",Map.of("roomId",room,"customerId",1,"checkinDate","2031-02-02","checkoutDate","2031-02-03")),409);
        status(admin.write("POST","/api/bookings",Map.of("roomId",room,"customerId",1,"billingUnit","Hour",
                "checkinAt","2031-02-02T10:00","checkoutAt","2031-02-02T11:00")),409);
        body.put("revision",2);body.put("acceptingBookings",true);
        status(admin.write("PUT",properties+"/"+property,body),200);
        status(guest.get(detail),200);
        status(admin.write("DELETE",album+"/"+cover+"?revision="+data(admin.get(album)).get("revision"),null),200);
        status(guest.get(image),404);
        require(JSON.readTree(guest.get(detail).body()).get("photos").size()==2,"Wrong photo removal");
        pass("Property pause, resumption, photo order, metadata, guest visibility and permissions");
    }

    private static void roomInteractions(int finished,int occupied,Client guest,Client admin,Client alice,Client bob)throws Exception {
        String favorites="/api/guest/favorites";
        status(guest.get(favorites),401);
        status(alice.write("PUT",favorites+"/7",null),200);
        status(alice.write("PUT",favorites+"/7",null),200);
        status(bob.write("DELETE",favorites+"/7",null),200);
        require(JSON.readTree(alice.get(favorites).body()).size()==1 && JSON.readTree(bob.get(favorites).body()).isEmpty(),"Favorite ownership or uniqueness");
        status(alice.write("DELETE",favorites+"/7",null),200);
        status(alice.write("DELETE",favorites+"/7",null),200);
        require(JSON.readTree(alice.get(favorites).body()).isEmpty(),"Favorite not removed");

        String compare="/api/public/rooms/compare?rooms=7,8&guests=1&checkinDate=2031-02-12&checkoutDate=2031-02-13";
        var results=rooms(guest.get(compare));
        require(ids(results).equals(List.of(7,8)) && Boolean.FALSE.equals(child(results.get(1),"availability").get("available")),"Compare selection");
        var longer=rooms(guest.get(compare.replace("2031-02-13","2031-02-14")));
        require(((Number)longer.getFirst().get("estimatedRoomTotal")).longValue()>((Number)results.getFirst().get("estimatedRoomTotal")).longValue(),"Compare stale price");
        status(guest.get(compare.replace("7,8","7,8,1,2")),400);
        status(guest.get(compare.replace("7,8","7,7")),400);

        String mine="/api/guest/bookings/"+finished+"/review";
        String publicRoom="/api/public/rooms/7";
        sql("UPDATE dbo.Bookings SET booker_user_id=(SELECT user_id FROM dbo.Users WHERE username='alice') WHERE booking_id IN ("+finished+","+occupied+")");
        var review=Map.of("rating",5,"comment","Căn phòng sạch và yên tĩnh");
        status(bob.write("POST",mine,review),404);
        status(alice.write("POST","/api/guest/bookings/"+occupied+"/review",review),409);
        status(alice.write("POST",mine,Map.of("rating",0,"comment","Tốt")),400);
        status(alice.write("POST",mine,Map.of("rating",5,"comment","Liên hệ 0912 345 678")),400);
        status(alice.get("/api/admin/reviews"),403);
        var otherSession=new Client();otherSession.login("alice");
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
            var a=executor.submit(()->alice.write("POST",mine,review));
            var b=executor.submit(()->otherSession.write("POST",mine,review));
            var codes=new ArrayList<>(List.of(a.get().statusCode(),b.get().statusCode()));
            Collections.sort(codes);
            require(codes.equals(List.of(200,409)),"Duplicate submission "+codes);
        }
        var posted=JSON.readTree(guest.get(publicRoom+"/reviews").body());
        require(posted.size()==1 && posted.get(0).size()==5 && !posted.get(0).has("bookingId") && !posted.get(0).has("phone"),"Public review privacy");
        String moderate="/api/admin/reviews/"+posted.get(0).get("reviewId").asInt();
        status(admin.write("PUT",moderate+"/reply",Map.of("reply","Cảm ơn bạn","revision",1)),200);
        status(admin.write("PUT",moderate+"/visibility",Map.of("visible",false,"revision",2,"reason","")),400);
        status(admin.write("PUT",moderate+"/visibility",Map.of("visible",false,"revision",2,"reason","Kiểm tra nội bộ")),200);
        require(JSON.readTree(guest.get(publicRoom+"/reviews").body()).isEmpty() && data(guest.get(publicRoom)).get("reviewCount").equals(0),"Hidden review public");
        status(admin.write("PUT",moderate+"/visibility",Map.of("visible",true,"revision",2,"reason","Xong")),409);
        status(admin.write("PUT",moderate+"/visibility",Map.of("visible",true,"revision",3,"reason","Đã kiểm tra")),200);
        var visible=guest.get(publicRoom+"/reviews").body();
        require(visible.contains("Cảm ơn bạn")&&!visible.contains("nội bộ")&&((Number)data(guest.get(publicRoom)).get("averageRating")).doubleValue()==5.0,"Restored review or aggregate");
        pass("Isolated favorites, scheduled comparison, concurrent review, moderation and privacy");
    }

    private static void reminderAndDesk(BookingReminders reminders,Client admin,Client alice,Client bob)throws Exception {
        reminders.createDue();reminders.createDue();
        require("1".equals(value("SELECT COUNT(*) FROM dbo.BookingReminders r JOIN dbo.Bookings b ON b.booking_id=r.booking_id WHERE r.kind='Arrival' AND b.scheduled_start_at='2031-01-15T18:00:00' AND b.booker_user_id=(SELECT user_id FROM dbo.Users WHERE username='alice')")),"Arrival notice omitted or duplicated");
        require(alice.get("/api/guest/notices").body().contains("Nhắc nhận phòng"),"Reminder not visible to booker");
        require(!bob.get("/api/guest/notices").body().contains("Nhắc nhận phòng"),"Reminder disclosed to another account");

        int stayId=Integer.parseInt(value("SELECT b.booking_id FROM dbo.Bookings b JOIN dbo.Users u ON u.user_id=b.booker_user_id WHERE u.username='alice' AND b.scheduled_start_at='2031-01-15T18:00:00'"));
        String issue="/api/guest/bookings/"+stayId+"/arrival-code";
        status(bob.write("POST",issue,Map.of()),404);
        var qr=alice.write("POST",issue,Map.of());status(qr,200);
        var scan=Map.of("token",data(qr).get("token"));
        String lookup="/api/desk/arrival-lookup";
        status(alice.write("POST",lookup,scan),403);
        status(admin.write("PUT","/api/desk/assignments",Map.of("username","alice","propertyId",42)),200);
        status(admin.write("PUT","/api/desk/assignments",Map.of("username","bob","propertyId",43)),200);
        // Changing roles invalidates both customer sessions before the new desk logins.
        status(alice.get("/api/auth/csrf"),401);
        status(bob.get("/api/auth/csrf"),401);
        alice.login("alice");bob.login("bob");
        status(alice.write("POST",lookup,scan),403);
        status(bob.write("POST",lookup,scan),200);
        status(bob.write("POST",lookup,scan),409);
        status(bob.write("POST",lookup,Map.of("reference","BK"+stayId)),200);
        require("Confirmed".equals(value("SELECT status FROM dbo.Bookings WHERE booking_id="+stayId)),"QR auto check-in");
        status(alice.get("/api/statistics/performance?month=1&year=2031"),403);
        status(alice.get("/api/operations?propertyId=42"),200);
        status(alice.get("/api/operations?propertyId=43"),403);
        status(alice.get("/api/statistics/overview"),403);
        status(alice.get("/api/admin/properties"),403);
        status(alice.get("/api/admin/reviews"),403);
        status(alice.get("/api/guest/favorites"),403);
        status(alice.write("PUT","/api/admin/rooms/1/photos",Map.of()),403);
        status(alice.get("/api/desk/assignments"),403);
        var handover=alice.writeKey("/api/desk/handover",Map.of("propertyId",42,"note","Kiểm tra phòng trước khi nhận ca."),"fixture-handover-0001");
        status(handover,200);
        int id=((Number)data(handover).get("handoverId")).intValue();
        status(bob.get("/api/desk/handover?propertyId=42"),403);
        status(bob.write("POST","/api/desk/handover/"+id+"/acknowledge",Map.of()),404);
        status(alice.write("POST","/api/desk/handover/"+id+"/acknowledge",Map.of()),400);
        status(admin.write("POST","/api/desk/handover/"+id+"/acknowledge",Map.of()),200);
        require(alice.get("/api/desk/handover").body().contains("acknowledgedAt"),"Handover acknowledgement was lost");
        pass("booker reminders and reception activities remain isolated by account and property");
    }
}
