package com.homestay.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.api.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** A night belongs to its arrival date; departure date is excluded. */
// NOTE BACKEND: Tính tiền theo đêm với giá ngày thường/cuối tuần; mỗi đêm thuộc ngày bắt đầu đêm đó, không tính ngày trả.
final class NightlyPricing {
    private static final ObjectMapper JSON=new ObjectMapper();
    record HolidayCharge(LocalDate start,LocalDate end,long nights,BigDecimal price) {}
    record Quote(long nights,long weekdayNights,long weekendNights,BigDecimal weekdayPrice,BigDecimal weekendPrice,
                 List<HolidayCharge> holidays,BigDecimal total) {}
    // NOTE BACKEND: Nhận cấu hình từ JSON, kiểm tra đúng hai trường weekendPrice và weekendDays; null nghĩa là không có giá cuối tuần.
    static Map<String,Object> input(Object value) {
        if(value==null)return null;
        if(!(value instanceof Map<?,?> map) || map.size()!=2 || map.get("weekendPrice")==null || !map.containsKey("weekendDays"))throw new ApiProblem(400,"INVALID_INPUT","Nhập đủ giá cuối tuần và ngày áp dụng.");
        return validate(map.get("weekendPrice"),map.get("weekendDays"));
    }
    // NOTE BACKEND: Kiểm tra giá cuối tuần nguyên dương và danh sách ngày 1=thứ Hai đến 7=Chủ nhật, không trùng.
    static Map<String,Object> validate(Object rate,Object days) {
        if(rate==null)return null;
        long amount;
        try{amount=new BigDecimal(String.valueOf(rate)).longValueExact();if(amount<=0 || amount>999999999999L)throw new ArithmeticException();}
        catch(RuntimeException e){throw new ApiProblem(400,"INVALID_INPUT","Giá cuối tuần phải là số nguyên đồng dương hợp lệ.");}
        if(!(days instanceof List<?> list) || list.isEmpty() || list.size()>7)throw new ApiProblem(400,"INVALID_INPUT","Chọn các đêm áp dụng giá cuối tuần.");
        SortedSet<Integer> values=new TreeSet<>();
        for(Object day:(List<?>)days) {
            try{int d=new BigDecimal(String.valueOf(day)).intValueExact();if(d<1 || d>7 || !values.add(d))throw new ArithmeticException();}
            catch(RuntimeException e){throw new ApiProblem(400,"INVALID_INPUT","Ngày cuối tuần phải từ 1 (thứ Hai) đến 7 (Chủ nhật), không trùng.");}
        }
        return Map.of("weekendPrice",amount,"weekendDays",List.copyOf(values));
    }
    // NOTE BACKEND: Đọc giá cuối tuần và danh sách ngày áp dụng từ SQL; cấu hình database sai sẽ được báo lỗi.
    static Map<String,Object> room(ResultSet rs) throws SQLException {
        BigDecimal rate=rs.getBigDecimal("weekend_price");
        try{
            var weekend=rate==null?null:validate(rate,Arrays.stream(rs.getString("weekend_days").split(",")).map(Integer::valueOf).toList());
            return combine(weekend,HolidayPricing.decode(rs.getString("holiday_prices")));
        }
        catch(RuntimeException e){throw new SQLException("Invalid weekend pricing configuration",e);}
    }
    // NOTE BACKEND: Ghép danh sách ngày thành chuỗi ngăn bằng dấu phẩy để lưu vào cột weekend_days.
    static String days(Map<String,Object> config) {
        return config==null?null:((List<?>)config.get("weekendDays")).stream().map(day->day.toString()).collect(java.util.stream.Collectors.joining(","));
    }
    // NOTE BACKEND: Lưu cấu hình giá đêm dưới dạng JSON để booking không bị thay giá khi danh mục phòng đổi.
    static String encode(Map<String,Object> config) throws SQLException {
        if(config==null)return null;
        try{return JSON.writeValueAsString(config);}catch(Exception e){throw new SQLException("Cannot capture nightly prices",e);}
    }
    // NOTE BACKEND: Khôi phục và kiểm tra cấu hình giá đêm từ bản lưu của booking.
    static Map<String,Object> decode(String snapshot) throws SQLException {
        if(snapshot==null)return null;
        try{
            Map<String,Object> value=JSON.readValue(snapshot,new TypeReference<Map<String,Object>>(){});
            return combine(validate(value.get("weekendPrice"),value.get("weekendDays")),HolidayPricing.rates(value.get("holidayRates")));
        }
        catch(Exception e){throw new SQLException("Invalid captured nightly prices",e);}
    }
    private static Map<String,Object> combine(Map<String,Object> weekend,List<HolidayPricing.Rate> holidays) {
        if(holidays.isEmpty())return weekend;
        var prices=new LinkedHashMap<String,Object>();
        if(weekend!=null)prices.putAll(weekend);
        prices.put("holidayRates",holidays.stream().map(HolidayPricing.Rate::fields).toList());
        return prices;
    }

    static Quote quote(BigDecimal base,Map<String,Object> config,LocalDate start,LocalDate end) throws SQLException {
        long nights=ChronoUnit.DAYS.between(start,end);
        if(nights<=0)throw new ApiProblem(400,"INVALID_DATES","Ngày trả phải sau ngày nhận.");
        base=BookingInvoiceSnapshot.money(base);
        var weekendConfig=config==null?null:validate(config.get("weekendPrice"),config.get("weekendDays"));
        List<?> days=weekendConfig==null?List.of():(List<?>)weekendConfig.get("weekendDays");
        BigDecimal weekend=weekendConfig==null?base:BigDecimal.valueOf((Long)weekendConfig.get("weekendPrice"));
        long weekendNights=countDays(start,nights,days), holidayNights=0;
        BigDecimal holidayTotal=BigDecimal.ZERO;
        List<HolidayCharge> charges=new ArrayList<>();
        for(var rate:HolidayPricing.rates(config==null?null:config.get("holidayRates"))) {
            LocalDate first=start.isAfter(rate.start())?start:rate.start();
            LocalDate after=rate.end().isBefore(end)?rate.end().plusDays(1):end;
            long count=ChronoUnit.DAYS.between(first,after);
            if(count<=0)continue;
            weekendNights-=countDays(first,count,days);
            holidayNights+=count;
            var price=BigDecimal.valueOf(rate.price());
            holidayTotal=holidayTotal.add(price.multiply(BigDecimal.valueOf(count)));
            charges.add(new HolidayCharge(first,after.minusDays(1),count,price));
        }
        long weekdayNights=nights-weekendNights-holidayNights;
        var total=base.multiply(BigDecimal.valueOf(weekdayNights)).add(weekend.multiply(BigDecimal.valueOf(weekendNights))).add(holidayTotal);
        return new Quote(nights,weekdayNights,weekendNights,base,weekend,List.copyOf(charges),BookingInvoiceSnapshot.money(total));
    }

    private static long countDays(LocalDate start,long nights,List<?> days) {
        long count=(nights/7)*days.size();
        for(int i=0;i<nights%7;i++)if(days.contains(start.plusDays(i).getDayOfWeek().getValue()))count++;
        return count;
    }
}
