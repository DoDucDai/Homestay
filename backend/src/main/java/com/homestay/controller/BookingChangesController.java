package com.homestay.controller;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/api")
public final class BookingChangesController {
    private final BookingChanges changes;private final PaymentRefunds refunds;
    public BookingChangesController(BookingChanges changes,PaymentRefunds refunds){this.changes=changes;this.refunds=refunds;}
    @GetMapping("/guest/bookings/{booking}/change-requests") public Map<String,Object> list(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){return changes.list(actor,booking,false);}
    @GetMapping("/bookings/{booking}/change-requests") public Map<String,Object> adminList(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){return changes.list(actor,booking,true);}
    @PostMapping("/guest/bookings/{booking}/change-requests") public Map<String,Object> create(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body,@RequestHeader(value="Idempotency-Key",required=false) String key){return changes.create(actor,booking,body,key);}
    @PostMapping("/guest/bookings/{booking}/change-requests/{id}/accept") public Map<String,Object> accept(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable int id,@RequestBody Map<String,Object> body){return changes.accept(actor,booking,id,body);}
    @PostMapping("/guest/bookings/{booking}/change-requests/{id}/withdraw") public Map<String,Object> withdraw(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable int id){return changes.withdraw(actor,booking,id);}
    @PostMapping("/bookings/{booking}/change-requests/{id}/proposal") public Map<String,Object> propose(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable int id,@RequestBody Map<String,Object> body){return changes.proposeCancel(actor,booking,id,body);}
    @PostMapping("/bookings/{booking}/desk-cancellation")
    public Map<String,Object> cancelAtDesk(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody Map<String,Object> body) {
        return changes.cancelAtDesk(actor,booking,key,body);
    }
    @PostMapping("/guest/bookings/{booking}/refunds") public Map<String,Object> guestRefund(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body,@RequestHeader(value="Idempotency-Key",required=false) String key){return refunds.request(actor,booking,body,key,false);}
    @PostMapping("/bookings/{booking}/refunds") public Map<String,Object> adminRefund(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body,@RequestHeader(value="Idempotency-Key",required=false) String key){return refunds.request(actor,booking,body,key,true);}
    @PostMapping("/bookings/{booking}/refunds/{id}/resolve") public Map<String,Object> resolveRefund(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable int id,@RequestBody Map<String,Object> body){return refunds.resolve(actor,booking,id,body);}
}
