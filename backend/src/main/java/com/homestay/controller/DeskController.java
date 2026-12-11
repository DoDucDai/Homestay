package com.homestay.controller;

import com.homestay.api.ApiErrors;
import com.homestay.api.ApiProblem;
import com.homestay.api.Input;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api/desk")
final class DeskController {
    private final BookingController bookings;
    private final Clock clock;

    DeskController(BookingController bookings, Clock clock) {
        this.bookings=bookings;
        this.clock=clock;
    }

    @GetMapping("/property")
    List<Map<String,Object>> properties(@AuthenticationPrincipal AppUser actor) {
        return transaction(c->{
            var scope=DeskAccess.scope(c,actor,null);
            String sql="SELECT property_id AS propertyId,property_name AS propertyName FROM dbo.Properties";
            return scope==null?rows(c,sql+" ORDER BY property_id"):rows(c,sql+" WHERE property_id=?",scope);
        });
    }

    @GetMapping("/assignments")
    List<Map<String,Object>> assignments(@AuthenticationPrincipal AppUser actor) {
        admin(actor);
        return transaction(c->rows(c,"""
                SELECT u.username,u.full_name AS fullName,d.property_id AS propertyId,p.property_name AS propertyName
                FROM dbo.DeskAssignments d JOIN dbo.Users u ON u.user_id=d.user_id
                JOIN dbo.Properties p ON p.property_id=d.property_id WHERE u.role='receptionist' ORDER BY u.username
                """));
    }

    @PutMapping("/assignments")
    Map<String,Object> assign(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body) {
        admin(actor);
        fields(body,"username","propertyId");
        String username=Input.text(body,"username",50,true,null);
        if(!body.containsKey("propertyId"))throw ApiErrors.invalid("Chọn cơ sở hoặc chọn thu hồi quyền lễ tân.");
        Integer property=body.get("propertyId")==null?null:Input.integer(body,"propertyId",1,Integer.MAX_VALUE);
        return transaction(c->{
            var user=one(c,"SELECT user_id,role FROM dbo.Users WITH (UPDLOCK,HOLDLOCK) WHERE username=?",username);
            if(user==null)throw ApiErrors.notFound("Không tìm thấy tài khoản.");
            if("admin".equals(user.get("role")))throw new ApiProblem(409,"DESK_ADMIN_ACCOUNT","Tài khoản quản trị viên đã có quyền toàn chuỗi.");
            int id=number(user,"user_id");
            var assignment=one(c,"SELECT property_id FROM dbo.DeskAssignments WHERE user_id=?",id);
            if(property==null){
                if(assignment==null&&!"receptionist".equals(user.get("role")))return Map.of("success",true);
                update(c,"DELETE dbo.DeskAssignments WHERE user_id=?",id);
                update(c,"UPDATE dbo.Users SET role='customer',auth_version=auth_version+1 WHERE user_id=?",id);
            } else {
                PropertyController.require(c,property);
                if(assignment!=null&&property.equals(assignment.get("property_id"))&&"receptionist".equals(user.get("role")))return Map.of("success",true);
                if(assignment==null)update(c,"INSERT dbo.DeskAssignments(user_id,property_id,assigned_by,updated_at_utc) VALUES(?,?,?,?)",id,property,actor.userId(),utc(clock));
                else update(c,"UPDATE dbo.DeskAssignments SET property_id=?,assigned_by=?,updated_at_utc=? WHERE user_id=?",property,actor.userId(),utc(clock),id);
                update(c,"UPDATE dbo.Users SET role='receptionist',auth_version=auth_version+1 WHERE user_id=?",id);
            }
            return Map.of("success",true);
        });
    }

    @PostMapping("/bookings")
    Map<String,Object> create(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body) {
        fields(body,"billingUnit","roomId","checkinDate","checkoutDate","checkinAt","checkoutAt",
                "fullName","documentType","documentNumber","phone","note","expectedRoomTotal");
        return bookings.createBooking(body,actor);
    }
}
