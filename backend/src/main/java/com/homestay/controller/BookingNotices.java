package com.homestay.controller;
import com.homestay.api.Input;
import com.homestay.booking.BookingOwnership;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import static com.homestay.controller.BookingWork.*;
@RestController
@RequestMapping("/api/guest/notices")
public final class BookingNotices {
    private final Clock clock;
    public BookingNotices(Clock clock){this.clock=clock;}
    static void add(Connection c,int booking,String message,Clock clock)throws SQLException{update(c,"INSERT dbo.BookingNotices(owner_user_id,booking_id,message,created_at_utc) SELECT booker_user_id,booking_id,?,? FROM dbo.Bookings WHERE booking_id=? AND booker_user_id IS NOT NULL",message,utc(clock),booking);}
    @GetMapping public List<Map<String,Object>> list(@AuthenticationPrincipal AppUser actor){int owner=BookingOwnership.userId(actor);return transaction(c->rows(c,"SELECT TOP (100) notice_id AS noticeId,booking_id AS bookingId,message,created_at_utc AS createdAt,read_at_utc AS readAt FROM dbo.BookingNotices WHERE owner_user_id=? ORDER BY notice_id DESC",owner));}
    @PostMapping("/{id}/read") public Map<String,Object> read(@AuthenticationPrincipal AppUser actor,@PathVariable int id){Input.id(id);int owner=BookingOwnership.userId(actor);return transaction(c->{if(update(c,"UPDATE dbo.BookingNotices SET read_at_utc=COALESCE(read_at_utc,?) WHERE notice_id=? AND owner_user_id=?",utc(clock),id,owner)!=1)throw BookingOwnership.missing();return Map.of("success",true);});}
}
