package com.homestay.controller;

import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/rooms/{roomId}/guest-details")
public class RoomGuestDetailsController {
    private final RoomGuestDetails details;
    public RoomGuestDetailsController(RoomGuestDetails details){this.details=details;}
    @GetMapping
    public Map<String,Object> get(@AuthenticationPrincipal AppUser actor,@PathVariable int roomId){return details.get(actor,roomId);}
    @PutMapping
    public Map<String,Object> save(@AuthenticationPrincipal AppUser actor,@PathVariable int roomId,@RequestBody Map<String,Object> body){return details.save(actor,roomId,body);}
}
