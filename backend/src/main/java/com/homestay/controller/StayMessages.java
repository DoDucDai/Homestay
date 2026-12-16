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
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="homestay.upgrade.enabled",havingValue="true",matchIfMissing=true)
public class StayMessages {
    private static final String GUEST="/api/guest/plus/stays/{booking}/messages";
    private static final String DESK="/api/desk/plus/messages";
    // Derive closure from the booking, including cancellations made through old clients.
    private static final String SUMMARY="""
        SELECT m.message_id AS id,m.booking_id AS bookingId,m.kind,m.body,m.reply,m.revision,
            CONVERT(char(16),DATEADD(hour,7,m.created_utc),126) AS createdAt,
            CASE WHEN m.kind='Request' AND m.state='Open' AND
                (b.status NOT IN ('Confirmed','CheckedIn') OR b.room_id<>m.room_id)
                THEN 'Closed' ELSE m.state END AS state,
            CASE WHEN m.photo IS NULL THEN 0 ELSE 1 END AS hasPhoto
        """;
    private static final String FROM="""
         FROM dbo.StayMessages m LEFT JOIN dbo.Bookings b ON b.booking_id=m.booking_id
         JOIN dbo.Rooms r ON r.room_id=m.room_id
        """;

    @GetMapping(GUEST)
    public Object mine(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){
        return transaction(c->rows(c,SUMMARY+FROM+" WHERE m.booking_id=? AND b.booker_user_id=? AND m.creator=? ORDER BY m.message_id DESC",
            Input.id(booking),actor.userId(),actor.userId()));
    }

    @GetMapping(DESK)
    public Object desk(@AuthenticationPrincipal AppUser actor,@RequestParam(required=false) Integer propertyId){
        return transaction(c->{
            Integer site=DeskAccess.scope(c,actor,propertyId);
            String scope=site==null?"":" AND r.property_id="+Input.id(site);
            var rooms=rows(c,"SELECT r.room_id AS id,r.room_code AS code,p.property_name AS site FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id=r.property_id WHERE 1=1"+scope+" ORDER BY p.property_name,r.room_code");
            String details=DeskAccess.receptionist(actor)?"":",m.expense_id AS expenseId";
            var messages=rows(c,SUMMARY+",r.room_code AS code,m.room_id AS roomId,m.internal_note AS note"+details+FROM+
                " WHERE m.property_id=r.property_id"+scope+" ORDER BY m.message_id DESC");
            return Map.of("rooms",rooms,"messages",messages);
        });
    }

    @GetMapping(DESK+"/{id}/impact")
    public Object impact(@AuthenticationPrincipal AppUser actor,@PathVariable int id){
        return transaction(c->{
            var m=find(c,actor,id);
            return rows(c,"""
                SELECT booking_id AS bookingId,status,CONVERT(char(16),scheduled_start_at,126) AS starts,
                    CONVERT(char(16),scheduled_end_at,126) AS ends
                FROM dbo.Bookings WHERE room_id=? AND (status IN ('Confirmed','CheckedIn')
                    OR (status='PendingPayment' AND hold_expires_at>DATEADD(hour,7,SYSUTCDATETIME())))
                ORDER BY scheduled_start_at
                """,m.get("room_id"));
        });
    }

    private static Map<String,Object> find(Connection c,AppUser actor,int id)throws SQLException{
        var m=one(c,"SELECT m.room_id,m.property_id,m.state,m.kind,m.expense_id,m.booking_id FROM dbo.StayMessages m WHERE m.message_id=?",Input.id(id));
        if(m==null)throw ApiErrors.notFound("Không thấy phản ánh.");
        DeskAccess.scope(c,actor,number(m,"property_id"));
        DeskAccess.room(c,actor,number(m,"room_id"));
        return m;
    }
    @PostMapping(GUEST)
    public Object send(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body,
                       @RequestHeader(value="Idempotency-Key",required=false) String token){
        key(token);
        fields(body,"kind","body");
        return transaction(c->{
            var b=lock(c,booking,actor,false);
            String kind=Input.oneOf(Input.text(body,"kind",12,true,null),Set.of("Issue","Request"),"Loại phản ánh");
            if(!"CheckedIn".equals(b.get("status"))&&!("Request".equals(kind)&&"Confirmed".equals(b.get("status"))))
                conflict("STAY_CLOSED","Chỉ báo sự cố khi đang ở. Đơn phải còn hiệu lực để gửi yêu cầu.");
            return add(c,actor,booking,number(b,"room_id"),kind,body,token);
        });
    }
    @PostMapping(DESK)
    public Object report(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body,
                         @RequestHeader(value="Idempotency-Key",required=false) String token){
        key(token);
        fields(body,"roomId","body");
        return transaction(c->{
            int room=Input.integer(body,"roomId",1,Integer.MAX_VALUE);
            RoomSchedule.lockRoom(c,room);
            DeskAccess.room(c,actor,room);
            return add(c,actor,null,room,"Issue",body,token);
        });
    }
    private static Object add(Connection c,AppUser actor,Integer booking,int room,String kind,Map<String,Object> body,String token)throws SQLException{
        String text=Input.text(body,"body",500,true,null);
        var prior=one(c,"SELECT message_id AS id,body,kind,booking_id,room_id FROM dbo.StayMessages WITH(UPDLOCK,HOLDLOCK) WHERE creator=? AND request_key=?",actor.userId(),token);
        if(prior!=null){
            if(!Objects.equals(booking,prior.get("booking_id"))||room!=number(prior,"room_id")||!text.equals(prior.get("body"))||!kind.equals(prior.get("kind")))
                conflict("KEY_REUSED","Nội dung gửi lại không khớp.");
            return Map.of("id",prior.get("id"));
        }
        var site=one(c,"SELECT property_id FROM dbo.Rooms WHERE room_id=?",room);
        return Map.of("id",insert(c,"INSERT dbo.StayMessages(booking_id,room_id,property_id,creator,request_key,kind,body) VALUES(?,?,?,?,?,?,?)",
            booking,room,site.get("property_id"),actor.userId(),token,kind,text));
    }
    @PostMapping(value={"/api/guest/plus/issues/{id}/photo",DESK+"/{id}/photo"},consumes={"image/jpeg","image/png"})
    public Object photo(@AuthenticationPrincipal AppUser actor,@PathVariable int id,HttpServletRequest request)throws IOException{
        var image=RoomImage.read(request.getInputStream());
        return transaction(c->{
            boolean guest="customer".equals(actor.role());
            // A desk assignment or the booking's room can change after the report was filed.
            if(!guest)find(c,actor,id);
            String scope=guest?"""
                AND EXISTS (SELECT 1 FROM dbo.Bookings b WITH(HOLDLOCK)
                    WHERE b.booking_id=m.booking_id AND b.booker_user_id=m.creator
                      AND b.room_id=m.room_id AND b.status='CheckedIn')
                """:" AND m.booking_id IS NULL";
            var issue=one(c,"""
                SELECT m.photo FROM dbo.StayMessages m WITH(UPDLOCK,HOLDLOCK)
                WHERE m.message_id=? AND m.creator=? AND m.kind='Issue' AND m.state='Open'
                """+scope,Input.id(id),actor.userId());
            if(issue==null)throw ApiErrors.notFound("Không thể thêm ảnh vào phản ánh này.");
            if(issue.get("photo")==null)
                update(c,"UPDATE dbo.StayMessages SET photo=? WHERE message_id=?",image.full(),id);
            else if(!Arrays.equals(image.full(),(byte[])issue.get("photo")))
                conflict("PHOTO_EXISTS","Phản ánh đã có ảnh khác. Hãy tải lại danh sách.");
            return Map.of("success",true);
        });
    }
    @GetMapping(value=DESK+"/{id}/photo",produces="image/jpeg")
    public ResponseEntity<byte[]> view(@AuthenticationPrincipal AppUser actor,@PathVariable int id){
        return transaction(c->{
            find(c,actor,id);
            var row=one(c,"SELECT photo FROM dbo.StayMessages WHERE message_id=? AND photo IS NOT NULL",id);
            if(row==null)throw ApiErrors.notFound("Không có ảnh.");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body((byte[])row.get("photo"));
        });
    }
    static boolean allowed(boolean issue,String from,String to){
        return issue ? ("Open".equals(from)&&"Working".equals(to)||"Working".equals(from)&&"Resolved".equals(to))
            : "Open".equals(from)&&Set.of("Accepted","Rejected").contains(to);
    }
    @PutMapping(DESK+"/{id}")
    public Object respond(@AuthenticationPrincipal AppUser actor,@PathVariable int id,@RequestBody Map<String,Object> body){
        fields(body,"state","revision","reply","note","expenseId");
        return transaction(c->{
            var m=find(c,actor,id);
            String state=Input.text(body,"state",16,true,null);
            boolean issue="Issue".equals(m.get("kind"));
            if(!allowed(issue,(String)m.get("state"),state))conflict("INVALID_STATE","Trạng thái đã thay đổi. Vui lòng tải lại.");
            if(!issue){
                var stay=DeskAccess.lockStay(c,actor,number(m,"booking_id"));
                if(!Set.of("Confirmed","CheckedIn").contains(stay.get("status"))||!Objects.equals(m.get("room_id"),stay.get("room_id")))
                    conflict("STAY_CLOSED","Yêu cầu đã đóng.");
            }
            if(body.get("expenseId")!=null){
                admin(actor);
                int expense=Input.integer(body,"expenseId",1,Integer.MAX_VALUE);
                if(!issue||one(c,"SELECT expense_id FROM dbo.OperatingExpenses WITH(UPDLOCK,HOLDLOCK) WHERE expense_id=? AND property_id=? AND category='Maintenance' AND voided=0",expense,m.get("property_id"))==null
                    ||one(c,"SELECT message_id FROM dbo.StayMessages WHERE expense_id=? AND message_id<>?",expense,id)!=null)
                    throw ApiErrors.invalid("Chọn khoản bảo trì chưa liên kết tại đúng cơ sở.");
            }
            int changed=update(c,"""
                UPDATE dbo.StayMessages SET state=?,reply=?,internal_note=?,expense_id=COALESCE(?,expense_id),updated_by=?,revision=revision+1
                WHERE message_id=? AND revision=?
                """,state,Input.text(body,"reply",500,true,null),Input.text(body,"note",500,false,""),body.get("expenseId"),actor.userId(),id,Input.integer(body,"revision",1,Integer.MAX_VALUE));
            if(changed!=1)conflict("STALE","Nội dung đã được cập nhật. Vui lòng tải lại.");
            return Map.of("success",true);
        });
    }
}
