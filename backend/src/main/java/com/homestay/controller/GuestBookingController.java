package com.homestay.controller;

import com.homestay.booking.GuestBookingService;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Read-only foundation for the guest flow; the service checks ownership in SQL. */
@RestController
@RequestMapping("/api/guest")
public class GuestBookingController {
    private final GuestBookingService bookings;
    public GuestBookingController(GuestBookingService bookings) { this.bookings=bookings; }

    @GetMapping("/bookings")
    public List<Map<String,Object>> list(@AuthenticationPrincipal AppUser actor,
            @RequestParam(required=false) String status,@RequestParam(required=false) Integer beforeId,
            @RequestParam(defaultValue="50") int limit) {
        return bookings.list(actor,status,beforeId,limit);
    }

    @GetMapping("/bookings/{bookingId}")
    public Map<String,Object> detail(@AuthenticationPrincipal AppUser actor,@PathVariable int bookingId) {
        return bookings.detail(actor,bookingId);
    }

    @GetMapping("/bookings/{bookingId}/services")
    public List<Map<String,Object>> services(@AuthenticationPrincipal AppUser actor,@PathVariable int bookingId) {
        return bookings.services(actor,bookingId);
    }

    @GetMapping("/bookings/{bookingId}/payments")
    public List<Map<String,Object>> payments(@AuthenticationPrincipal AppUser actor,@PathVariable int bookingId) {
        return bookings.payments(actor,bookingId);
    }

    @GetMapping("/payments/{paymentId}")
    public Map<String,Object> invoice(@AuthenticationPrincipal AppUser actor,@PathVariable int paymentId) {
        return bookings.invoice(actor,paymentId);
    }
}
