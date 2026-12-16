package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

/** Explicit, complimentary operational exceptions; captured prices and planned times stay intact. */
@RestController
@RequestMapping("/api/bookings/{booking}")
public final class StayOperations {
    private final Clock clock;
    private final PaymentLedger ledger;
    public StayOperations(Clock clock,PaymentLedger ledger){this.clock=clock;this.ledger=ledger;}

    private static Map<String,Object> guestCount(Connection c,int booking) throws SQLException {
        return one(c,"""
            SELECT COALESCE(s.guests,TRY_CONVERT(int,JSON_VALUE(g.accepted_snapshot,'$.guests'))) AS guests
            FROM dbo.Bookings b LEFT JOIN dbo.BookingGuestState s ON s.booking_id=b.booking_id
            LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id WHERE b.booking_id=?
            """,booking);
    }

    @GetMapping("/move-options")
    public List<Map<String,Object>> moveOptions(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){
        return transaction(c->{
            var stay=lock(c,booking,actor,true);
            var now=HourlyStay.now(clock);
            var end=time(stay,"scheduled_end_at");
            var policy=StayPolicy.decode((String)stay.get("pricing_policy_snapshot"));
            if(!"CheckedIn".equals(stay.get("status")) || end==null || !now.isBefore(end) || policy==null)
                return List.of();
            var occupants=guestCount(c,booking);
            String sql="""
                SELECT r.room_id AS roomId,r.room_code AS roomCode,r.room_name AS roomName
                FROM dbo.Rooms current_room JOIN dbo.Rooms r ON r.property_id=current_room.property_id
                JOIN dbo.RoomHousekeeping h ON h.room_id=r.room_id AND h.status='Ready'
                WHERE current_room.room_id=? AND r.room_id<>current_room.room_id AND r.status<>N'Bảo trì'
                    AND r.guest_details_source='confirmed' AND r.guest_details_verified_at_utc IS NOT NULL
                    AND TRY_CONVERT(int,JSON_VALUE(r.guest_details,'$.maxGuests'))>=?
                    AND (h.ready_after_at IS NULL OR h.ready_after_at<=?)
                    AND NOT %s
                ORDER BY r.room_code,r.room_id
                """.formatted(StayTiming.unavailable("r.room_id"));
            try(var query=c.prepareStatement(sql)){
                query.setInt(1,number(stay,"room_id"));
                query.setInt(2,occupants.get("guests")==null?1:number(occupants,"guests"));
                query.setTimestamp(3,Timestamp.valueOf(now));
                StayTiming.bind(query,4,booking,now,end,policy.buffer(),clock);
                var options=new ArrayList<Map<String,Object>>();
                try(var result=query.executeQuery()){
                    while(result.next())options.add(Map.of("roomId",result.getInt("roomId"),
                        "roomCode",result.getString("roomCode"),"roomName",result.getString("roomName")));
                }
                return options;
            }
        });
    }

    @GetMapping("/stay-events")
    public Map<String,Object> history(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){
        admin(actor);return transaction(c->{lock(c,booking,actor,true);return Map.of("success",true,"events",rows(c,"SELECT event_id AS eventId,revision,kind,reason,snapshot,actor_user_id AS actorUserId,created_at_utc AS createdAt FROM dbo.BookingStayEvents WHERE booking_id=? ORDER BY event_id",booking));});
    }

    @PostMapping("/stay-exception")
    public Map<String,Object> apply(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body){
        admin(actor);Input.id(booking);fields(body,"kind","expectedStayRevision","targetRoomId","guests","reason","accepted");
        String kind=Input.oneOf(Input.text(body,"kind",20,true,null),Set.of("EarlyCheckin","RoomMove"),"Ngoại lệ"),reason=Input.text(body,"reason",500,true,null);
        if(!Boolean.TRUE.equals(body.get("accepted")))throw ApiErrors.invalid("Cần xác nhận khách đồng ý giữ nguyên giá và giờ trả đã chốt.");
        int revision=Input.integer(body,"expectedStayRevision",0,Integer.MAX_VALUE);
        int target="RoomMove".equals(kind)?Input.integer(body,"targetRoomId",1,Integer.MAX_VALUE):0;
        int guests="RoomMove".equals(kind)?Input.integer(body,"guests",1,20):0;
        return transaction(c->{
            var located=one(c,"SELECT room_id FROM dbo.Bookings WHERE booking_id=?",booking);if(located==null)throw ApiErrors.notFound("Không tìm thấy đặt phòng.");
            int oldRoom=number(located,"room_id"),newRoom=target==0?oldRoom:target;
            RoomSchedule.lockRoom(c,Math.min(oldRoom,newRoom));if(oldRoom!=newRoom)RoomSchedule.lockRoom(c,Math.max(oldRoom,newRoom));
            var stay=one(c,"SELECT * FROM dbo.Bookings WITH(UPDLOCK,HOLDLOCK) WHERE booking_id=?",booking);
            if(number(stay,"room_id")!=oldRoom||number(stay,"stay_revision")!=revision)conflict("STAY_CHANGED","Đặt phòng vừa thay đổi. Tải lại trước khi tiếp tục.");
            var now=HourlyStay.now(clock);var start=time(stay,"scheduled_start_at");var end=time(stay,"scheduled_end_at");var policy=StayPolicy.decode((String)stay.get("pricing_policy_snapshot"));
            if(start==null||end==null||policy==null||!now.isBefore(end))
                throw new ApiProblem(409,"STAY_UNAVAILABLE","Cần lịch và chính sách đã chốt còn hiệu lực để xử lý ngoại lệ.");
            if(one(c,"SELECT payment_id FROM dbo.Payments WHERE booking_id=?",booking)!=null)conflict("STAY_CLOSED","Đã có bảng kê cuối; không thể đổi lưu trú.");
            var funds=ledger.summary(c,booking);
            ledger.requirePaymentEnvironment(funds);
            if("EarlyCheckin".equals(kind)){
                if(!"Confirmed".equals(stay.get("status"))||!now.isBefore(start))conflict("EARLY_CHECKIN_UNAVAILABLE","Chỉ nhận sớm với đơn đã xác nhận, trước giờ nhận dự kiến.");
                ArrivalProfiles.requireVerified(c,booking);
                if(one(c,"SELECT booking_id FROM dbo.GuestBookingReservations WHERE booking_id=?",booking)!=null&&amount(funds,"balanceDue").signum()>0)conflict("BALANCE_DUE","Đặt phòng trả trước cần thu đủ trước khi giao phòng.");
            }else{
                if(!"CheckedIn".equals(stay.get("status"))||newRoom==oldRoom)conflict("MOVE_UNAVAILABLE","Chỉ chuyển khách đang ở sang phòng khác.");
                var property=one(c,"SELECT property_id FROM dbo.Rooms WHERE room_id=?",oldRoom);
                var room=one(c,"SELECT property_id,guest_details_source,guest_details_verified_at_utc,TRY_CONVERT(int,JSON_VALUE(guest_details,'$.maxGuests')) AS capacity FROM dbo.Rooms WHERE room_id=?",newRoom);
                if(!Objects.equals(property.get("property_id"),room.get("property_id")))throw ApiErrors.invalid("Chỉ chuyển phòng trong cùng cơ sở.");
                var currentGuests=guestCount(c,booking);
                if(currentGuests.get("guests")!=null&&number(currentGuests,"guests")!=guests)throw ApiErrors.invalid("Không thay đổi số khách trong thao tác chuyển phòng; dùng đúng số khách đã chốt.");
                if(!"confirmed".equals(room.get("guest_details_source"))||room.get("guest_details_verified_at_utc")==null||room.get("capacity")==null||number(room,"capacity")<guests)conflict("CAPACITY_UNVERIFIED","Phòng đích cần sức chứa đã xác nhận phù hợp số khách.");
            }
            RoomOperations.requireReady(c,newRoom,clock);
            StayTiming.requireAvailable(c,newRoom,now,end,policy.buffer(),booking,clock);
            var snapshot=new LinkedHashMap<String,Object>();snapshot.put("kind",kind);snapshot.put("previousRoomId",oldRoom);snapshot.put("roomId",newRoom);snapshot.put("scheduledStartAt",StayPolicy.iso(start));snapshot.put("scheduledEndAt",StayPolicy.iso(end));snapshot.put("effectiveAt",StayPolicy.iso(now));snapshot.put("priceUnchanged",true);snapshot.put("agreedTotal",funds.get("total"));snapshot.put("guestConsentRecorded",true);if(guests>0)snapshot.put("guests",guests);
            if("EarlyCheckin".equals(kind))update(c,"UPDATE dbo.Bookings SET actual_checkin_at=?,checked_in_by_user_id=?,status='CheckedIn',stay_revision=stay_revision+1 WHERE booking_id=?",Timestamp.valueOf(now),actor.userId(),booking);
            else{
                update(c,"UPDATE dbo.Bookings SET room_id=?,stay_revision=stay_revision+1 WHERE booking_id=?",newRoom,booking);
                RoomOperations.record(c,oldRoom,booking,actor.userId(),"Dirty",reason,clock);
                update(c,"UPDATE dbo.RoomHousekeeping SET ready_after_at=? WHERE room_id=?",Timestamp.valueOf(now.plusMinutes(policy.cleaning())),oldRoom);
                if(one(c,"SELECT booking_id FROM dbo.BookingGuestState WHERE booking_id=?",booking)==null)update(c,"INSERT dbo.BookingGuestState(booking_id,guests) VALUES(?,?)",booking,guests);
            }
            update(c,"INSERT dbo.BookingStayEvents(booking_id,revision,kind,old_room_id,new_room_id,actor_user_id,reason,snapshot,created_at_utc) VALUES(?,?,?,?,?,?,?,?,?)",booking,revision+1,kind,oldRoom,newRoom,actor.userId(),reason,GuestQuoteService.encode(snapshot),utc(clock));
            RoomSchedule.refresh(c,oldRoom,clock);if(newRoom!=oldRoom)RoomSchedule.refresh(c,newRoom,clock);
            BookingNotices.add(c,booking,"EarlyCheckin".equals(kind)?"Cơ sở đã ghi nhận nhận phòng sớm, giữ nguyên giá và giờ trả đã chốt.":"Cơ sở đã chuyển phòng theo thỏa thuận, giữ nguyên giá và giờ trả đã chốt.",clock);
            return Map.of("success",true,"stayRevision",revision+1,"message","Đã ghi nhận ngoại lệ và lịch sử; giá và giờ trả giữ nguyên.");
        });
    }
}
