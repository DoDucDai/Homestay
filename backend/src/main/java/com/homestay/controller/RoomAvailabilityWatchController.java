package com.homestay.controller;

import com.homestay.api.Input;
import com.homestay.booking.BookingOwnership;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/guest/room-watches")
public final class RoomAvailabilityWatchController {
    private final RoomAvailabilityWatches watches;

    RoomAvailabilityWatchController(RoomAvailabilityWatches watches) {
        this.watches = watches;
    }

    @GetMapping
    public List<Map<String,Object>> list(@AuthenticationPrincipal AppUser actor) {
        return watches.list(BookingOwnership.userId(actor));
    }

    @PostMapping
    public Map<String,Object> create(@AuthenticationPrincipal AppUser actor, @RequestBody Map<String,Object> body) {
        return watches.create(BookingOwnership.userId(actor),body);
    }

    @PostMapping("/{id}/cancel")
    public Map<String,Object> cancel(@AuthenticationPrincipal AppUser actor, @PathVariable int id) {
        Input.id(id);
        watches.cancel(BookingOwnership.userId(actor),id);
        return Map.of("success",true);
    }

    @PostMapping("/{id}/read")
    public Map<String,Object> read(@AuthenticationPrincipal AppUser actor, @PathVariable int id) {
        Input.id(id);
        watches.markRead(BookingOwnership.userId(actor),id);
        return Map.of("success",true);
    }
}
