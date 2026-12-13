package com.homestay.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.api.ApiErrors;
import com.homestay.api.Input;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

final class HolidayPricing {
    private static final ObjectMapper JSON = new ObjectMapper();

    record Rate(LocalDate start, LocalDate end, long price) {
        Map<String,Object> fields() { return Map.of("startDate",start.toString(),"endDate",end.toString(),"price",price); }
    }

    private HolidayPricing() {}

    static List<Rate> rates(Object value) {
        if (value == null) return List.of();
        if (!(value instanceof List<?> list) || list.size() > 30) throw ApiErrors.invalid("Nhập tối đa 30 khoảng giá ngày lễ cho mỗi phòng.");
        List<Rate> rates = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?,?> row) || row.size() != 3 || row.get("price") == null) throw ApiErrors.invalid("Nhập đủ ngày bắt đầu, ngày kết thúc và giá ngày lễ.");
            LocalDate start = date(row.get("startDate"));
            LocalDate end = date(row.get("endDate"));
            if (end.isBefore(start)) throw ApiErrors.invalid("Ngày kết thúc giá lễ phải cùng ngày hoặc sau ngày bắt đầu.");
            rates.add(new Rate(start,end,Input.money(Map.of("price",row.get("price")),"price",true)));
        }
        rates.sort(Comparator.comparing(rate -> rate.start()));
        for (int index=1;index<rates.size();index++) {
            if (!rates.get(index).start().isAfter(rates.get(index-1).end())) throw ApiErrors.invalid("Các khoảng giá ngày lễ của cùng một phòng không được chồng ngày.");
        }
        return List.copyOf(rates);
    }

    static String encode(List<Rate> rates) throws SQLException {
        if (rates.isEmpty()) return null;
        try { return JSON.writeValueAsString(rates.stream().map(rate -> rate.fields()).toList()); }
        catch (JsonProcessingException error) { throw new SQLException("Cannot store holiday prices",error); }
    }

    static List<Rate> decode(String data) throws SQLException {
        if (data == null) return List.of();
        try { return rates(JSON.readValue(data,Object.class)); }
        catch (JsonProcessingException | RuntimeException error) { throw new SQLException("Invalid room holiday prices",error); }
    }

    private static LocalDate date(Object value) {
        if (value instanceof String text && text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            try {
                var result = LocalDate.parse(text);
                if (result.getYear()>=1 && result.getYear()<=9998) return result;
            } catch (DateTimeParseException ignored) { }
        }
        throw ApiErrors.invalid("Chọn ngày áp dụng giá lễ hợp lệ.");
    }
}
