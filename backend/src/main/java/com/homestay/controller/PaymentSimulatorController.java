package com.homestay.controller;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/api/simulator")
public final class PaymentSimulatorController {
    private final PaymentSimulator simulator;
    public PaymentSimulatorController(PaymentSimulator simulator){this.simulator=simulator;}
    @PostMapping("/callback") public Map<String,Object> callback(@RequestBody Map<String,Object> body,@RequestHeader(value="X-Simulator-Signature",required=false) String signature){return simulator.callback(body,signature);}
    @PostMapping("/bookings/{booking}/intents/{id}") public Map<String,Object> simulate(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@PathVariable String id,@RequestBody Map<String,Object> body){return simulator.simulate(actor,booking,id,body);}
}
