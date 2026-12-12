package com.homestay.controller;

import com.homestay.api.ApiProblem;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.*;

public class StayUpgradeChecks {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void rejected(Runnable work){
        try{work.run();throw new AssertionError("Expected rejection");}
        catch(ApiProblem e){check(e.status==409||e.status==400);}
    }
    public static void main(String[] args)throws Exception{
        check(StayMessages.allowed(false,"Open","Rejected"));
        check(!StayMessages.allowed(false,"Closed","Accepted"));
        check(StayMessages.allowed(true,"Working","Resolved"));
        check(!StayMessages.allowed(true,"Open","Resolved"));
        check(!StayMessages.allowed(true,"Resolved","Working"));
        check(Rewards.earned(409999,509999,600000,10000)==40);
        check(Rewards.earned(409999,509999,489999,10000)==38);
        check(Rewards.earned(409999,509999,50000,10000)==0);
        check(Rewards.tier(100,100,200).equals("Bạc"));
        check(Rewards.tier(200,100,200).equals("Vàng"));
        check(InventoryController.after(1,1,"Out")==0);
        check(InventoryController.after(1,4,"Count")==4);
        check(InventoryController.after(10,4,"Threshold")==10);
        rejected(()->InventoryController.after(2,3,"Transfer"));
        rejected(()->InventoryController.after(Integer.MAX_VALUE,1,"In"));
        LocalDate date=LocalDate.of(2031,1,18);
        var start=date.atTime(23,45);
        long[] occupied=new long[24];
        check(RevenueInsights.addOccupancy(occupied,start,start.plusMinutes(90))==90);
        check(occupied[23]==15&&occupied[0]==60&&occupied[1]==15&&Arrays.stream(occupied).sum()==90);
        check(RevenueInsights.addOccupancy(occupied,start,start)==0);
        // Independent minute-by-minute reference for one night, 7 and 30 days, including midnight.
        for(int length:List.of(1,15,16,59,60,75,1439,1440,1441,7*1440+87,30*1440)){
            long[] expected=new long[24],actual=new long[24];
            for(int i=0;i<length;i++)expected[start.plusMinutes(i).getHour()]++;
            check(RevenueInsights.addOccupancy(actual,start,start.plusMinutes(length))==length);
            check(Arrays.equals(expected,actual));
        }
        var block=new HolidayPricing.Rate(date.minusDays(1),date.plusDays(1),700000);
        var edited=PriceSuggestions.replace(HolidayPricing.encode(List.of(block)),date,770000);
        var rates=HolidayPricing.decode(edited);
        check(rates.size()==3&&rates.getLast().price()==700000);
        var rules=Map.<String,Object>of("weekendDays",List.of(6,7),"weekendPrice",500000,"holidayRates",rates.stream().map(HolidayPricing.Rate::fields).toList());
        check(NightlyPricing.quote(BigDecimal.valueOf(400000),rules,date.minusDays(1),date.plusDays(2)).total().longValue()==2170000);
        var desk=new HashMap<String,Object>();
        desk.put("billing_unit","Night");desk.put("price_per_night",400000);desk.put("extension_total",60000);
        desk.put("discount",50000);desk.put("nightly_pricing_snapshot",NightlyPricing.encode(rules));
        desk.put("checkin_date",java.sql.Date.valueOf(date));desk.put("checkout_date",java.sql.Date.valueOf(date.plusDays(1)));
        check(RevenueInsights.confirmedAmount(desk)==780000);
        desk.put("billing_unit","Hour");desk.put("price_per_hour",80000);
        desk.put("checkin_at",java.sql.Timestamp.valueOf(date.atTime(10,0)));
        desk.put("checkout_at",java.sql.Timestamp.valueOf(date.atTime(12,1)));
        check(RevenueInsights.confirmedAmount(desk)==250000);
        check(PriceSuggestions.adjustment(new RevenueInsights.Demand(9,10),9)==0);
        check(PriceSuggestions.adjustment(new RevenueInsights.Demand(8,10),10)==10);
        check(PriceSuggestions.adjustment(new RevenueInsights.Demand(3,10),10)==0);
        check(PriceSuggestions.adjustment(new RevenueInsights.Demand(2,10),10)==-5);
        check(PriceSuggestions.bounded(999999999999L,10)==999999999999L);
        var decision=Map.<String,Object>of("action_name","Apply","stay_date",java.sql.Date.valueOf(date),"applied_json",edited);
        check(PriceSuggestions.canUndo(decision,date,edited));
        check(!PriceSuggestions.canUndo(decision,date.plusDays(1),edited));
        check(!PriceSuggestions.canUndo(decision,date,"different"));
        check(!PriceSuggestions.canUndo(null,date,edited));
        check(!PriceSuggestions.canUndo(Map.of("action_name","Undo"),date,edited));
        var history=new HashMap<LocalDate,Long>();
        check(!RevenueInsights.forecast(history,Map.of(),7,date,0,0).containsKey("forecast"));
        for(int i=1;i<=84;i++)history.put(date.minusDays(i),100000L);
        var stable=RevenueInsights.forecast(history,Map.of(date,300000L),30,date,0,84);
        check(stable.get("confirmed").equals(300000L)&&stable.get("forecast").equals(3200000L));
        var shortTerm=RevenueInsights.forecast(history,Map.of(date,300000L,date.plusDays(7),500000L),7,date,84,84);
        check(shortTerm.get("confirmed").equals(300000L)&&shortTerm.get("forecast").equals(750000L));
        check(shortTerm.get("error").equals(0L)&&shortTerm.get("baseline").equals(0L));
        for(int i=1;i<=28;i++)history.put(date.minusDays(i),1000L);
        check(!RevenueInsights.forecast(history,Map.of(),7,date,0,84).containsKey("forecast"));
        System.out.println("PASS guest requests, rewards, stock, captured prices, holiday override and forecast quality");
    }
}
