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
    private final GuestSearchMetrics metrics;
    public GuestQuoteController(GuestQuoteService quotes,GuestSearchMetrics metrics){this.quotes=quotes;this.metrics=metrics;}
    @PostMapping public Map<String,Object> create(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body,
            @RequestParam(value="from",required=false) String source,
            @RequestHeader(value="Idempotency-Key",required=false) String key){
        var result=quotes.create(actor,body);
        if(result.get("room") instanceof Map<?,?> room && result.get("quoteId")!=null){
            String identity=key!=null&&key.matches("[a-zA-Z0-9_-]{16,80}")?actor.userId()+"/"+key:result.get("quoteId").toString();
            metrics.track("Quote",identity,((Number)room.get("propertyId")).intValue());
        }
        if("alternative".equals(source)&&result.get("quoteId")!=null)metrics.alternativeQuote();
        return result;
    }
    @GetMapping("/{id}") public Map<String,Object> detail(@AuthenticationPrincipal AppUser actor,@PathVariable String id){return quotes.detail(actor,id);}
    @PostMapping("/{id}/review") public ResponseEntity<Map<String,Object>> review(@AuthenticationPrincipal AppUser actor,@PathVariable String id,@RequestBody Map<String,Object> body){
        var result=quotes.review(actor,id,body);
        return ResponseEntity.status(result instanceof ApiErrors.Body error?error.status:200).body(result);
    }
}
