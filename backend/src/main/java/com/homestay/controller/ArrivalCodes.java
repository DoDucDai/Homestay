package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.http.ResponseEntity;
import org.springframework.http.CacheControl;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.security.SecureRandom;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api")
public class ArrivalCodes {
    private static final SecureRandom RANDOM=new SecureRandom();
    private final Clock clock;
    public ArrivalCodes(Clock clock){this.clock=clock;}

    static String token(){
        byte[] bytes=new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private int eligible(Connection c,Map<String,Object> stay)throws SQLException{
        if(!"Confirmed".equals(stay.get("status")) || stay.get("actual_checkin_at")!=null ||
                StayTiming.arrivalWindow(c,number(stay,"booking_id")).overdue(HourlyStay.now(clock)))
            conflict("ARRIVAL_UNAVAILABLE","Đơn đã thay đổi hoặc không còn trong thời gian chờ nhận phòng.");
        return number(one(c,"SELECT property_id FROM dbo.Rooms WITH(HOLDLOCK) WHERE room_id=?",stay.get("room_id")),"property_id");
    }

    @PostMapping("/guest/bookings/{id}/arrival-code")
    public ResponseEntity<Map<String,Object>> issue(@AuthenticationPrincipal AppUser actor,@PathVariable int id){
        return transaction(c->{
            var stay=lock(c,id,actor,false);
            int property=eligible(c,stay);
            String code=token();
            var end=utc(clock).toLocalDateTime().plusMinutes(2);
            update(c,"DELETE FROM dbo.ArrivalCodes WHERE booking_id=?",id);
            update(c,"""
                INSERT dbo.ArrivalCodes(booking_id,token_hash,room_id,property_id,owner_id,stay_revision,expires_at_utc)
                VALUES(?,?,?,?,?,?,?)
                """,id,hash(code),stay.get("room_id"),property,actor.userId(),stay.get("stay_revision"),Timestamp.valueOf(end));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.<String,Object>of(
                "token",code,"expiresAt",end.toInstant(ZoneOffset.UTC).toString(),"issuedAt",clock.instant().toString()));
        });
    }

    static boolean matches(Map<String,Object> code,Map<String,Object> stay,int property,LocalDateTime now){
        return code!=null && now.isBefore(time(code,"expires_at_utc"))
            && number(code,"property_id")==property && Objects.equals(code.get("owner_id"),stay.get("booker_user_id"))
            && number(code,"room_id")==number(stay,"room_id") && number(code,"stay_revision")==number(stay,"stay_revision");
    }

    private static ApiProblem invalid(){
        return new ApiProblem(409,"ARRIVAL_CODE_INVALID","Mã không đúng, đã dùng hoặc đã hết hạn. Hãy xin mã mới hoặc nhập mã đơn.");
    }

    @PostMapping("/desk/arrival-lookup")
    public Map<String,Object> find(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body){
        fields(body,"token","reference","propertyId");
        boolean scan=body.containsKey("token");
        if(scan==body.containsKey("reference"))throw invalid();
        String value=Input.text(body,scan?"token":"reference",32,true,null);
        Integer scope=body.get("propertyId")==null?null:Input.integer(body,"propertyId",1,Integer.MAX_VALUE);
        return transaction(c->{
            int id;
            if(scan){
                if(!value.matches("[a-f0-9]{32}"))throw invalid();
                var row=one(c,"SELECT booking_id FROM dbo.ArrivalCodes WHERE token_hash=?",hash(value));
                if(row==null)throw invalid();
                id=number(row,"booking_id");
            }else if(value.matches("(?i)(BK)?[1-9][0-9]{0,9}")){
                id=Input.integer(Map.of("id",value.replaceFirst("(?i)^BK","")),"id",1,Integer.MAX_VALUE);
            }else{
                var row=one(c,"SELECT booking_id FROM dbo.GuestBookingReservations WHERE reference=?",value.toUpperCase(Locale.ROOT));
                if(row==null)throw invalid();
                id=number(row,"booking_id");
            }
            var stay=DeskAccess.lockStay(c,actor,id);
            int property=eligible(c,stay);
            if(scope!=null && property!=scope)conflict("ARRIVAL_PROPERTY","Đơn thuộc cơ sở khác với bộ lọc đang chọn.");
            if(scan){
                var code=one(c,"SELECT * FROM dbo.ArrivalCodes WITH(UPDLOCK,HOLDLOCK) WHERE booking_id=? AND token_hash=?",id,hash(value));
                if(!matches(code,stay,property,utc(clock).toLocalDateTime()))throw invalid();
                update(c,"DELETE FROM dbo.ArrivalCodes WHERE booking_id=?",id);
            }
            return Map.of("bookingId",id,"revision",stay.get("stay_revision"));
        });
    }
}
