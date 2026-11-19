package com.homestay.controller;
import com.homestay.HomestayApplication;
import org.springframework.boot.SpringApplication;
import java.nio.file.*;
import java.util.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;
/** Browser fixture uses the actual backend and a disposable database, never HomestayDB. */
public final class LifecycleUiFixture {
    public static void run()throws Exception{
        require(System.getenv("DB_NAME").matches("HomestayLifecycleTest_[a-f0-9]{32}"),"Unsafe preview database");
        var app=new SpringApplication(HomestayApplication.class);app.addInitializers(c->c.getBeanFactory().registerSingleton("uiFixtureClock",TIME));
        try(var _=app.run("--server.port=18081","--server.address=127.0.0.1","--spring.main.banner-mode=off","--logging.level.root=ERROR","--homestay.booking.enabled=true","--homestay.payment.simulator-enabled=true","--homestay.payment.simulator-secret="+PaymentLedgerHttpSqlServerIT.SECRET)){
            base="http://127.0.0.1:18081";Client admin=new Client(),alice=new Client();admin.login("admin");alice.login("alice");facts(admin,1,3,"wifi");facts(admin,2,3,"wifi");facts(admin,6,3,"wifi");
            sql("UPDATE dbo.Rooms SET room_name=N'Phòng ban công An Nhiên' WHERE room_id=1; UPDATE dbo.Rooms SET room_name=N'Phòng đôi Mộc Nhiên' WHERE room_id=2; UPDATE dbo.Properties SET property_name=N'Homestay Hồ Tây · Dữ liệu thử',address=N'Địa chỉ minh họa trong môi trường kiểm thử' WHERE property_id=42");
            GuestConfirmationHttpSqlServerIT.hold(alice,GuestQuoteHttpSqlServerIT.create(alice,GuestConfirmationHttpSqlServerIT.choice(1)));
            for(int room:List.of(6,7)){
                int booking=book(admin,room,"10:00","12:00");sql("UPDATE dbo.Bookings SET booker_user_id=2 WHERE booking_id="+booking);
                status(admin.write("POST","/api/rooms/"+room+"/housekeeping",Map.of("status","Ready","expectedRevision",0,"reason","Kiểm tra phòng trong fixture")),200);com.homestay.controller.OperationsTestSupport.inspectedGuest(booking);status(admin.write("PUT","/api/checkin/"+booking,com.homestay.controller.OperationsTestSupport.checkinRevision(booking)),200);
                if(room==7){PaymentLedgerHttpSqlServerIT.collect(admin,booking);var preview=data(admin.get("/api/checkout/preview/"+booking));status(admin.write("POST","/api/checkout/"+booking,Map.of("expectedGrandTotal",preview.get("grandTotal"),"expectedStayRevision",preview.get("stayRevision"))),200);}
            }
            sql("UPDATE dbo.Rooms SET room_code='Room 101',room_name=N'Không gian hiện đại · Bếp và máy chiếu dành cho kỳ nghỉ cuối tuần' WHERE room_id=9");
            facts(admin,9,3,"wifi");
            int overdue=book(admin,9,"11:00","12:00");
            sql("UPDATE dbo.Bookings SET checkin_at='2031-01-15T08:00:00',checkout_at='2031-01-15T09:00:00',scheduled_start_at='2031-01-15T08:00:00',scheduled_end_at='2031-01-15T09:00:00' WHERE booking_id="+overdue);
            Path output=Path.of("target/phase13/ui");Files.createDirectories(output);Files.writeString(output.resolve("ready"),base);System.out.println("Browser fixture ready at "+base+"; disposable data only.");
            long deadline=System.nanoTime()+java.time.Duration.ofMinutes(45).toNanos();while(!Files.exists(output.resolve("stop"))&&System.nanoTime()<deadline)Thread.sleep(200);
        }
    }
}
