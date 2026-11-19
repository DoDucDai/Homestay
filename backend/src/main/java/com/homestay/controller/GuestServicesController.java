package com.homestay.controller;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api")
public final class GuestServicesController {
    private final GuestServices services;
    public GuestServicesController(GuestServices services){this.services=services;}
    @GetMapping("/public/services") public List<Map<String,Object>> catalog(@RequestParam int roomId){return services.catalog(roomId);}
    @GetMapping("/services/{id}/guest-policy") public Map<String,Object> policy(@PathVariable int id){return services.readPolicy(id);}
    @PutMapping("/services/{id}/guest-policy") public Map<String,Object> save(@AuthenticationPrincipal AppUser actor,@PathVariable int id,@RequestBody Map<String,Object> body){return services.savePolicy(actor,id,body);}
    @GetMapping("/guest/bookings/{booking}/service-requests") public Map<String,Object> list(@AuthenticationPrincipal AppUser actor,@PathVariable int booking){return services.list(actor,booking,false,null);}
    @PostMapping("/guest/bookings/{booking}/service-requests") public Map<String,Object> create(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body,@RequestHeader(value="Idempotency-Key",required=false) String key){return services.create(actor,booking,body,key);}
    @PostMapping("/guest/bookings/{booking}/service-requests/{id}/cancel") public Map<String,Object> cancel(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable int id,@RequestBody Map<String,Object> body){return services.transition(actor,booking,id,body,false);}
    @GetMapping("/bookings/{booking}/service-requests") public Map<String,Object> adminList(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestParam(required=false) Integer request){return services.list(actor,booking,true,request);}
    @PostMapping("/bookings/{booking}/service-requests/{id}/status") public Map<String,Object> status(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable int id,@RequestBody Map<String,Object> body){return services.transition(actor,booking,id,body,true);}
}
