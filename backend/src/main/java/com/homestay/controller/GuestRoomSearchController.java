package com.homestay.controller;

import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/public/rooms")
public class GuestRoomSearchController {
    private final GuestRoomSearch search;
    public GuestRoomSearchController(GuestRoomSearch search){this.search=search;}
    @GetMapping("/search")
    public Map<String,Object> search(@RequestParam Map<String,String> params){return search.search(params);}
    @GetMapping("/{roomId}/availability")
    public Map<String,Object> availability(@PathVariable int roomId,@RequestParam Map<String,String> params){return search.availability(roomId,params);}
    @GetMapping("/options")
    public Map<String,Object> options(){return Map.of("amenities",RoomGuestDetails.AMENITIES,"maxGuests",20,"maxNights",90);}
}
