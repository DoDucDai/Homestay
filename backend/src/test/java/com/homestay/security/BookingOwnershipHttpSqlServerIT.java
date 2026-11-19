package com.homestay.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.HomestayApplication;
import com.homestay.api.ApiProblem;
import com.homestay.booking.GuestBookingService;
import com.homestay.db.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Real HTTP/SQL tests; creates and always disposes its own database. */
public final class BookingOwnershipHttpSqlServerIT {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final String PASSWORD="Ownership test password 123!";
    private static String base;
    private static int passed;

    public static void main(String[] args) throws Exception {
        if(args.length==1 && "--child".equals(args[0])) {
            String database=System.getenv("DB_NAME");
            if(database==null || !database.matches("HomestayOwnershipTest_[a-f0-9]{32}"))
                throw new AssertionError("Unsafe test database");
            try(var connection=DBConnection.getConnection()) {
                require(database.equals(connection.getCatalog()),"Wrong test database");
            }
            checks();return;
        }
        require(Set.of("127.0.0.1","localhost").contains(System.getenv("DB_HOST")),"Tests require local SQL Server");
        String database="HomestayOwnershipTest_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()) {
            boolean created=false;
            try {
                statement.execute("CREATE DATABASE ["+database+"]");created=true;
                statement.execute("USE ["+database+"]");
                String schema=Files.readString(Path.of("../database/schema.sql"));
                schema=schema.substring(schema.indexOf("CREATE TABLE Users"));
                // Exercise upgrading a real pre-ownership database, including existing invoices.
                schema=schema.replaceAll("(?m)^.*booker_user_id.*\\R","");
                for(String batch:schema.split("(?im)^\\s*GO\\s*$")) if(!batch.isBlank()) execute(statement,batch);
                seed(connection);
                String before=legacySnapshot(connection);
                BookingOwnershipMigration.migrate(connection);
                BookingOwnershipMigration.migrate(connection);
                require(before.equals(legacySnapshot(connection)),"Migration changed legacy records");
                try(var rows=statement.executeQuery("SELECT booker_user_id FROM dbo.Bookings WHERE booking_id=1")) {
                    require(rows.next() && rows.getObject(1)==null,"Migration guessed a legacy owner");
                }
                AccountRegistrationMigration.migrate(connection);
                statement.executeUpdate("UPDATE dbo.Users SET customer_id=1 WHERE username='alice'");
                String java=Path.of(System.getProperty("java.home"),"bin",
                    System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
                var child=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),
                    BookingOwnershipHttpSqlServerIT.class.getName(),"--child");
                child.environment().put("DB_NAME",database);child.inheritIO();
                Process process=child.start();
                if(!process.waitFor(240,TimeUnit.SECONDS)) {
                    process.destroyForcibly().waitFor();throw new AssertionError("Ownership checks timed out");
                }
                require(process.exitValue()==0,"Ownership checks failed");
            } finally {
                if(created) {
                    statement.execute("USE [master]");
                    statement.execute("ALTER DATABASE ["+database+"] SET SINGLE_USER WITH ROLLBACK IMMEDIATE");
                    statement.execute("DROP DATABASE ["+database+"]");
                    System.out.println("Disposed isolated ownership database.");
                }
            }
        }
    }

    private static void seed(Connection connection) throws Exception {
        try(var statement=connection.prepareStatement("INSERT dbo.Users(username,password,full_name,role) VALUES(?,?,?,?)")) {
            for(String username:List.of("admin","alice","bob")) {
                statement.setString(1,username);statement.setString(2,PasswordHashing.encoder().encode(PASSWORD));
                statement.setString(3,username);statement.setString(4,"admin".equals(username)?"admin":"customer");
                statement.executeUpdate();
            }
        }
        try(var statement=connection.createStatement()) {
            execute(statement,"""
                INSERT dbo.Customers(full_name,cccd,phone,email,address) VALUES
                (N'Fixture Alice','990000000001','0901111111','alice@example.test',N'Private Alice address'),
                (N'Fixture Bob','990000000002','0902222222','bob@example.test',N'Private Bob address');
                INSERT dbo.Rooms(room_code,room_name,room_type,price,hourly_price) VALUES
                ('OWNER_A',N'Owner room A','Single',400000,80000),
                ('OWNER_B',N'Owner room B','Double',500000,90000),
                ('OWNER_LEGACY',N'Legacy room','Single',300000,70000);
                INSERT dbo.Services(service_name,unit_price) VALUES(N'Captured breakfast',40000);
                INSERT dbo.Bookings(customer_id,room_id,checkin_date,checkout_date,status,note,price_per_night)
                VALUES(1,3,DATEADD(day,-2,CAST(GETDATE() AS date)),DATEADD(day,-1,CAST(GETDATE() AS date)),
                    'CheckedOut',N'INTERNAL LEGACY NOTE',300000);
                INSERT dbo.Payments(booking_id,room_total,service_total,grand_total,invoice_snapshot)
                VALUES(1,300000,0,300000,N'{"paymentId":1,"bookingId":1,"customerCccd":"990000000001","customerPhone":"0901111111","grandTotal":300000,"services":[]}');
                """);
        }
    }

    private static String legacySnapshot(Connection connection) throws SQLException {
        try(var statement=connection.createStatement();var rows=statement.executeQuery("""
            SELECT b.booking_id,b.customer_id,b.room_id,b.status,b.note,b.price_per_night,p.invoice_snapshot
            FROM dbo.Bookings b JOIN dbo.Payments p ON p.booking_id=b.booking_id FOR JSON PATH
            """)) {
            StringBuilder result=new StringBuilder();while(rows.next()) result.append(rows.getString(1));return result.toString();
        }
    }

    private static void require(boolean condition,String message) { if(!condition) throw new AssertionError(message); }
    private static void pass(String message) { passed++;System.out.println("PASS "+message); }
    private static void status(HttpResponse<String> response,int expected) {
        require(response.statusCode()==expected,"Expected HTTP "+expected+" got "+response.statusCode()+": "+response.body());
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> data(HttpResponse<String> response) throws Exception {
        return JSON.readValue(response.body(),Map.class);
    }
    @SuppressWarnings("unchecked") private static List<Map<String,Object>> list(HttpResponse<String> response) throws Exception {
        status(response,200);return JSON.readValue(response.body(),List.class);
    }
    private static String value(String sql) throws SQLException {
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement();var rows=statement.executeQuery(sql)) {
            require(rows.next(),"Missing SQL result");return rows.getString(1);
        }
    }
    private static void sql(String sql) throws SQLException {
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()) { execute(statement,sql); }
    }
    private static void execute(Statement statement,String sql) throws SQLException {
        boolean results=statement.execute(sql);
        while(results || statement.getUpdateCount()!=-1) {
            if(results) try(var rows=statement.getResultSet()) { while(rows.next()) {} }
            results=statement.getMoreResults();
        }
    }

    private static class Client {
        final HttpClient http=HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL))
            .followRedirects(HttpClient.Redirect.NEVER).build();
        String token;
        HttpResponse<String> send(String method,String path,Object body,boolean csrf) throws Exception {
            var request=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(15));
            if(csrf) request.header("X-CSRF-TOKEN",token);
            if("POST".equals(method) && path.matches("/api/bookings/[0-9]+/services")) request.header("Idempotency-Key",java.util.UUID.randomUUID().toString());
            if(body!=null) request.header("Content-Type","application/json");
            return http.send(request.method(method,body==null?HttpRequest.BodyPublishers.noBody():
                HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
        }
        void collect(int booking) throws Exception {
            var summary=data(get("/api/bookings/"+booking+"/ledger"));
            var request=java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/api/bookings/"+booking+"/payment-intents"))
                .header("Content-Type","application/json").header("X-CSRF-TOKEN",token).header("Idempotency-Key",java.util.UUID.randomUUID().toString())
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("method","Cash","purpose","Balance","expectedTotal",summary.get("total"))))).build();
            var created=http.send(request,java.net.http.HttpResponse.BodyHandlers.ofString());status(created,200);
            var intent=data(created);status(write("POST","/api/bookings/"+booking+"/payment-intents/"+intent.get("intentId")+"/confirm",Map.of("receivedAmount",intent.get("amount"),"reason","Collected for regression fixture")),200);
        }
        HttpResponse<String> get(String path) throws Exception { return send("GET",path,null,false); }
        HttpResponse<String> write(String method,String path,Object body) throws Exception {
            if("POST".equals(method) && path.matches("/api/checkout/[0-9]+")) {
                var preview=get("/api/checkout/preview/"+path.substring(path.lastIndexOf('/')+1));
                if(preview.statusCode()==200) {
                    Map<String,Object> approved=new LinkedHashMap<>();
                    if(body instanceof Map<?,?> fields)fields.forEach((key,value)->approved.put(key.toString(),value));
                    approved.put("expectedGrandTotal",data(preview).get("grandTotal"));
                    approved.put("expectedStayRevision",data(preview).get("stayRevision"));body=approved;
                }
            }
            return send(method,path,body,true);
        }
        void csrf() throws Exception { var response=get("/api/auth/csrf");status(response,200);token=(String)data(response).get("token"); }
        void login(String username) throws Exception {
            csrf();status(write("POST","/api/auth/login",Map.of("username",username,"password",PASSWORD)),200);csrf();
        }
    }

    private static int create(Client admin,int customer,int room,Integer owner,LocalDate start) throws Exception {
        Map<String,Object> body=new LinkedHashMap<>(Map.of("customerId",customer,"roomId",room,
            "checkinDate",start.toString(),"checkoutDate",start.plusDays(1).toString(),"note","INTERNAL OPERATIONAL NOTE"));
        if(owner!=null) body.put("bookerUserId",owner);
        var response=admin.write("POST","/api/bookings",body);status(response,200);
        return ((Number)data(response).get("bookingId")).intValue();
    }

    private static void checks() throws Exception {
        var application=new SpringApplication(HomestayApplication.class);
        TestStayClock.install(application);
        try(var context=(ServletWebServerApplicationContext)application.run("--server.port=0","--server.address=127.0.0.1",
                "--spring.main.banner-mode=off","--logging.level.root=ERROR","--server.servlet.session.cookie.secure=false")) {
            base="http://127.0.0.1:"+context.getWebServer().getPort();com.homestay.controller.OperationsTestSupport.readyAll();
            Client anonymous=new Client(),admin=new Client(),alice=new Client(),bob=new Client();
            status(anonymous.get("/api/guest/bookings"),401);
            status(anonymous.get("/api/guest/bookings/1/services"),401);
            status(anonymous.get("/api/guest/payments/1"),401);
            admin.login("admin");alice.login("alice");bob.login("bob");
            require(list(alice.get("/api/guest/bookings")).isEmpty(),"Legacy matched customer/account without verified ownership");
            status(alice.get("/api/guest/bookings/1"),404);status(alice.get("/api/guest/payments/1"),404);
            status(admin.get("/api/payments/1"),200);
            pass("legacy migration is repeatable, preserves invoice/data and never infers ownership from a linked guest");

            LocalDate today=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
            int a=create(admin,2,1,2,today),b=create(admin,1,2,3,today);
            int unowned=create(admin,1,3,null,today.plusDays(20));
            var hourly=admin.write("POST","/api/bookings",Map.of("billingUnit","Hour","customerId",1,"roomId",1,
                "bookerUserId",2,"checkinAt",today.plusDays(2)+"T10:00","checkoutAt",today.plusDays(2)+"T12:00"));
            status(hourly,200);int hour=((Number)data(hourly).get("bookingId")).intValue();
            require("2".equals(value("SELECT booker_user_id FROM Bookings WHERE booking_id="+a)),"Nightly booker missing");
            require("2".equals(value("SELECT booker_user_id FROM Bookings WHERE booking_id="+hour)),"Hourly booker missing");
            require(value("SELECT booker_user_id FROM Bookings WHERE booking_id="+unowned)==null,"Walk-in auto-assigned");
            var own=data(alice.get("/api/guest/bookings/"+a));
            require(((Number)own.get("bookingId")).intValue()==a,"Booker cannot read a stay for a different guest");
            noPrivateData(JSON.writeValueAsString(own));
            pass("admin assigns an explicit booker for hour/night bookings, independently of the staying guest; walk-ins stay unowned");

            String count=value("SELECT COUNT(*) FROM Bookings");
            for(Object bad:List.of(999999,-1,1.5,"not-an-account")) {
                var response=admin.write("POST","/api/bookings",Map.of("customerId",1,"roomId",3,"bookerUserId",bad,
                    "checkinDate",today.plusDays(30).toString(),"checkoutDate",today.plusDays(31).toString()));
                status(response,400);
            }
            require(count.equals(value("SELECT COUNT(*) FROM Bookings")),"Invalid owner left a booking behind");
            try(var connection=DBConnection.getConnection();var statement=connection.createStatement()) {
                connection.setAutoCommit(false);
                try { statement.executeUpdate("UPDATE Bookings SET booker_user_id=999999 WHERE booking_id=1");
                    throw new AssertionError("Ownership FK missing"); }
                catch(SQLException expected) { require(expected.getErrorCode()==547,"Unexpected FK failure"); }
                finally { connection.rollback(); }
            }
            pass("invalid account IDs are rejected transactionally and the database enforces its foreign key");

            var mine=list(alice.get("/api/guest/bookings?userId=3&ownerUserId=3&bookerUserId=3&role=admin"));
            require(ids(mine).equals(List.of(hour,a)),"Caller changed the session owner scope");
            require(ids(list(bob.get("/api/guest/bookings"))).equals(List.of(b)),"Bob list leaked another booking");
            require(ids(list(alice.get("/api/guest/bookings?limit=1"))).equals(List.of(hour)),"Pagination limit failed");
            require(ids(list(alice.get("/api/guest/bookings?limit=1&beforeId="+hour))).equals(List.of(a)),"Pagination cursor failed");
            for(String query:List.of("limit=0","limit=101","beforeId=0","status=unknown")) status(alice.get("/api/guest/bookings?"+query),400);
            require(list(bob.get("/api/guest/bookings/"+b+"/services")).isEmpty(),"Own empty service list is not empty");
            require(list(bob.get("/api/guest/bookings/"+b+"/payments")).isEmpty(),"Own empty payment list is not empty");
            pass("guest lists are session-scoped, paginated and validate filters; own empty resources remain readable");

            com.homestay.controller.OperationsTestSupport.inspectedGuest(a);status(admin.write("PUT","/api/checkin/"+a,com.homestay.controller.OperationsTestSupport.checkinRevision(a)),200);
            var added=admin.write("POST","/api/bookings/"+a+"/services",Map.of("serviceId",1,"quantity",2));status(added,200);
            int line=((Number)data(added).get("bookingServiceId")).intValue();
            admin.collect(a);status(admin.write("POST","/api/checkout/"+a,Map.of("paymentMethod","Tiền mặt")),200);
            int payment=Integer.parseInt(value("SELECT payment_id FROM Payments WHERE booking_id="+a));
            var services=list(alice.get("/api/guest/bookings/"+a+"/services"));
            require(services.size()==1 && ((Number)services.get(0).get("bookingServiceId")).intValue()==line,"Owned service missing");
            require(list(alice.get("/api/guest/bookings/"+a+"/payments")).size()==1,"Owned payment missing");
            var invoice=alice.get("/api/guest/payments/"+payment);status(invoice,200);noPrivateData(invoice.body());
            require(invoice.headers().firstValue("Cache-Control").orElse("").contains("no-store"),"Guest invoice is cacheable");
            require(invoice.body().contains("480000"),"Captured totals changed");
            sql("UPDATE Rooms SET price=900000 WHERE room_id=1; UPDATE Services SET service_name=N'New catalog name',unit_price=99000 WHERE service_id=1;");
            require(data(invoice).equals(data(alice.get("/api/guest/payments/"+payment))),"Invoice changed with catalog prices");
            require(ids(list(alice.get("/api/guest/bookings?status=CheckedOut"))).equals(List.of(a)),"Status filter failed");
            pass("admin operations still work; owned services/payments use captured prices and invoices remove guest identity/internal fields");

            for(String suffix:List.of("","/services","/payments")) {
                for(String method:List.of("GET","HEAD")) {
                    status(bob.send(method,"/api/guest/bookings/"+a+suffix,null,false),404);
                    status(alice.send(method,"/api/guest/bookings/"+b+suffix,null,false),404);
                    status(alice.send(method,"/api/guest/bookings/"+unowned+suffix,null,false),404);
                    status(alice.send(method,"/api/guest/bookings/2147483647"+suffix,null,false),404);
                }
            }
            status(bob.get("/api/guest/payments/"+payment),404);
            status(bob.send("HEAD","/api/guest/payments/"+payment,null,false),404);
            status(alice.send("HEAD","/api/guest/bookings/"+a,null,false),200);
            status(admin.get("/api/guest/bookings/"+a),404);
            status(alice.get("/api/guest/bookings/0"),400);
            status(alice.get("/api/guest/bookings/not-a-number"),400);
            status(alice.get("/api/guest/payments/2147483647"),404);
            pass("A/B cannot read each other's IDs or legacy/unowned resources, including HEAD and guessed IDs");

            String before=businessSnapshot();
            Map<String,Object> forged=Map.of("bookerUserId",2,"ownerUserId",2,"userId",2,"role","admin","paymentStatus","Đã thanh toán");
            for(Client customer:List.of(alice,bob)) {
                status(customer.write("POST","/api/guest/bookings",forged),400);
                for(String path:List.of("/api/guest/bookings/"+a,"/api/guest/bookings/"+a+"/services"))
                    status(customer.write("POST",path,forged),403);
                status(customer.write("PUT","/api/guest/bookings/"+a+"/cancel",forged),403);
                status(customer.write("DELETE","/api/guest/bookings/"+a+"/services/"+line,null),403);
                status(customer.write("PUT","/api/bookings/"+a+"/cancel",forged),403);
                status(customer.write("POST","/api/bookings/"+a+"/services",forged),403);
                status(customer.write("DELETE","/api/bookings/services/"+line,null),403);
                status(customer.write("POST","/api/checkout/"+a,forged),403);
                status(customer.get("/api/payments/"+payment),403);
            }
            status(alice.send("POST","/api/guest/bookings",forged,false),403);
            require(before.equals(businessSnapshot()),"Denied requests changed business data");
            pass("forged ownership/role/payment fields, legacy routes and guest mutations stay blocked with no SQL changes");

            GuestBookingService service=context.getBean(GuestBookingService.class);
            AppUser bobActor=new AppUser(3,"bob","","Bob","customer",0);
            AppUser aliceActor=new AppUser(2,"alice","","Alice","customer",0);
            denied(() -> service.detail(bobActor,a),404);
            denied(() -> service.services(bobActor,a),404);
            denied(() -> service.payments(bobActor,a),404);
            denied(() -> service.invoice(bobActor,payment),404);
            denied(() -> service.detail(null,a),401);
            denied(() -> service.detail(new AppUser(3,"bob","","Bob","staff",0),a),401);
            require(((Number)service.detail(aliceActor,a).get("bookingId")).intValue()==a,"Service denied legitimate owner");
            pass("ownership is enforced in the business service, independently of URL authorization");

            sql("UPDATE Payments SET invoice_snapshot=JSON_MODIFY(invoice_snapshot,'$.internalSecret',N'PRIVATE_VALUE') WHERE payment_id="+payment);
            require(!alice.get("/api/guest/payments/"+payment).body().contains("PRIVATE_VALUE"),"Extra invoice field leaked");
            sql("UPDATE Payments SET invoice_snapshot=JSON_MODIFY(invoice_snapshot,'$.bookingId',1) WHERE payment_id="+payment);
            status(alice.get("/api/guest/payments/"+payment),409);
            status(bob.get("/api/guest/payments/"+payment),404);
            status(admin.write("PUT","/api/bookings/"+b+"/cancel",null),200);
            try(var connection=DBConnection.getConnection()) { BookingOwnershipMigration.migrate(connection); }
            require("2".equals(value("SELECT booker_user_id FROM Bookings WHERE booking_id="+a)),"Repeated migration changed an explicit owner");
            pass("invoice projection rejects mismatched documents; re-running migration preserves assigned owners; admin can still cancel");
            System.out.println("Passed "+passed+" ownership groups.");
        }
    }

    private static List<Integer> ids(List<Map<String,Object>> rows) {
        return rows.stream().map(row -> ((Number)row.get("bookingId")).intValue()).toList();
    }
    private static void noPrivateData(String json) {
        for(String forbidden:List.of("customerId","customerName","cccd","Cccd","phone","Phone","customerAddress","99000000000","0902222222","INTERNAL","Private Bob"))
            require(!json.contains(forbidden),"Private field leaked: "+forbidden);
    }
    private static void denied(Runnable work,int expected) {
        try { work.run();throw new AssertionError("Business service bypassed ownership"); }
        catch(ApiProblem error) { require(error.status==expected,"Unexpected service denial: "+error.status); }
    }
    private static String businessSnapshot() throws SQLException {
        StringBuilder result=new StringBuilder();
        try(var connection=DBConnection.getConnection();var statement=connection.createStatement()) {
            for(String table:List.of("Bookings","Booking_Services","Payments","Customers")) {
                try(var rows=statement.executeQuery("SELECT * FROM dbo."+table+" FOR JSON PATH,INCLUDE_NULL_VALUES")) {
                    while(rows.next()) result.append(rows.getString(1));
                }
            }
        }
        return result.toString();
    }
}
