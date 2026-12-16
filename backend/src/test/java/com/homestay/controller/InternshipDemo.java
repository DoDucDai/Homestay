package com.homestay.controller;

import com.homestay.HomestayApplication;
import com.homestay.db.*;
import com.homestay.security.PasswordHashing;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import java.nio.file.*;
import java.sql.Connection;
import java.time.Duration;
import java.util.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;

final class InternshipDemo {
    private static final String DEMO_PASSWORD="123456";

    static void seed(Connection c) throws Exception {
        try(var s=c.createStatement();var r=s.executeQuery("SELECT DB_NAME()")){
            require(r.next() && r.getString(1).matches("HomestayLifecycleTest_[a-f0-9]{32}"),"Demo requires a disposable database");
        }
        HourlyPricingMigration.migrate(c);
        c.setAutoCommit(true);
        AccountRegistrationMigration.migrate(c);
        BookingDeskMigration.migrate(c);
        try(var s=c.createStatement()){
            execute(s,"""
                UPDATE dbo.Properties SET property_name=N'Nhà Mộc · DEMO',address=N'Địa chỉ minh họa' WHERE property_id=1;
                INSERT dbo.Rooms(room_code,room_name,room_type,price,hourly_price) VALUES
                  ('DEMO-01',N'Phòng Vườn','Double',400000,80000),('DEMO-02',N'Phòng Nắng','Double',420000,85000),
                  ('DEMO-03',N'Phòng Lá','Family',600000,100000),('DEMO-04',N'Phòng Trúc','Single',350000,70000),
                  ('DEMO-05',N'Phòng Mây','Double',450000,90000);
                INSERT dbo.Customers(full_name,cccd,phone,document_type) VALUES
                  (N'An · DEMO','DEMO-A','0900000001','PASSPORT'),(N'Bình · DEMO','DEMO-B','0900000002','PASSPORT');
                INSERT dbo.Services(service_name,unit_price) VALUES(N'Suất ăn nhẹ · DEMO',30000),(N'Giặt đồ · DEMO',50000);
                """);
        }
        try(var p=c.prepareStatement("INSERT dbo.Users(username,password,full_name,role) VALUES(?,?,?,?)")){
            for(String name:List.of("admin","alice","bob","khach")){
                String password="admin".equals(name)||"khach".equals(name)?DEMO_PASSWORD:PASSWORD;
                p.setString(1,name);p.setString(2,PasswordHashing.encoder().encode(password));
                p.setString(3,name+" · DEMO");p.setString(4,"admin".equals(name)?"admin":"customer");p.executeUpdate();
            }
        }
    }

    static void run() throws Exception {
        require(System.getenv("DB_NAME").matches("HomestayLifecycleTest_[a-f0-9]{32}"),"Unsafe demo DB");
        var app=new SpringApplication(HomestayApplication.class);
        try(var ctx=(ServletWebServerApplicationContext)app.run("--server.port=18082","--server.address=127.0.0.1",
                "--spring.main.banner-mode=off","--logging.level.root=ERROR","--homestay.database.migrate-on-startup=false",
                "--homestay.booking.enabled=true","--homestay.payment.simulator-enabled=true",
                "--homestay.payment.simulator-secret="+PaymentLedgerHttpSqlServerIT.SECRET)){
            base="http://127.0.0.1:"+ctx.getWebServer().getPort();
            Client admin=new Client(),alice=new Client();admin.login("admin",DEMO_PASSWORD);alice.login("alice");
            for(int room=1;room<=5;room++){
                facts(admin,room,room==3?4:2,"wifi");
                status(admin.write("POST","/api/rooms/"+room+"/housekeeping",Map.of("status","Ready","expectedRevision",0,"reason","Đã kiểm tra phòng mẫu DEMO")),200);
            }
            for(int service=1;service<=2;service++){
                var policy=GuestQuoteHttpSqlServerIT.servicePolicy();
                policy.put("propertyIds",List.of(1));policy.put("unit",service==1?"portion":"use");
                status(admin.write("PUT","/api/services/"+service+"/guest-policy",Map.of("expectedRevision",0,"policy",policy)),200);
            }
            for(int room:List.of(3,4)){
                var created=admin.write("POST","/api/bookings",Map.of("billingUnit","Hour","startMode","Now","durationMinutes",120,"roomId",room,"customerId",1));
                status(created,200);int booking=((Number)data(created).get("bookingId")).intValue();
                OperationsTestSupport.inspectedGuest(booking);
                status(admin.write("PUT","/api/checkin/"+booking,com.homestay.controller.OperationsTestSupport.checkinRevision(booking)),200);
                if(room==4){
                    PaymentLedgerHttpSqlServerIT.collect(admin,booking);
                    var preview=data(admin.get("/api/checkout/preview/"+booking));
                    status(admin.write("POST","/api/checkout/"+booking,Map.of("expectedGrandTotal",preview.get("grandTotal"),"expectedStayRevision",preview.get("stayRevision"))),200);
                }
            }
            var quote=GuestQuoteHttpSqlServerIT.create(alice,Map.of("roomId",5,"billingUnit","Hour","startMode","Now","durationMinutes",120,"guests",2));
            var hold=GuestConfirmationHttpSqlServerIT.body(quote);
            hold.put("contact",Map.of("fullName","An · DEMO","phone","0900000001","email","alice@example.org","companions",List.of()));
            status(GuestConfirmationHttpSqlServerIT.send(alice,hold,GuestConfirmationHttpSqlServerIT.key()),200);
            Path dir=Path.of("target/phase13/demo");Files.createDirectories(dir);Files.writeString(dir.resolve("ready"),base);
            System.out.println("DEMO sẵn sàng "+base+" · 5 phòng · Ctrl+C để kết thúc.");
            long end=System.nanoTime()+Duration.ofMinutes(45).toNanos();
            while(!Files.exists(dir.resolve("stop"))&&System.nanoTime()<end)Thread.sleep(200);
        }
    }
}
