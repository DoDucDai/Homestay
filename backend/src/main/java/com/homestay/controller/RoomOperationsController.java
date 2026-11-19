package com.homestay.controller;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/api")
public final class RoomOperationsController {
    private final RoomOperations operations;
    private final BookingNoShows noShows;
    public RoomOperationsController(RoomOperations operations, BookingNoShows noShows){
        this.operations=operations;
        this.noShows=noShows;
    }
    @GetMapping("/operations") public Map<String,Object> board(@AuthenticationPrincipal AppUser actor,@RequestParam(required=false) Integer propertyId,@RequestParam(defaultValue="0") int offset,
            @RequestParam(defaultValue="0") int bookingOffset,@RequestParam(required=false) String status,
            @RequestParam(required=false) java.time.LocalDate date,
            @RequestParam(defaultValue="work") String view,@RequestParam(defaultValue="") String group,
            @RequestParam(defaultValue="") String q) {
        return operations.board(actor,propertyId,offset,bookingOffset,status,date,view,group,q);
    }
    @PostMapping("/bookings/{booking}/no-show")
    public Map<String,Object> closeNoShow(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,
            @RequestBody Map<String,Object> body) {
        return noShows.close(actor,booking,body);
    }
    @PostMapping("/rooms/{room}/housekeeping") public Map<String,Object> change(@AuthenticationPrincipal AppUser actor,@PathVariable int room,@RequestBody Map<String,Object> body){return operations.change(actor,room,body);}
}
