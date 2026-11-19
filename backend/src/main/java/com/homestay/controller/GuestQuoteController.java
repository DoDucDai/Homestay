package com.homestay.controller;

import com.homestay.api.ApiErrors;
import com.homestay.security.AppUser;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/guest/quotes")
public class GuestQuoteController {
    private final GuestQuoteService quotes;
    public GuestQuoteController(GuestQuoteService quotes){this.quotes=quotes;}
    @PostMapping public Map<String,Object> create(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body){return quotes.create(actor,body);}
    @GetMapping("/{id}") public Map<String,Object> detail(@AuthenticationPrincipal AppUser actor,@PathVariable String id){return quotes.detail(actor,id);}
    @PostMapping("/{id}/review") public ResponseEntity<Map<String,Object>> review(@AuthenticationPrincipal AppUser actor,@PathVariable String id,@RequestBody Map<String,Object> body){
        var result=quotes.review(actor,id,body);
        return ResponseEntity.status(result instanceof ApiErrors.Body error?error.status:200).body(result);
    }
}
