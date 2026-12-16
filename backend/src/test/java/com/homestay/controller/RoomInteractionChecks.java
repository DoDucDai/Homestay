package com.homestay.controller;

import com.homestay.api.ApiProblem;
import java.util.*;

public final class RoomInteractionChecks {
    private static void rejected(Runnable call) {
        try{call.run();throw new AssertionError("Invalid input accepted");}
        catch(ApiProblem e){if(e.status!=400)throw new AssertionError("Wrong validation response",e);}
    }
    private static void demoCapacity() {
        for(var type:Map.of("Single",1,"Double",2,"VIP",2,"Family",4).entrySet()){
            var limit=RoomGuestDetails.demoLimit("Room 101",type.getKey(),"image","/css/images/rooms/room-101.webp");
            if(!type.getValue().equals(limit))throw new AssertionError("Wrong demo limit: "+type.getKey());
        }
        for(String source:List.of("draft","confirmed","unknown"))
            if(RoomGuestDetails.demoLimit("Room 101","Double",source,"/css/images/rooms/room-101.webp")!=null)
                throw new AssertionError("Admin data overridden");
        if(RoomGuestDetails.demoLimit("Room 101","Double","image","/css/images/rooms/room-102.webp")!=null
            || RoomGuestDetails.demoLimit("Room 999","Double","image","/css/images/rooms/room-999.webp")!=null)
            throw new AssertionError("Unrecognized illustration received a demo limit");
        if(GuestRoomSearch.bookingCapacity(Map.of("verified",true,"maxGuests",1,"demoMaxGuests",2),true)!=1
            || GuestRoomSearch.bookingCapacity(Map.of("demoMaxGuests",2,"suggestedGuests",4),false)!=2
            || GuestRoomSearch.bookingCapacity(Map.of("suggestedGuests",2),false)!=null)
            throw new AssertionError("Capacity precedence changed");
        System.out.println("PASS demo booking limits and administrative overrides");
    }
    public static void main(String[] args) {
        demoCapacity();
        for(String ids:List.of("1","1,2,3,4","1,1","1,-2","1,2147483648","1,2,","0,2","10,2.5"))
            rejected(()->GuestRoomSearch.comparisonIds(ids));
        if(!GuestRoomSearch.comparisonIds("9,15,2").equals(List.of(9,15,2)))throw new AssertionError("Comparison order");
        for(String text:List.of(" ","test@example.com","09 12 345 678","+84 (912) 345-678","0912.345.678","x".repeat(1001)))
            rejected(()->RoomReviewController.publicText(Map.of("comment",text),"comment"));
        String valid="Phòng đẹp, sạch. Ở 2 đêm.";
        if(!valid.equals(RoomReviewController.publicText(Map.of("reply"," "+valid+" "),"reply")))throw new AssertionError("Reply");
        System.out.println("PASS comparison size, order, unique ids and public review validation");
    }
}
