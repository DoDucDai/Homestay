package com.homestay.controller;
import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.homestay.controller.BookingWork.*;
@RestController
@RequestMapping("/api/guest/bookings/{booking}")
public final class GuestStayExtensions {
    private final BookingController bookings;
    private final GuestRoomSearch search;
    private final java.time.Clock clock;
    public GuestStayExtensions(BookingController bookings,GuestRoomSearch search,java.time.Clock clock){
        this.bookings=bookings;this.search=search;this.clock=clock;
    }
    @GetMapping("/room-options")
    public Map<String,Object> roomOptions(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestParam Map<String,String> params){
        return transaction(c->{
            var stay=lock(c,booking,actor,false);
            if(!"Confirmed".equals(stay.get("status")))conflict("CHANGE_NOT_ALLOWED","Chỉ đổi phòng trước nhận phòng.");
            return search.execute(c,params,null,clock,booking);
        });
    }
    @GetMapping("/extension-preview") public Map<String,Object> preview(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestParam String checkoutAt){return transaction(c->{lock(c,booking,actor,false);return bookings.extensionQuote(c,booking,checkoutAt);});}
    @PostMapping("/extend") public Map<String,Object> extend(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body){fields(body,"checkoutAt","expectedStayRevision","expectedAmount","accepted");if(!Boolean.TRUE.equals(body.get("accepted")))throw ApiErrors.invalid("Cần đồng ý báo giá gia hạn.");String end=Input.text(body,"checkoutAt",40,true,null);int revision=Input.integer(body,"expectedStayRevision",0,Integer.MAX_VALUE);long amount=Input.money(body,"expectedAmount",false);return transaction(c->{lock(c,booking,actor,false);return bookings.extendLocked(c,booking,end,revision,amount,actor.userId());});}
}
