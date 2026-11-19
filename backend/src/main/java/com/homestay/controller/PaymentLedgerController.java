package com.homestay.controller;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api")
public final class PaymentLedgerController {
    private final PaymentLedger ledger;
    public PaymentLedgerController(PaymentLedger ledger){this.ledger=ledger;}
    @PostMapping("/bookings/{booking}/reconcile") public Map<String,Object> reconcile(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body){return ledger.reconcile(actor,booking,body);}
    @GetMapping("/bookings/{booking}/ledger") public Map<String,Object> adminRead(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){return ledger.read(actor,booking,true);}
    @GetMapping("/guest/bookings/{booking}/ledger") public Map<String,Object> guestRead(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){return ledger.read(actor,booking,false);}
    @PostMapping("/bookings/{booking}/payment-intents") public Map<String,Object> adminCreate(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body,@RequestHeader(value="Idempotency-Key",required=false) String key){return ledger.create(actor,booking,body,key,true);}
    @PostMapping("/guest/bookings/{booking}/payment-intents") public Map<String,Object> guestCreate(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body,@RequestHeader(value="Idempotency-Key",required=false) String key){return ledger.create(actor,booking,body,key,false);}
    @PostMapping("/bookings/{booking}/payment-intents/{id}/confirm") public Map<String,Object> confirm(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable String id,@RequestBody Map<String,Object> body){return ledger.confirm(actor,booking,id,body);}
    @PostMapping("/bookings/{booking}/payment-intents/{id}/cancel") public Map<String,Object> adminCancel(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable String id){return ledger.cancel(actor,booking,id,true);}
    @PostMapping("/guest/bookings/{booking}/payment-intents/{id}/cancel") public Map<String,Object> guestCancel(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable String id){return ledger.cancel(actor,booking,id,false);}
}
