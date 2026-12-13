package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.db.DBConnection;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api")
public class RoomPhotoController {
    private static final String PATH="/admin/rooms/{roomId}/photos";
    private static final String META="SELECT room_id AS roomId,photo_id AS photoId,caption FROM dbo.RoomPhotos ";
    private static final String ORDER=" ORDER BY room_id,sort_order,photo_id";

    // The first item is always the cover. Load metadata in batches, never blobs on search / list pages.
    static void attach(Connection c,List<Map<String,Object>> rooms,boolean coversOnly) throws SQLException {
        for(int start=0;start<rooms.size();start+=500) {
            Map<Integer,Map<String,Object>> byId=new HashMap<>();
            for(var room:rooms.subList(start,Math.min(start+500,rooms.size())))byId.put(number(room,"roomId"),room);
            String params=String.join(",",Collections.nCopies(byId.size(),"?"));
            Map<Integer,List<Map<String,Object>>> groups=new HashMap<>();
            String query=META+"WHERE room_id IN ("+params+")"+(coversOnly?" AND sort_order=0":"")+ORDER;
            for(var photo:rows(c,query,byId.keySet().toArray())){
                int room=number(photo,"roomId");
                photo.put("url","/api/public/room-photos/"+photo.get("photoId"));
                photo.put("source","property");
                groups.computeIfAbsent(room, _ -> new ArrayList<>()).add(photo);
            }
            groups.forEach((id,photos)->{
                if(coversOnly)byId.get(id).put("coverPhoto",photos.getFirst());
                else byId.get(id).put("photos",photos);
            });
        }
    }

    @GetMapping(value="/public/room-photos/{id}",produces=MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> image(@PathVariable int id,@RequestParam(defaultValue="false") boolean thumb) {
        String column=thumb?"thumbnail":"full_image";
        try(var c=DBConnection.getConnection();var s=c.prepareStatement("SELECT "+column+" FROM dbo.RoomPhotos WHERE photo_id=?")){
            s.setInt(1,Input.id(id));
            try(var rs=s.executeQuery()){
                if(!rs.next())return ResponseEntity.notFound().build();
                return ResponseEntity.ok().contentType(Objects.requireNonNull(MediaType.IMAGE_JPEG)).cacheControl(CacheControl.noCache()).body(rs.getBytes(1));
            }
        }catch(SQLException e){throw ApiErrors.databaseFailure(e);}
    }

    private static Map<String,Object> album(Connection c,int room) throws SQLException {
        var photos=rows(c,META+"WHERE room_id=?"+ORDER,room);
        return Map.of("success",true,"photos",photos,"revision",hash(GuestQuoteService.encode(photos)));
    }

    @GetMapping(PATH)
    public Map<String,Object> list(@PathVariable int roomId) {
        return transaction(c->{
            if(one(c,"SELECT room_id FROM dbo.Rooms WHERE room_id=?",Input.id(roomId))==null)
                throw ApiErrors.notFound("Không tìm thấy phòng.");
            return album(c,roomId);
        });
    }

    @PostMapping(value=PATH,consumes={"image/jpeg","image/png"})
    public Map<String,Object> upload(@PathVariable int roomId,HttpServletRequest request) throws IOException {
        Input.id(roomId);
        if(request.getContentLengthLong()>RoomImage.LIMIT)throw ApiErrors.invalid("Mỗi ảnh tối đa 5 MB.");
        var image=RoomImage.read(request.getInputStream());
        return transaction(c->{
            RoomSchedule.lockRoom(c,roomId);
            int count=number(one(c,"SELECT COUNT(*) AS n FROM dbo.RoomPhotos WHERE room_id=?",roomId),"n");
            if(count>=10)conflict("PHOTO_LIMIT","Mỗi phòng tối đa 10 ảnh. Hãy gỡ bớt ảnh trước.");
            try(var s=c.prepareStatement("INSERT dbo.RoomPhotos(room_id,sort_order,full_image,thumbnail) VALUES(?,?,?,?)")){
                s.setInt(1,roomId);s.setInt(2,count);
                s.setBytes(3,image.full());s.setBytes(4,image.thumb());s.executeUpdate();
            }
            return album(c,roomId);
        });
    }

    // Replace order and captions atomically. An outdated browser must not silently overwrite another edit.
    @PutMapping(PATH)
    public Map<String,Object> edit(@PathVariable int roomId,@RequestBody Map<String,Object> body) {
        fields(body,"revision","photos");
        String revision=Input.text(body,"revision",64,true,null);
        if(!(body.get("photos") instanceof List<?> items) || items.size()>10)throw ApiErrors.invalid("Danh sách ảnh không hợp lệ.");
        var captions=new LinkedHashMap<Integer,String>();
        for(var item:items) {
            if(!(item instanceof Map<?,?> map))throw ApiErrors.invalid("Thông tin ảnh không hợp lệ.");
            var photo=new HashMap<String,Object>();
            photo.put("photoId",map.get("photoId"));photo.put("caption",map.get("caption"));
            int id=Input.integer(photo,"photoId",1,Integer.MAX_VALUE);
            if(captions.put(id,Input.text(photo,"caption",160,false,""))!=null)throw ApiErrors.invalid("Mã ảnh bị lặp.");
        }
        return transaction(c->{
            RoomSchedule.lockRoom(c,Input.id(roomId));
            var current=album(c,roomId);
            checkRevision(current,revision);
            if(((List<?>)current.get("photos")).size()!=items.size())throw ApiErrors.invalid("Cần gửi đủ ảnh của phòng.");
            int index=0;
            for(var entry:captions.entrySet()){
                if(update(c,"UPDATE dbo.RoomPhotos SET sort_order=?,caption=? WHERE room_id=? AND photo_id=?",
                        index++,entry.getValue(),roomId,entry.getKey())!=1)throw ApiErrors.invalid("Ảnh không thuộc phòng đã chọn.");
            }
            return album(c,roomId);
        });
    }

    @DeleteMapping(PATH+"/{id}")
    public Map<String,Object> remove(@PathVariable int roomId,@PathVariable int id,@RequestParam String revision) {
        return transaction(c->{
            RoomSchedule.lockRoom(c,Input.id(roomId));
            checkRevision(album(c,roomId),revision);
            if(update(c,"DELETE FROM dbo.RoomPhotos WHERE room_id=? AND photo_id=?",roomId,Input.id(id))!=1)
                throw ApiErrors.notFound("Ảnh không thuộc phòng đã chọn.");
            update(c,"""
                WITH ranked AS (SELECT sort_order,ROW_NUMBER() OVER(ORDER BY sort_order,photo_id)-1 AS pos
                    FROM dbo.RoomPhotos WHERE room_id=?)
                UPDATE ranked SET sort_order=pos
                """,roomId);
            return album(c,roomId);
        });
    }

    private static void checkRevision(Map<String,Object> album,String revision) {
        if(!revision.equals(album.get("revision")))conflict("ALBUM_CHANGED","Bộ ảnh đã thay đổi. Mở lại để xem phiên bản mới.");
    }
}
