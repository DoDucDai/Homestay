package com.homestay.controller;

import com.homestay.api.ApiProblem;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.util.concurrent.Semaphore;

@RestController
@RequestMapping("/api/public/rooms")
public class GuestRoomSearchController {
    private final GuestRoomSearch search;
    private final GuestSearchMetrics metrics;
    private final Semaphore alternativeReads = new Semaphore(2);
    public GuestRoomSearchController(GuestRoomSearch search,GuestSearchMetrics metrics){this.search=search;this.metrics=metrics;}
    @GetMapping("/search")
    public Map<String,Object> search(@RequestParam Map<String,String> params){
        var result=search.search(params);
        if(Integer.valueOf(0).equals(result.get("offset")))metrics.search(Integer.valueOf(0).equals(result.get("totalMatches")));
        return result;
    }
    @GetMapping("/alternatives")
    public Map<String,Object> alternatives(@RequestParam Map<String,String> params){
        if(!alternativeReads.tryAcquire())throw new ApiProblem(429,"ALTERNATIVES_BUSY","Đang có nhiều lượt tra lịch. Hãy thử lại sau ít giây.");
        try{
            var result=search.alternatives(params);
            if(result.get("alternatives") instanceof List<?> options && !options.isEmpty())metrics.alternativeOffer();
            return result;
        }
        finally{alternativeReads.release();}
    }
    @GetMapping("/{roomId}/availability")
    public Map<String,Object> availability(@PathVariable int roomId,@RequestParam Map<String,String> params){
        var result=search.availability(roomId,params);
        if("alternative".equals(params.get("from")))metrics.alternativeVisit();
        return result;
    }
    @GetMapping("/options")
    public Map<String,Object> options(){return Map.of("amenities",RoomGuestDetails.AMENITIES,"maxGuests",20,"maxNights",90);}
}
