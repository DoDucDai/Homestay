package com.homestay;
import com.homestay.controller.GuestConfirmationService;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.*;
import org.slf4j.LoggerFactory;
@Configuration
@EnableScheduling
public class GuestHoldExpiry {
    private final GuestConfirmationService confirmations;
    public GuestHoldExpiry(GuestConfirmationService confirmations){this.confirmations=confirmations;}
    @Scheduled(fixedDelay=60000,initialDelay=60000) public void expire(){
        try{confirmations.expireDue();}catch(RuntimeException error){LoggerFactory.getLogger(GuestHoldExpiry.class).warn("Could not expire guest holds; availability still checks deadlines ({})",error.getClass().getSimpleName());}
    }
}
