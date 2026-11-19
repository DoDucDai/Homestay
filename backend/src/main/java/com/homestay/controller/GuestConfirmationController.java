package com.homestay.controller;
import com.homestay.api.ApiErrors;
import com.homestay.security.AppUser;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/api/guest/bookings")
public final class GuestConfirmationController {
    private final GuestConfirmationService confirmations;
    public GuestConfirmationController(GuestConfirmationService confirmations){this.confirmations=confirmations;}
    @PostMapping public ResponseEntity<Map<String,Object>> confirm(@AuthenticationPrincipal AppUser actor,@RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody Map<String,Object> body){
        var result=confirmations.confirm(actor,body,key);return ResponseEntity.status(result instanceof ApiErrors.Body error?error.status:200).body(result);
    }
    @PostMapping("/{id}/cancel-hold") public Map<String,Object> cancel(@AuthenticationPrincipal AppUser actor,@PathVariable int id){return confirmations.cancel(actor,id);}
}
