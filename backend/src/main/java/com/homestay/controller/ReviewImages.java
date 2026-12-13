package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

import org.springframework.http.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;

@RestController
@RequestMapping("/api")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="homestay.upgrade.enabled",havingValue="true",matchIfMissing=true)
public class ReviewImages {
    private static final String PATH="/guest/plus/reviews/{booking}/photos";
    private static final String PUBLIC="""
        FROM dbo.RoomReviews v JOIN dbo.Rooms r ON r.room_id=v.room_id
        JOIN dbo.Properties p ON p.property_id=r.property_id
        WHERE v.is_visible=1 AND r.status<>N'Bảo trì' AND p.accepting_bookings=1
        """;
    @PostMapping(value=PATH,consumes={"image/jpeg","image/png"})
    public Object upload(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,HttpServletRequest request)throws IOException{
        var photo=RoomImage.read(request.getInputStream()).full();
        return transaction(c->{
            var stay=lock(c,booking,actor,false);
            var review=one(c,"SELECT review_id FROM dbo.RoomReviews WHERE booking_id=? AND is_visible=1",booking);
            if(review==null||!"CheckedOut".equals(stay.get("status")))throw ApiErrors.invalid("Cần có đánh giá sau khi trả phòng.");
            int reviewId=number(review,"review_id");
            var list=rows(c,"SELECT image_id,image_bytes FROM dbo.ReviewImages WHERE review_id=?",reviewId);
            for(var image:list)if(Arrays.equals(photo,(byte[])image.get("image_bytes")))return Map.of("count",list.size());
            if(list.size()>=3)throw ApiErrors.invalid("Mỗi đánh giá tối đa 3 ảnh.");
            update(c,"INSERT dbo.ReviewImages(review_id,slot,image_bytes) VALUES(?,?,?)",reviewId,list.size()+1,photo);
            return Map.of("count",list.size()+1);
        });
    }

    static List<Map<String,Object>> attach(Connection c,List<Map<String,Object>> reviews,boolean admin)throws SQLException{
        if(reviews.isEmpty())return reviews;
        var byId=new HashMap<Integer,List<Map<String,Object>>>();
        for(var review:reviews)byId.put(number(review,"reviewId"),new ArrayList<>());
        String sql="SELECT image_id AS id,review_id AS reviewId"+(admin?",approved,revision":"")+
            " FROM dbo.ReviewImages WHERE "+(admin?"":"approved=1 AND ")+"review_id IN ("+
            String.join(",",Collections.nCopies(byId.size(),"?"))+") ORDER BY slot";
        for(var image:rows(c,sql,byId.keySet().toArray()))byId.get(number(image,"reviewId")).add(image);
        for(var review:reviews){
            var images=byId.get(number(review,"reviewId"));
            if(admin || !images.isEmpty())review.put("images",images);
        }
        return reviews;
    }

    @GetMapping(value="/public/review-images/{id}",produces="image/jpeg")
    public ResponseEntity<byte[]> publicImage(@PathVariable int id){
        return image(id," AND approved=1 AND review_id IN (SELECT v.review_id "+PUBLIC+")");
    }
    @GetMapping(value="/admin/plus/review-images/{id}",produces="image/jpeg")
    public ResponseEntity<byte[]> adminImage(@PathVariable int id){return image(id,"");}
    private ResponseEntity<byte[]> image(int id,String extra){
        return transaction(c->{
            var row=one(c,"SELECT image_bytes FROM dbo.ReviewImages WHERE image_id=?"+extra,Input.id(id));
            if(row==null)throw ApiErrors.notFound("Không có ảnh.");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body((byte[])row.get("image_bytes"));
        });
    }

    @PutMapping("/admin/plus/review-images/{id}")
    public Object moderate(@AuthenticationPrincipal AppUser actor,@PathVariable int id,@RequestBody Map<String,Object> body){
        admin(actor);
        fields(body,"approved","revision");
        if(!(body.get("approved") instanceof Boolean approved))throw ApiErrors.invalid("Chọn trạng thái ảnh.");
        return transaction(c->{
            if(update(c,"UPDATE dbo.ReviewImages SET approved=?,revision=revision+1,moderated_by=? WHERE image_id=? AND revision=?",
                approved,actor.userId(),Input.id(id),Input.integer(body,"revision",1,Integer.MAX_VALUE))!=1)
                conflict("PHOTO_CHANGED","Ảnh vừa thay đổi. Tải lại danh sách.");
            return Map.of("success",true);
        });
    }

    // Counts of mentions, never claims of sentiment or verified amenities.
    @GetMapping("/public/rooms/{roomId}/insights")
    public Object insights(@PathVariable int roomId){
        return transaction(c->{
            var stats=one(c,"""
                SELECT COUNT(*) AS samples,COUNT(CASE WHEN v.rating>=4 THEN 1 END) AS positive,
                    COUNT(CASE WHEN LOWER(v.review_text) LIKE N'%yên tĩnh%' THEN 1 END) AS quiet,
                    COUNT(CASE WHEN LOWER(v.review_text) LIKE N'%ồn ào%' OR LOWER(v.review_text) LIKE N'%tiếng ồn%' THEN 1 END) AS noise,
                    COUNT(CASE WHEN LOWER(v.review_text) LIKE N'%sạch%' OR LOWER(v.review_text) LIKE N'%vệ sinh%' THEN 1 END) AS cleanliness
                """+PUBLIC+" AND v.room_id=?",Input.id(roomId));
            if(number(stats,"samples")<5)return Map.of("samples",stats.get("samples"));
            return stats;
        });
    }
}
