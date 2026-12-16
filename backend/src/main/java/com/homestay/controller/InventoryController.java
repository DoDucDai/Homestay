package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="homestay.upgrade.enabled",havingValue="true",matchIfMissing=true)
@RequestMapping("/api/admin/plus/inventory")
public class InventoryController {
    @GetMapping
    public Object list(){
        return transaction(c->Map.of(
            "sites",rows(c,"SELECT property_id AS id,property_name AS name FROM dbo.Properties ORDER BY property_name"),
            "rooms",rows(c,"SELECT room_id AS id,room_code AS code,property_id AS site FROM dbo.Rooms ORDER BY room_code"),
            "stock",rows(c,"SELECT property_id AS site,sku,quantity,minimum_qty AS minimum FROM dbo.SupplyStock ORDER BY quantity-minimum_qty,sku"),
            "assets",rows(c,"SELECT tag,label,room_id AS roomId,condition_label AS conditionLabel,revision FROM dbo.RoomAssets ORDER BY tag"),
            "journal",rows(c,"""
                SELECT TOP(100) movement_id AS id,operation,item,delta,origin,destination,old_room AS oldRoom,
                    new_room AS newRoom,reason,CONVERT(char(16),DATEADD(hour,7,created_utc),126) AS createdAt
                FROM dbo.InventoryJournal ORDER BY movement_id DESC
                """)));
    }

    static int after(int before,int qty,String operation){
        long result=switch(operation){
            case "In"->(long)before+qty;
            case "Out","Transfer"->(long)before-qty;
            case "Count"->qty;
            case "Threshold"->before;
            default->throw ApiErrors.invalid("Loại thay đổi không hợp lệ.");
        };
        if(result<0||result>Integer.MAX_VALUE)conflict("STOCK_RANGE","Số lượng tồn không đủ hoặc vượt giới hạn. Hãy tải lại kho.");
        return (int)result;
    }

    private static int stock(Connection c,int site,String sku)throws SQLException{
        PropertyController.require(c,site);
        var row=one(c,"SELECT quantity FROM dbo.SupplyStock WITH(UPDLOCK,HOLDLOCK) WHERE property_id=? AND sku=?",site,sku);
        if(row!=null)return number(row,"quantity");
        update(c,"INSERT dbo.SupplyStock(property_id,sku) VALUES(?,?)",site,sku);
        return 0;
    }
    @PostMapping
    public Object record(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body,
                         @RequestHeader(value="Idempotency-Key",required=false) String token){
        key(token);
        admin(actor);
        fields(body,"operation","item","qty","site","destination","reason","roomId","label","condition","revision","expected");
        String op=Input.text(body,"operation",16,true,null);
        boolean asset="Asset".equals(op);
        String item=Input.text(body,"item",asset?50:80,true,null);
        String reason=Input.text(body,"reason",300,true,null);
        return transaction(c->{
            String fingerprint=hash(GuestQuoteService.encode(body));
            var prior=one(c,"SELECT movement_id AS id,request_hash FROM dbo.InventoryJournal WITH(UPDLOCK,HOLDLOCK) WHERE actor=? AND request_key=?",actor.userId(),token);
            if(prior!=null){
                // Legacy entries cannot prove that every field, including an asset label, matches.
                if(!fingerprint.equals(prior.get("request_hash")))
                    conflict("INVENTORY_REQUEST_CHANGED","Mã yêu cầu đã được sử dụng. Hãy tải lại và kiểm tra nhật ký kho.");
                return Map.of("id",prior.get("id"));
            }
            Integer site=null,target=null,oldRoom=null,room=null;
            String note=reason;
            int delta=0;
            if(asset){
                room=Input.integer(body,"roomId",1,Integer.MAX_VALUE);
                RoomSchedule.lockRoom(c,room);
                var original=one(c,"SELECT room_id,revision FROM dbo.RoomAssets WITH(UPDLOCK,HOLDLOCK) WHERE tag=?",item);
                int version=Input.integer(body,"revision",0,Integer.MAX_VALUE);
                if((original==null?0:number(original,"revision"))!=version)conflict("ASSET_CHANGED","Mã đã tồn tại hoặc tài sản đã thay đổi. Hãy tải lại.");
                String label=Input.text(body,"label",100,true,null),condition=Input.text(body,"condition",100,true,null);
                if(original==null)update(c,"INSERT dbo.RoomAssets(tag,label,room_id,condition_label) VALUES(?,?,?,?)",item,label,room,condition);
                else{
                    oldRoom=number(original,"room_id");
                    update(c,"UPDATE dbo.RoomAssets SET room_id=?,label=?,condition_label=?,revision=revision+1 WHERE tag=?",room,label,condition,item);
                }
                note=condition+" · "+reason;
            }else{
                site=Input.integer(body,"site",1,Integer.MAX_VALUE);
                int qty=Input.integer(body,"qty",Set.of("Count","Threshold").contains(op)?0:1,Integer.MAX_VALUE);
                if("Transfer".equals(op)){
                    target=Input.integer(body,"destination",1,Integer.MAX_VALUE);
                    if(target.equals(site))throw ApiErrors.invalid("Chọn hai kho khác nhau.");
                }
                // Always acquire both stock rows in site order, even for reverse transfers.
                int first=stock(c,target==null?site:Math.min(site,target),item);
                int second=target==null?0:stock(c,Math.max(site,target),item);
                int before=target!=null&&target<site?second:first;
                if("Count".equals(op)&&Input.integer(body,"expected",0,Integer.MAX_VALUE)!=before)
                    conflict("STOCK_CHANGED","Tồn kho đã thay đổi. Kiểm tra lại trước khi kiểm kê.");
                int next=after(before,qty,op);
                delta=next-before;
                if("Threshold".equals(op)){
                    note="Ngưỡng "+qty+" · "+reason;
                    update(c,"UPDATE dbo.SupplyStock SET minimum_qty=? WHERE property_id=? AND sku=?",qty,site,item);
                }else update(c,"UPDATE dbo.SupplyStock SET quantity=? WHERE property_id=? AND sku=?",next,site,item);
                if(target!=null)update(c,"UPDATE dbo.SupplyStock SET quantity=? WHERE property_id=? AND sku=?",
                    after(target<site?first:second,qty,"In"),target,item);
            }
            return Map.of("id",insert(c,"""
                INSERT dbo.InventoryJournal(actor,request_key,request_hash,operation,item,delta,origin,destination,old_room,new_room,reason)
                VALUES(?,?,?,?,?,?,?,?,?,?,?)
                """,actor.userId(),token,fingerprint,op,item,delta,site,target,oldRoom,room,note));
        });
    }
}
