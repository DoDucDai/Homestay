package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.booking.BookingOwnership;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.util.*;
import java.util.regex.Pattern;
import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api")
public class RoomReviewController {
    @org.springframework.beans.factory.annotation.Value("${homestay.upgrade.enabled:true}")
    private boolean upgradeEnabled=true;
    private static final String OWN="/guest/bookings/{bookingId}/review";
    private static final String ADMIN="/admin/reviews";
    private static final Pattern CONTACT=Pattern.compile("[@＠]|(?:\\p{Nd}[\\s.()\\p{Pd}+/]*){8,}");
    static String publicText(Map<String,Object> body,String key) {
        String text=Input.text(body,key,1000,true,null).strip();
        if(text.isBlank())throw ApiErrors.invalid("Vui lòng nhập nội dung.");
        if(CONTACT.matcher(text).find())throw ApiErrors.invalid("Hãy bỏ số điện thoại và email khỏi nội dung công khai.");
        return text;
    }

    private List<Map<String,Object>> withImages(Connection c,List<Map<String,Object>> reviews,boolean admin)throws SQLException{
        return upgradeEnabled?ReviewImages.attach(c,reviews,admin):reviews;
    }

    @GetMapping(OWN)
    public Map<String,Object> own(@AuthenticationPrincipal AppUser actor,@PathVariable int bookingId) {
        int owner=BookingOwnership.userId(actor);
        return transaction(c->{
            String photos=upgradeEnabled?"(SELECT COUNT(*) FROM dbo.ReviewImages i WHERE i.review_id=v.review_id)":"0";
            var row=one(c,"SELECT "+photos+" AS photoCount,"+"""
                b.status,v.rating,v.review_text AS [comment],v.reply,v.is_visible AS visible
                FROM dbo.Bookings b LEFT JOIN dbo.RoomReviews v ON v.booking_id=b.booking_id
                WHERE b.booking_id=? AND b.booker_user_id=?
                """,Input.id(bookingId),owner);
            if(row==null)throw BookingOwnership.missing();
            if(!"CheckedOut".equals(row.get("status")))conflict("STAY_NOT_COMPLETE","Bạn có thể đánh giá sau khi trả phòng.");
            return row;
        });
    }

    @PostMapping(OWN)
    public Map<String,Object> create(@AuthenticationPrincipal AppUser actor,@PathVariable int bookingId,
                                     @RequestBody Map<String,Object> body) {
        fields(body,"rating","comment");
        int rating=Input.integer(body,"rating",1,5);
        String text=publicText(body,"comment");
        return transaction(c->{
            // Serialize submissions on the owned booking and keep a unique constraint as a second guard.
            var booking=lock(c,bookingId,actor,false);
            if(!"CheckedOut".equals(booking.get("status")))conflict("STAY_NOT_COMPLETE","Bạn có thể đánh giá sau khi trả phòng.");
            if(one(c,"SELECT review_id FROM dbo.RoomReviews WHERE booking_id=?",bookingId)!=null)
                conflict("ALREADY_REVIEWED","Bạn đã đánh giá lần lưu trú này.");
            update(c,"INSERT dbo.RoomReviews(booking_id,room_id,rating,review_text) VALUES(?,?,?,?)",
                    bookingId,number(booking,"room_id"),rating,text);
            return Map.of("success",true,"rating",rating,"comment",text,"visible",true);
        });
    }

    // Return aggregates only for rendered rooms. Neither contact data nor booking identifiers are public.
    static void ratings(Connection c,List<Map<String,Object>> rooms)throws SQLException {
        for(int start=0;start<rooms.size();start+=500) {
            var byId=new HashMap<Integer,Map<String,Object>>();
            for(var room:rooms.subList(start,Math.min(start+500,rooms.size()))) {
                room.put("reviewCount",0);
                byId.put(number(room,"roomId"),room);
            }
            var query="""
                SELECT room_id,COUNT(*) AS total,CAST(AVG(CAST(rating AS DECIMAL(4,2))) AS DECIMAL(3,1)) AS score
                FROM dbo.RoomReviews WHERE is_visible=1 AND room_id IN (
                """+String.join(",",Collections.nCopies(byId.size(),"?"))+") GROUP BY room_id";
            for(var stat:rows(c,query,byId.keySet().toArray())) {
                var room=byId.get(number(stat,"room_id"));
                room.put("reviewCount",stat.get("total"));
                room.put("averageRating",stat.get("score"));
            }
        }
    }

    @GetMapping("/public/rooms/{roomId}/reviews")
    public List<Map<String,Object>> published(@PathVariable int roomId,@RequestParam(required=false) Integer beforeId) {
        String cursor=beforeId==null?"":" AND v.review_id<"+Input.id(beforeId);
        return transaction(c->withImages(c,rows(c,"""
            SELECT TOP (10) v.review_id AS reviewId,v.rating,v.review_text AS [comment],v.reply,
                   CONVERT(char(10),DATEADD(hour,7,v.created_at_utc),23) AS reviewDate
            FROM dbo.RoomReviews v JOIN dbo.Rooms r ON r.room_id=v.room_id
            JOIN dbo.Properties p ON p.property_id=r.property_id
            WHERE v.room_id=? AND v.is_visible=1 AND p.accepting_bookings=1 AND r.status<>N'Bảo trì'
            """+cursor+" ORDER BY v.review_id DESC",Input.id(roomId)),false));
    }

    @GetMapping(ADMIN)
    public List<Map<String,Object>> manage(@RequestParam(required=false) Integer beforeId,
            @RequestParam(required=false) Integer propertyId,@RequestParam(defaultValue="all") String filter) {
        String conditions=switch(filter) {
            case "all"->"";
            case "hidden"->" AND v.is_visible=0";
            case "visible"->" AND v.is_visible=1";
            case "unanswered"->" AND v.is_visible=1 AND v.reply IS NULL";
            default->throw ApiErrors.invalid("Bộ lọc đánh giá không hợp lệ.");
        };
        String where=conditions+(beforeId==null?"":" AND v.review_id<"+Input.id(beforeId))
                +(propertyId==null?"":" AND r.property_id="+Input.id(propertyId));
        return transaction(c->withImages(c,rows(c,"""
            SELECT TOP (20) v.review_id AS reviewId,v.rating,v.review_text AS [comment],v.reply,v.is_visible AS visible,
                   v.revision,r.room_code AS roomCode,r.room_name AS roomName,p.property_name AS propertyName,
                   CONVERT(char(10),DATEADD(hour,7,v.created_at_utc),23) AS reviewDate,
                   (SELECT TOP(1) reason FROM dbo.RoomReviewModeration m WHERE m.review_id=v.review_id
                    ORDER BY action_id DESC) AS lastReason
            FROM dbo.RoomReviews v JOIN dbo.Rooms r ON r.room_id=v.room_id
            JOIN dbo.Properties p ON p.property_id=r.property_id WHERE 1=1
            """+where+" ORDER BY v.review_id DESC"),true));
    }

    @PutMapping(ADMIN+"/{id}/reply")
    public Map<String,Object> reply(@AuthenticationPrincipal AppUser actor,@PathVariable int id,
                                     @RequestBody Map<String,Object> body) {
        admin(actor);
        fields(body,"reply","revision");
        String text=publicText(body,"reply");
        int revision=Input.integer(body,"revision",1,Integer.MAX_VALUE);
        return transaction(c->{
            int changed=update(c,"UPDATE dbo.RoomReviews SET reply=?,replied_by=?,revision=revision+1 WHERE review_id=? AND revision=?",
                    text,actor.userId(),Input.id(id),revision);
            return updated(changed,revision);
        });
    }

    @PutMapping(ADMIN+"/{id}/visibility")
    public Map<String,Object> visibility(@AuthenticationPrincipal AppUser actor,@PathVariable int id,
                                         @RequestBody Map<String,Object> body) {
        admin(actor);
        fields(body,"visible","reason","revision");
        if(!(body.get("visible") instanceof Boolean visible))throw ApiErrors.invalid("Chọn trạng thái nhận xét.");
        String reason=Input.text(body,"reason",300,true,null).strip();
        if(reason.isBlank())throw ApiErrors.invalid("Nhập lý do thay đổi.");
        int revision=Input.integer(body,"revision",1,Integer.MAX_VALUE);
        return transaction(c->{
            int changed=update(c,"UPDATE dbo.RoomReviews SET is_visible=?,revision=revision+1 WHERE review_id=? AND revision=? AND is_visible<>?",
                    visible,Input.id(id),revision,visible);
            var result=updated(changed,revision);
            update(c,"INSERT dbo.RoomReviewModeration(review_id,actor_id,is_visible,reason) VALUES(?,?,?,?)",
                    id,actor.userId(),visible,reason);
            return result;
        });
    }

    private static Map<String,Object> updated(int changed,int revision) {
        if(changed!=1)conflict("REVIEW_CHANGED","Đánh giá đã thay đổi. Tải lại trước khi sửa tiếp.");
        return Map.of("success",true,"revision",revision+1);
    }
}
