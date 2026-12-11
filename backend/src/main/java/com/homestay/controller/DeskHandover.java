package com.homestay.controller;

import com.homestay.api.ApiErrors;
import com.homestay.api.Input;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api/desk/handover")
final class DeskHandover {
    private final Clock clock;
    private final PaymentLedger ledger;

    DeskHandover(Clock clock, PaymentLedger ledger) { this.clock=clock;this.ledger=ledger; }

    @GetMapping
    List<Map<String,Object>> list(@AuthenticationPrincipal AppUser actor,@RequestParam(required=false) Integer propertyId) {
        return transaction(c->{
            int property=property(c,actor,propertyId);
            var entries=rows(c,"""
                    SELECT TOP (20) h.handover_id AS handoverId, h.note, h.snapshot_json AS snapshot,
                        h.author_user_id AS authorId, u.full_name AS authorName, h.created_at_utc AS createdAt,
                        a.full_name AS acknowledgedBy, h.acknowledged_at_utc AS acknowledgedAt
                    FROM dbo.DeskHandovers h JOIN dbo.Users u ON u.user_id=h.author_user_id
                    LEFT JOIN dbo.Users a ON a.user_id=h.acknowledged_by
                    WHERE h.property_id=? ORDER BY h.handover_id DESC
                    """,property);
            for(var entry:entries){
                entry.put("snapshot",GuestQuoteService.decode((String)entry.get("snapshot")));
                for(String timestamp:List.of("createdAt","acknowledgedAt")){
                    var value=time(entry,timestamp);
                    entry.put(timestamp,value==null?null:value.atOffset(ZoneOffset.UTC).toString());
                }
            }
            return entries;
        });
    }

    @PostMapping
    Map<String,Object> create(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body,
                              @RequestHeader(value="Idempotency-Key",required=false) String requestKey) {
        fields(body,"propertyId","note");
        key(requestKey);
        Integer requested=body.get("propertyId")==null?null:Input.integer(body,"propertyId",1,Integer.MAX_VALUE);
        String note=Input.text(body,"note",1000,false,"");
        return transaction(c->{
            int property=property(c,actor,requested);
            var previous=one(c,"SELECT handover_id,property_id,note FROM dbo.DeskHandovers WITH (UPDLOCK,HOLDLOCK) WHERE author_user_id=? AND request_key=?",actor.userId(),requestKey);
            if(previous!=null){
                if(number(previous,"property_id")!=property||!note.equals(previous.get("note")))conflict("HANDOVER_CHANGED","Nội dung đã thay đổi. Hãy tải lại trước khi bàn giao ca mới.");
                return Map.of("success",true,"handoverId",previous.get("handover_id"));
            }
            int id=insert(c,"INSERT dbo.DeskHandovers(property_id,author_user_id,request_key,note,snapshot_json,created_at_utc) VALUES(?,?,?,?,?,?)",
                    property,actor.userId(),requestKey,note,GuestQuoteService.encode(snapshot(c,property)),utc(clock));
            return Map.of("success",true,"handoverId",id);
        });
    }

    @PostMapping("/{id}/acknowledge")
    Map<String,Object> acknowledge(@AuthenticationPrincipal AppUser actor,@PathVariable int id) {
        Input.id(id);
        return transaction(c->{
            Integer scope=DeskAccess.scope(c,actor,null);
            var entry=one(c,"SELECT property_id,author_user_id,acknowledged_by FROM dbo.DeskHandovers WHERE handover_id=?",id);
            if(entry==null||scope!=null&&number(entry,"property_id")!=scope)throw ApiErrors.notFound("Không tìm thấy biên bản bàn giao.");
            if(number(entry,"author_user_id")==actor.userId())throw ApiErrors.invalid("Người nhận ca phải là tài khoản khác.");
            update(c,"UPDATE dbo.DeskHandovers SET acknowledged_by=?,acknowledged_at_utc=? WHERE handover_id=? AND acknowledged_by IS NULL",actor.userId(),utc(clock),id);
            return Map.of("success",true);
        });
    }

    private int property(Connection c,AppUser actor,Integer requested)throws SQLException {
        Integer property=DeskAccess.scope(c,actor,requested);
        if(property==null)throw ApiErrors.invalid("Chọn cơ sở để xem hoặc chốt bàn giao.");
        PropertyController.require(c,Input.id(property));
        return property;
    }

    private Map<String,Object> snapshot(Connection c,int property)throws SQLException {
        var now=HourlyStay.now(clock);
        var arrivals=rows(c,"""
                SELECT TOP (20) b.booking_id AS bookingId,r.room_code AS roomCode,%1$s AS arrivalAt
                FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id
                WHERE r.property_id=? AND b.status='Confirmed' AND %2$s>? AND %1$s<=?
                ORDER BY %1$s,b.booking_id
                """.formatted(StayTiming.CHECKIN_START,StayTiming.END),property,Timestamp.valueOf(now),Timestamp.valueOf(now.plusHours(24)));
        for(var row:arrivals)row.put("arrivalAt",StayPolicy.iso(time(row,"arrivalAt")));
        var rooms=rows(c,"""
                SELECT TOP (20) r.room_code AS roomCode,h.status FROM dbo.RoomHousekeeping h
                JOIN dbo.Rooms r ON r.room_id=h.room_id WHERE r.property_id=? AND h.status IN ('Dirty','Cleaning')
                ORDER BY r.room_code
                """,property);
        var current=rows(c,"""
                SELECT TOP (20) b.booking_id AS bookingId,r.room_code AS roomCode
                FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id
                WHERE r.property_id=? AND b.status='CheckedIn' ORDER BY b.scheduled_end_at,b.booking_id
                """,property);
        var balances=new ArrayList<Map<String,Object>>();
        for(var row:current){
            var due=amount(ledger.summary(c,number(row,"bookingId")),"balanceDue");
            if(due.signum()>0){row.put("balanceDue",due);balances.add(row);}
        }
        var requests=rows(c,"""
                SELECT TOP (20) b.booking_id AS bookingId,r.room_code AS roomCode,
                    q.total AS pendingRequests FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id
                CROSS APPLY (SELECT (SELECT COUNT(*) FROM dbo.BookingChangeRequests a WHERE a.booking_id=b.booking_id AND a.status IN ('Requested','Quoted'))
                    +(SELECT COUNT(*) FROM dbo.GuestServiceRequests s WHERE s.booking_id=b.booking_id AND s.status IN ('Requested','Accepted')) AS total) q
                WHERE r.property_id=? AND q.total>0 ORDER BY b.booking_id DESC
                """,property);
        return Map.of("arrivals",arrivals,"rooms",rooms,"balances",balances,"requests",requests);
    }
}
