package com.homestay.controller;

import com.homestay.api.*;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api/admin/properties")
public class AdminPropertyController {
    @GetMapping
    public List<Map<String,Object>> list() {
        return transaction(c -> rows(c, """
            SELECT property_id AS propertyId, property_name AS propertyName, address AS propertyAddress,
                   contact_phone AS phone, contact_email AS email, accepting_bookings AS acceptingBookings,
                   property_revision AS revision,
                   (SELECT COUNT(*) FROM dbo.Rooms r WHERE r.property_id=p.property_id) AS roomCount
            FROM dbo.Properties p ORDER BY property_id
            """));
    }

    @PostMapping
    public Map<String,Object> create(@RequestBody Map<String,Object> body) {
        fields(body,"propertyName","propertyAddress","phone","email","acceptingBookings");
        return save(null,body);
    }

    @PutMapping("/{id}")
    public Map<String,Object> edit(@PathVariable int id,@RequestBody Map<String,Object> body) {
        fields(body,"propertyName","propertyAddress","phone","email","acceptingBookings","revision");
        return save(Input.id(id),body);
    }

    private Map<String,Object> save(Integer id,Map<String,Object> body) {
        String name=Input.text(body,"propertyName",100,true,null);
        String address=Input.text(body,"propertyAddress",250,true,null);
        String phone=Input.text(body,"phone",20,false,"");
        if(!phone.isEmpty() && !phone.matches("\\+?[0-9]{8,15}"))
            throw ApiErrors.invalid("Số liên hệ cần từ 8 đến 15 chữ số, có thể bắt đầu bằng dấu +.");
        String email=Input.email(Input.text(body,"email",254,false,""));
        if(!(body.get("acceptingBookings") instanceof Boolean open))
            throw ApiErrors.invalid("Chọn trạng thái nhận đặt phòng.");
        return transaction(c -> {
            if(id==null) {
                int next=number(one(c,"SELECT NEXT VALUE FOR dbo.PropertyIds AS id"),"id");
                update(c,"""
                    INSERT dbo.Properties(property_id,property_name,address,contact_phone,contact_email,accepting_bookings)
                    VALUES(?,?,?,?,?,?)
                    """,next,name,address,phone,email,open);
                return Map.of("success",true,"propertyId",next,"revision",1);
            }
            int revision=Input.integer(body,"revision",1,Integer.MAX_VALUE);
            int changed=update(c,"""
                UPDATE dbo.Properties SET property_name=?,address=?,contact_phone=?,contact_email=?,
                    accepting_bookings=?,property_revision=property_revision+1
                WHERE property_id=? AND property_revision=?
                """,name,address,phone,email,open,id,revision);
            if(changed!=1)conflict("PROPERTY_CHANGED","Cơ sở đã thay đổi. Tải lại trang trước khi sửa tiếp.");
            return Map.of("success",true,"propertyId",id,"revision",revision+1);
        });
    }
}
