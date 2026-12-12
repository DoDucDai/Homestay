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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.lang.reflect.Proxy;
import javax.sql.rowset.RowSetProvider;
import javax.sql.rowset.RowSetMetaDataImpl;

public final class GuestRoomAlternativesChecks {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2031-01-15T03:00:27Z"), RoomSchedule.ZONE);

    public static void main(String[] args) throws Exception {
        metadataBatch();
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

        var rebook = new HashMap<>(hourly);
        rebook.remove("allowOtherProperties");
        rebook.put("rebookRoomId","6");
        rebook.put("type","Double");
        rebook.put("voucherCode","OLD");
        var same = GuestRoomSearch.alternativeQueries(rebook,CLOCK).getFirst();
        require(same.shiftMinutes()==0, "Try the selected time before moving a returning guest");
        for (String key : List.of("checkinAt","checkoutAt","guests","type","propertyId","maxTotal","amenities"))
            require(same.filters().get(key).equals(rebook.get(key)), "Rebooking lost "+key);
        require("false".equals(same.filters().get("includeSuggestions")), "Require verified capacity");
        require(!same.filters().containsKey("voucherCode")&&!same.filters().containsKey("rebookRoomId"),"Previous details copied");
        rebook.put("allowOtherProperties","true");
        require(!GuestRoomSearch.alternativeQueries(rebook,CLOCK).getFirst().filters().containsKey("propertyId"), "Widen only on request");
        var immediate=GuestRoomSearch.alternativeQueries(Map.of("billingUnit","Hour","startMode","Now","durationMinutes","90",
            "rebookRoomId","6","type","Double","guests","2"),CLOCK).getFirst();
        require(immediate.shiftMinutes()==0&&"Now".equals(immediate.filters().get("startMode"))&&"90".equals(immediate.filters().get("durationMinutes")), "Immediate duration lost");
        var sameNight=GuestRoomSearch.alternativeQueries(Map.of("billingUnit","Night","checkinDate","2031-01-15",
            "checkoutDate","2031-01-18","rebookRoomId","6","type","Single","guests","1"),CLOCK).getFirst();
        require(sameNight.shiftMinutes()==0&&"2031-01-18".equals(sameNight.filters().get("checkoutDate")), "Return stay shortened");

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

    // Capture the actual JDBC round trips without requiring the SQL Server fixture.
    private static void metadataBatch() throws Exception {
        var statements=new java.util.ArrayList<String>();
        var connection=(Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(p,method,args)->{
            if(!method.getName().equals("prepareStatement"))throw new AssertionError(method);
            String sql=(String)args[0];
            var ids=new java.util.HashSet<>();
            return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),new Class<?>[]{PreparedStatement.class},(q,call,params)->{
                switch(call.getName()){
                    case "setObject" -> {require(ids.add(params[1]),"Duplicate room parameter");return null;}
                    case "close" -> {return null;}
                    case "executeQuery" -> {
                        require(ids.equals(java.util.Set.of(3,6)),"Wrong room batch");
                        statements.add(sql);
                        boolean photo=sql.contains("dbo.RoomPhotos");
                        var keys=photo?List.of("roomId","photoId"):List.of("room_id","total","score");
                        var columns=new RowSetMetaDataImpl();columns.setColumnCount(keys.size());
                        for(int i=1;i<=keys.size();i++){
                            columns.setColumnName(i,keys.get(i-1));columns.setColumnLabel(i,keys.get(i-1));
                            columns.setColumnType(i,java.sql.Types.INTEGER);
                        }
                        var rows=RowSetProvider.newFactory().createCachedRowSet();rows.setMetaData(columns);
                        rows.moveToInsertRow();rows.updateInt(1,3);rows.updateInt(2,photo?11:8);
                        if(!photo)rows.updateInt(3,5);
                        rows.insertRow();rows.moveToCurrentRow();rows.beforeFirst();
                        return rows;
                    }
                    default -> throw new AssertionError(call);
                }
            });
        });
        var first=new HashMap<String,Object>(Map.of("roomId",3,"estimatedRoomTotal",500000));
        var next=new HashMap<String,Object>(Map.of("roomId",3,"estimatedRoomTotal",600000));
        var other=new HashMap<String,Object>(Map.of("roomId",6));
        GuestRoomSearch.attachAlternativeDetails(connection,List.of());
        GuestRoomSearch.attachAlternativeDetails(connection,List.of(first,next,other));
        require(statements.size()==2&&statements.get(0).contains("sort_order=0")&&statements.get(1).contains("is_visible=1"),"Metadata round trips");
        for(var room:List.of(first,next)){
            require(room.get("reviewCount").equals(8)&&room.get("averageRating").equals(5),"Missing rating");
            require(((Map<?,?>)room.get("coverPhoto")).get("photoId").equals(11),"Missing cover");
        }
        require(first.get("estimatedRoomTotal").equals(500000)&&next.get("estimatedRoomTotal").equals(600000),"Date-specific price overwritten");
        require(other.get("reviewCount").equals(0)&&!other.containsKey("coverPhoto"),"Cross-room metadata");
        System.out.println("PASS three alternative slots, two rooms, two metadata queries, distinct rates");
    }

    private static void require(boolean match, String description) {
        if (!match) throw new AssertionError(description);
    }
}
