package com.homestay.controller;

import com.homestay.api.ApiProblem;
import java.util.*;

public final class RoomInteractionChecks {
    private static void rejected(Runnable call) {
        try{call.run();throw new AssertionError("Invalid input accepted");}
        catch(ApiProblem e){if(e.status!=400)throw new AssertionError("Wrong validation response",e);}
    }
    public static void main(String[] args) {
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
