package com.homestay.controller;

import com.homestay.api.ApiProblem;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class GuestRoomAlternativesChecks {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2031-01-15T03:00:27Z"), RoomSchedule.ZONE);

    public static void main(String[] args) {
        var hourly = new HashMap<>(Map.of("billingUnit", "Hour", "checkinAt", "2031-01-15T23:30:00+07:00",
                "checkoutAt", "2031-01-16T01:00:00+07:00", "guests", "2", "maxTotal", "400000", "propertyId", "42",
                "amenities", "wifi", "includeSuggestions", "true", "offset", "24"));
        var nearby = GuestRoomSearch.alternativeQueries(hourly, CLOCK);
        require(nearby.stream().map(GuestRoomSearch.AlternativeQuery::shiftMinutes).toList().equals(List.of(-30, 30, -60, 60)), "Hour intervals");
        for (var option : nearby) {
            var f = option.filters();
            var start = OffsetDateTime.parse(f.get("checkinAt"));
            var end = OffsetDateTime.parse(f.get("checkoutAt"));
            require(Duration.between(start, end).equals(Duration.ofMinutes(90)), "Cross-midnight duration");
            for (String key : List.of("guests", "maxTotal", "propertyId", "amenities", "includeSuggestions")) {
                require(f.get(key).equals(hourly.get(key)), "Filter lost: " + key);
            }
            require(!f.containsKey("offset") && "1".equals(f.get("limit")), "Bounded results per window");
        }
        hourly.put("allowOtherProperties", "true");
        require(GuestRoomSearch.alternativeQueries(hourly, CLOCK).stream().noneMatch(option -> option.filters().containsKey("propertyId")), "Explicit cross-property opt-in");

        var instant = GuestRoomSearch.alternativeQueries(Map.of("billingUnit", "Hour", "startMode", "Now", "durationMinutes", "120"), CLOCK);
        require(instant.stream().map(GuestRoomSearch.AlternativeQuery::shiftMinutes).toList().equals(List.of(30, 60, 90)), "Future windows only for now");
        var first = instant.getFirst().filters();
        require("Scheduled".equals(first.get("startMode")) && !first.containsKey("durationMinutes"), "Alternative is a fixed schedule");
        require(OffsetDateTime.parse(first.get("checkinAt")).equals(OffsetDateTime.parse("2031-01-15T10:31+07:00")), "Server clock rounded up");
        require(Duration.between(OffsetDateTime.parse(first.get("checkinAt")),OffsetDateTime.parse(first.get("checkoutAt"))).toMinutes() == 120, "Preserve now duration");

        var nights = GuestRoomSearch.alternativeQueries(Map.of("billingUnit", "Night", "checkinDate", "2031-01-15", "checkoutDate", "2031-01-18"), CLOCK);
        require(nights.stream().map(GuestRoomSearch.AlternativeQuery::shiftMinutes).toList().equals(List.of(1440, 2880)), "No past dates");
        for (var option : nights) {
            var f = option.filters();
            require(ChronoUnit.DAYS.between(LocalDate.parse(f.get("checkinDate")), LocalDate.parse(f.get("checkoutDate"))) == 3, "Preserve number of nights");
        }
        try {
            GuestRoomSearch.alternativeQueries(Map.of("checkinDate", "2031-01-16", "checkoutDate", "2031-01-16"), CLOCK);
            throw new AssertionError("Invalid dates were accepted");
        } catch (ApiProblem expected) {
            // Candidate generation uses the same validation as a normal search.
        }
        System.out.println("PASS bounded nearby windows, Vietnam time, filters, cross-property opt-in and interval preservation");
    }

    private static void require(boolean match, String description) {
        if (!match) throw new AssertionError(description);
    }
}
