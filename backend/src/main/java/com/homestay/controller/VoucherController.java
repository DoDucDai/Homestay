package com.homestay.controller;

import com.homestay.api.*;
import org.springframework.web.bind.annotation.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api/admin/vouchers")
public class VoucherController {
    private final Clock clock;
    public VoucherController(Clock clock){ this.clock=clock; }

    @GetMapping
    public List<Map<String,Object>> list(){
        var now=Timestamp.valueOf(HourlyStay.now(clock));
        return transaction(c->rows(c,"""
            SELECT v.voucher_id AS voucherId,v.code,v.property_id AS propertyId,p.property_name AS propertyName,
                   v.discount_type AS discountType,v.discount_value AS discountValue,v.max_discount AS maxDiscount,
                   v.min_room_total AS minRoomTotal,CONVERT(char(16),v.starts_at,126) AS startsAt,
                   CONVERT(char(16),v.ends_at,126) AS endsAt,v.total_limit AS totalLimit,v.account_limit AS accountLimit,
                   v.enabled,v.revision,stats.held,stats.usedCount,stats.released
            FROM dbo.Vouchers v LEFT JOIN dbo.Properties p ON p.property_id=v.property_id
            CROSS APPLY (
                SELECT COUNT(CASE WHEN state='Held' AND hold_until>? THEN 1 END) AS held,
                       COUNT(CASE WHEN state='Used' THEN 1 END) AS usedCount,
                       COUNT(CASE WHEN state='Released' OR (state='Held' AND hold_until<=?) THEN 1 END) AS released
                FROM dbo.VoucherRedemptions WHERE voucher_id=v.voucher_id
            ) stats ORDER BY v.voucher_id DESC
            """,now,now));
    }

    @PostMapping
    public Map<String,Object> create(@RequestBody Map<String,Object> body){return save(null,body);}

    @PutMapping("/{id}")
    public Map<String,Object> edit(@PathVariable int id,@RequestBody Map<String,Object> body){return save(Input.id(id),body);}

    static LocalDateTime date(Map<String,Object> body,String key) {
        try {
            var date=LocalDateTime.parse(Input.text(body,key,16,true,null));
            if (date.getYear()>0) return date;
        } catch (DateTimeException ignored) {}
        throw ApiErrors.invalid("Nhập ngày và giờ Việt Nam hợp lệ đến phút.");
    }

    private Map<String,Object> save(Integer id,Map<String,Object> body){
        fields(body,"code","propertyId","discountType","discountValue","maxDiscount","minRoomTotal","startsAt","endsAt",
                "totalLimit","accountLimit","enabled","revision");
        String code=Vouchers.code(body.get("code"));
        if(code.startsWith("HSR-"))throw ApiErrors.invalid("Mã HSR- do hệ thống điểm cấp riêng, không thể chỉnh sửa.");
        Integer property=body.get("propertyId")==null?null:Input.integer(body,"propertyId",1,Integer.MAX_VALUE);
        String type=Input.oneOf(Input.text(body,"discountType",10,true,null),Set.of("Percent","Fixed"),"Loại giảm giá");
        long value=Input.money(body,"discountValue",true),minimum=Input.money(body,"minRoomTotal",false);
        Long cap="Percent".equals(type)?Input.money(body,"maxDiscount",true):null;
        if (cap!=null && value>100) throw ApiErrors.invalid("Phần trăm giảm phải từ 1 đến 100.");
        if (cap==null && body.get("maxDiscount")!=null) throw ApiErrors.invalid("Giảm cố định không cần nhập mức trần.");
        var start=date(body,"startsAt");
        var end=date(body,"endsAt");
        if (!start.isBefore(end)) throw ApiErrors.invalid("Thời điểm kết thúc phải sau thời điểm bắt đầu.");
        int total=Input.integer(body,"totalLimit",1,Integer.MAX_VALUE),personal=Input.integer(body,"accountLimit",1,total);
        if (!(body.get("enabled") instanceof Boolean enabled)) throw ApiErrors.invalid("Cần chọn trạng thái mã.");
        return transaction(c->{
            if (property!=null) PropertyController.require(c,property);
            var current=one(c,Vouchers.RULE,code);
            if (id==null){
                if (current!=null) conflict("VOUCHER_EXISTS","Mã đã tồn tại. Vui lòng chọn mã khác.");
                int created=insert(c,"""
                    INSERT dbo.Vouchers(code,property_id,discount_type,discount_value,max_discount,min_room_total,
                        starts_at,ends_at,total_limit,account_limit,enabled) VALUES(?,?,?,?,?,?,?,?,?,?,?)
                    """,code,property,type,value,cap,minimum,Timestamp.valueOf(start),Timestamp.valueOf(end),total,personal,enabled);
                return Map.of("success",true,"voucherId",created);
            }
            int revision=Input.integer(body,"revision",1,Integer.MAX_VALUE);
            if (current==null || number(current,"voucherId")!=id || number(current,"revision")!=revision)
                conflict("VOUCHER_CHANGED","Mã đã thay đổi hoặc không khớp. Tải lại danh sách trước khi sửa.");
            var counts=one(c,"""
                SELECT COALESCE(SUM(n),0) AS claimed,COALESCE(MAX(n),0) AS personal FROM (
                    SELECT COUNT(*) AS n FROM dbo.VoucherRedemptions
                    WHERE voucher_id=? AND (state='Used' OR (state='Held' AND hold_until>?)) GROUP BY user_id
                ) usageByUser
                """,id,Timestamp.valueOf(HourlyStay.now(clock)));
            if (number(counts,"claimed")>total || number(counts,"personal")>personal)
                conflict("VOUCHER_LIMIT","Hạn mức mới thấp hơn số lượt đã dùng và đang giữ.");
            update(c,"""
                UPDATE dbo.Vouchers SET property_id=?,discount_type=?,discount_value=?,max_discount=?,min_room_total=?,
                    starts_at=?,ends_at=?,total_limit=?,account_limit=?,enabled=?,revision=revision+1 WHERE voucher_id=?
                """,property,type,value,cap,minimum,Timestamp.valueOf(start),Timestamp.valueOf(end),total,personal,enabled,id);
            return Map.of("success",true,"voucherId",id);
        });
    }
}
