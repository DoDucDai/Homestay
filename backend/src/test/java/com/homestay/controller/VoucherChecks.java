package com.homestay.controller;

import com.homestay.api.ApiProblem;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

public class VoucherChecks {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void rejected(Runnable work,String code){
        try{work.run();throw new AssertionError("Expected rejection "+code);}
        catch(ApiProblem error){check(code==null?error.status==400:code.equals(error.code));}
    }
    public static void main(String[] args)throws Exception{
        var rule=new LinkedHashMap<String,Object>(Map.of("enabled",true,"discountValue",10,"discountType","Percent",
            "maxDiscount",100000,"minRoomTotal",100000,"propertyId",42,"startsAt","2031-01-01T00:00","endsAt","2031-01-02T00:00"));
        var now=LocalDateTime.parse("2031-01-01T00:00");
        var gross=BigDecimal.valueOf(1200000);
        var services=BigDecimal.valueOf(200000);
        var saved=Vouchers.discount(rule,42,gross,now);
        check(saved.longValueExact()==100000);
        check(Vouchers.initialNet(gross,services,saved).add(services).longValueExact()==1300000);
        check(Vouchers.discount(rule,42,BigDecimal.valueOf(100009),now).longValueExact()==10000);
        rejected(()->Vouchers.discount(rule,42,gross,now.minusSeconds(1)),"VOUCHER_INACTIVE");
        rejected(()->Vouchers.discount(rule,42,gross,now.plusDays(1)),"VOUCHER_INACTIVE");
        rejected(()->Vouchers.discount(rule,43,gross,now),"VOUCHER_PROPERTY");
        rejected(()->Vouchers.discount(rule,42,BigDecimal.valueOf(99999),now),"VOUCHER_MINIMUM");
        rule.put("enabled",false);
        rejected(()->Vouchers.discount(rule,42,gross,now),"VOUCHER_INACTIVE");
        rule.put("enabled",true);rule.put("propertyId",null);rule.put("discountType","Fixed");rule.put("discountValue",1500000);
        check(Vouchers.discount(rule,43,gross,now).equals(gross));
        rejected(()->Vouchers.initialNet(gross,BigDecimal.ZERO,gross),"VOUCHER_AMOUNT");
        check(Vouchers.initialNet(gross,services,gross).signum()==0);
        var input=new HashMap<String,Object>(Map.of("voucherCode","  mochi-10 ","roomId",1,"guests",2,"billingUnit","Night",
            "checkinDate","2031-01-01","checkoutDate","2031-01-02"));
        check("MOCHI-10".equals(GuestQuoteService.request(input).get("voucherCode")));
        input.put("discountAmount",1);
        rejected(()->GuestQuoteService.request(input),null);
        rejected(()->Vouchers.code(List.of("ONE","TWO")),null);
        rejected(()->Vouchers.code("MOCHI 10"),null);
        var snapshot=Map.<String,Object>of("voucher",rule,"discountAmount",saved,"selection",Map.of("startMode","Scheduled"));
        var restored=GuestQuoteService.decode(GuestQuoteService.encode(snapshot));
        check(GuestQuoteService.same(snapshot,restored));
        rule.put("revision",2);
        check(!GuestQuoteService.same(snapshot,restored));
        System.out.println("Voucher pricing and quote checks passed.");
    }
}
