package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.db.*;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Read-only public availability; never returns a booking, guest identity or rooming list. */
@Service
public final class GuestRoomSearch {
    private final Clock clock;
    public GuestRoomSearch(Clock clock){this.clock=clock;}
    private record Period(LocalDateTime start,LocalDateTime end){}
    private static final class Criteria {
        final String unit,type,query,sort,roomCode;final Integer property,guests;final boolean suggestions;
        final List<String> amenities;final Long min,max;final int limit,offset;
        final RoomSchedule.Range nights;final HourlyStay.Range hours;
        Criteria(Map<String,String> params,Clock clock) {
            Map<String,Object> body=new HashMap<>(params);
            unit=Input.oneOf(Input.text(body,"billingUnit",5,false,"Night"),Set.of("Night","Hour"),"Cách lưu trú");
            property=optional(body,"propertyId",Integer.MAX_VALUE);guests=optional(body,"guests",20);
            String choice=Input.text(body,"includeSuggestions",5,false,"false");
            Input.oneOf(choice,Set.of("true","false"),"Xem gợi ý");suggestions=Boolean.parseBoolean(choice);
            query=Input.text(body,"q",100,false,"").trim().toLowerCase(Locale.ROOT);
            roomCode=Input.text(body,"roomCode",50,false,"").trim();
            type=Input.text(body,"type",50,false,"");if(!type.isEmpty())Input.oneOf(type,Set.of("Single","Double","VIP","Family"),"Loại phòng");
            sort=Input.oneOf(Input.text(body,"sort",12,false,"code"),Set.of("code","price-up","price-down"),"Sắp xếp");
            String codes=Input.text(body,"amenities",250,false,"");
            amenities=RoomGuestDetails.amenities(codes.isBlank()?List.of():Arrays.asList(codes.split(",",-1)));
            min=money(body,"minTotal");max=money(body,"maxTotal");
            if(min!=null && max!=null && min>max)throw ApiErrors.invalid("Ngân sách tối thiểu không được lớn hơn tối đa!");
            limit=body.containsKey("limit")?Input.integer(body,"limit",1,100):24;
            offset=body.containsKey("offset")?Input.integer(body,"offset",0,10000):0;
            if("Night".equals(unit)) {
                nights=RoomSchedule.range(Input.text(body,"checkinDate",10,true,null),Input.text(body,"checkoutDate",10,true,null),RoomSchedule.today(clock));hours=null;
                if(ChronoUnit.DAYS.between(nights.checkin(),nights.checkout())>90)throw ApiErrors.invalid("Mỗi lượt tìm tối đa 90 đêm!");
            } else {
                nights=null;
                String mode=Input.oneOf(Input.text(body,"startMode",9,false,"Scheduled"),Set.of("Now","Scheduled"),"Giờ nhận");
                LocalDateTime now=HourlyStay.now(clock);
                hours="Now".equals(mode)?new HourlyStay.Range(now,now.plusMinutes(Input.integer(body,"durationMinutes",1,10080))):
                    HourlyStay.range(Input.text(body,"checkinAt",40,true,null),Input.text(body,"checkoutAt",40,true,null),clock);
                if(Duration.between(hours.start(),hours.end()).compareTo(Duration.ofDays(7))>0)throw ApiErrors.invalid("Mỗi lượt tìm theo giờ tối đa 7 ngày!");
            }
        }
        private static Integer optional(Map<String,Object> body,String key,int max){return !body.containsKey(key)||body.get(key).toString().isBlank()?null:Input.integer(body,key,1,max);}
        private static Long money(Map<String,Object> body,String key){return !body.containsKey(key)||body.get(key).toString().isBlank()?null:Input.money(body,key,false);}
        Period period(StayPolicy.Policy policy){return hours!=null?new Period(hours.start(),hours.end()):new Period(nights.checkin().atTime(policy.checkin()),nights.checkout().atTime(policy.checkout()));}
    }
    private final ConcurrentReads<Map<String,String>,Map<String,Object>> searches=new ConcurrentReads<>();
    public Map<String,Object> search(Map<String,String> params){
        var filters=new HashMap<>(params);
        filters.remove("eventId"); // Per-visit metrics still run in the controller.
        return searches.read(filters,()->execute(filters,null));
    }
    public Map<String,Object> availability(int roomId,Map<String,String> params){Input.id(roomId);return execute(params,roomId);}

    static Map<String,String> watchFilters(Map<String,String> params, Clock observation) {
        if ("Now".equals(params.get("startMode"))) {
            throw ApiErrors.invalid("Chọn giờ nhận cụ thể để theo dõi phòng.");
        }
        var criteria = new Criteria(params, observation);
        var filters = new LinkedHashMap<String,String>();
        filters.put("billingUnit", criteria.unit);
        filters.put("includeSuggestions", String.valueOf(criteria.suggestions));
        if (criteria.property != null) filters.put("propertyId", criteria.property.toString());
        if (criteria.guests != null) filters.put("guests", criteria.guests.toString());
        if (!criteria.type.isEmpty()) filters.put("type", criteria.type);
        if (!criteria.query.isEmpty()) filters.put("q", criteria.query);
        if (!criteria.roomCode.isEmpty()) filters.put("roomCode", criteria.roomCode.toLowerCase(Locale.ROOT));
        if (!criteria.amenities.isEmpty()) filters.put("amenities", String.join(",", new TreeSet<>(criteria.amenities)));
        if (criteria.min != null) filters.put("minTotal", criteria.min.toString());
        if (criteria.max != null) filters.put("maxTotal", criteria.max.toString());
        if (criteria.hours == null) {
            filters.put("checkinDate", criteria.nights.checkin().toString());
            filters.put("checkoutDate", criteria.nights.checkout().toString());
        } else {
            filters.put("checkinAt", StayPolicy.iso(criteria.hours.start()));
            filters.put("checkoutAt", StayPolicy.iso(criteria.hours.end()));
        }
        return filters;
    }

    boolean matchesWatch(Connection connection, Map<String,String> filters, Integer roomId, Clock observation) throws SQLException {
        var params = new HashMap<>(filters);
        params.put("limit", "1");
        var result = execute(connection, params, roomId, observation, 0, false, true);
        return roomId == null ? !((List<?>) result.get("rooms")).isEmpty()
                : Boolean.TRUE.equals(((Map<?,?>) ((Map<?,?>) result.get("room")).get("availability")).get("available"));
    }

    static List<Integer> comparisonIds(String value) {
        if(!value.matches("[1-9][0-9]{0,9}(,[1-9][0-9]{0,9}){1,2}"))
            throw ApiErrors.invalid("Chọn từ 2 đến 3 phòng để so sánh.");
        var ids=new LinkedHashSet<Integer>();
        for(String id:value.split(",")){
            int number=Input.integer(Map.of("roomId",id),"roomId",1,Integer.MAX_VALUE);
            if(!ids.add(number))throw ApiErrors.invalid("Chọn các phòng khác nhau.");
        }
        return List.copyOf(ids);
    }

    // Use one observation even for immediate hourly stays. List filters must not hide a selected room.
    @SuppressWarnings("unchecked")
    public Map<String,Object> compare(Map<String,String> params) {
        var ids=comparisonIds(params.getOrDefault("rooms",""));
        var schedule=new HashMap<>(params);
        schedule.keySet().retainAll(Set.of("billingUnit","checkinDate","checkoutDate","checkinAt","checkoutAt",
                "startMode","durationMinutes","guests","includeSuggestions"));
        var observation=Clock.fixed(clock.instant(),RoomSchedule.ZONE);
        var criteria=new Criteria(schedule,observation);
        if(criteria.guests==null)throw ApiErrors.invalid("Nhập số khách để so sánh phòng.");
        try(var connection=DBConnection.getConnection()){
            var rooms=new ArrayList<Map<String,Object>>();
            var resolved=new HashSet<Integer>();
            for(int id:ids){
                var room=(Map<String,Object>)execute(connection,schedule,id,observation).get("room");
                if(!resolved.add((Integer)room.get("roomId")))throw ApiErrors.invalid("Chọn các phòng khác nhau.");
                room.keySet().retainAll(Set.of("roomCode","roomId","roomName","propertyName","availability","selection","facts","estimatedRoomTotal"));
                rooms.add(room);
            }
            return Map.of("rooms",rooms,"guests",criteria.guests,"checkedAt",StayPolicy.iso(HourlyStay.now(observation)));
        }catch(SQLException e){throw ApiErrors.databaseFailure(e);}
    }

    @SuppressWarnings("unchecked")
    public Map<String,Object> alternatives(Map<String,String> params) {
        Clock observation = Clock.fixed(clock.instant(), RoomSchedule.ZONE);
        // Validate before opening a connection. Every candidate uses the same business clock and read rules.
        List<AlternativeQuery> queries = alternativeQueries(params, observation);
        Integer previous = params.containsKey("rebookRoomId")
                ? Input.integer(new HashMap<>(params),"rebookRoomId",1,Integer.MAX_VALUE) : null;
        try (var connection = DBConnection.getConnection()) {
            List<Map<String,Object>> options = new ArrayList<>();
            int lastDistance=-1;
            for (var query : queries) {
                // Both directions at the same distance must compete on price.
                int distance=Math.abs(query.shiftMinutes());
                if(options.size()>=3 && distance>lastDistance)break;
                lastDistance=distance;
                var result = execute(connection, query.filters(), null, observation, 0, true);
                var rooms = (List<Map<String,Object>>)result.get("rooms");
                for (var room : rooms) {
                    if (query.shiftMinutes()==0 && Objects.equals(previous,room.get("roomId"))) continue;
                    options.add(Map.of("room", room, "filters", query.filters(),
                            "shiftMinutes", query.shiftMinutes()));
                }
            }
            options.sort(Comparator.comparingInt((Map<String,Object> option) -> Math.abs((int) option.get("shiftMinutes")))
                    .thenComparing(option -> (BigDecimal) ((Map<?,?>) option.get("room")).get("estimatedRoomTotal")));
            var chosen=options.stream().limit(3).toList();
            var rooms=chosen.stream().map(option->(Map<String,Object>)option.get("room")).toList();
            attachAlternativeDetails(connection,rooms);
            return Map.of("success", true, "alternatives", chosen,
                    "checkedAt", StayPolicy.iso(HourlyStay.now(observation)));
        } catch (SQLException error) {
            throw ApiErrors.databaseFailure(error);
        }
    }

    // One room can be offered at different times. Share only the public metadata.
    static void attachAlternativeDetails(Connection connection,List<Map<String,Object>> rooms)throws SQLException{
        var details=new LinkedHashMap<Integer,Map<String,Object>>();
        for(var room:rooms){
            int id=BookingWork.number(room,"roomId");
            details.computeIfAbsent(id,key->new HashMap<>(Map.of("roomId",key)));
        }
        var unique=List.copyOf(details.values());
        RoomPhotoController.attach(connection,unique,true);
        RoomReviewController.ratings(connection,unique);
        for(var room:rooms)room.putAll(details.get(BookingWork.number(room,"roomId")));
    }

    record AlternativeQuery(Map<String,String> filters, int shiftMinutes) {}

    static List<AlternativeQuery> alternativeQueries(Map<String,String> params, Clock observation) {
        var criteria = new Criteria(params, observation);
        var common = new LinkedHashMap<String,String>();
        for (String key : List.of("billingUnit", "propertyId", "guests", "type", "q", "roomCode", "amenities", "minTotal", "maxTotal", "includeSuggestions")) {
            if (params.containsKey(key)) common.put(key, params.get(key));
        }
        common.put("billingUnit", criteria.unit);
        common.put("sort", "price-up");
        common.put("limit", "1");
        String other = Input.oneOf(params.getOrDefault("allowOtherProperties", "false"), Set.of("true","false"), "Mở rộng cơ sở");
        if ("true".equals(other)) common.remove("propertyId");

        List<AlternativeQuery> candidates = new ArrayList<>();
        // A returning guest may want to keep the dates and change just the room.
        // Keep only search fields, never a previous booking, contact, voucher or quote.
        if (params.containsKey("rebookRoomId")) {
            if (criteria.type.isEmpty() || criteria.guests==null)
                throw ApiErrors.invalid("Cần loại phòng và số khách để tìm phòng tương tự.");
            common.put("includeSuggestions","false");
            var exact = new LinkedHashMap<>(common);
            exact.put("limit","4"); // Up to three other rooms after excluding the original.
            if (criteria.nights!=null) {
                exact.put("checkinDate",criteria.nights.checkin().toString());
                exact.put("checkoutDate",criteria.nights.checkout().toString());
            } else if ("Now".equals(params.get("startMode"))) {
                exact.put("startMode","Now");
                exact.put("durationMinutes",params.get("durationMinutes"));
            } else {
                exact.put("checkinAt",params.get("checkinAt"));
                exact.put("checkoutAt",params.get("checkoutAt"));
            }
            candidates.add(new AlternativeQuery(exact,0));
        }
        if (criteria.nights != null) {
            LocalDate today = RoomSchedule.today(observation);
            for (int shift : List.of(-1, 1, -2, 2)) {
                var start = criteria.nights.checkin().plusDays(shift);
                var end = criteria.nights.checkout().plusDays(shift);
                if (start.isBefore(today) || end.getYear() > 9999) continue;
                var filters = new LinkedHashMap<>(common);
                filters.put("checkinDate", start.toString());
                filters.put("checkoutDate", end.toString());
                candidates.add(new AlternativeQuery(filters, shift * 1440));
            }
            return candidates;
        }

        boolean now = "Now".equals(params.get("startMode"));
        var anchor = criteria.hours.start();
        var duration = Duration.between(anchor, criteria.hours.end());
        var earliest = HourlyStay.now(observation).truncatedTo(ChronoUnit.MINUTES);
        for (int shift : now ? List.of(30, 60, 90) : List.of(-30, 30, -60, 60)) {
            var start = anchor.plusMinutes(shift);
            // Round up fractional minutes to keep a future slot when "Nhận ngay" is chosen.
            if (now && anchor.getSecond() != 0) start = start.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
            var end = start.plus(duration);
            if (start.isBefore(earliest) || end.getYear() > 9998) continue;
            var filters = new LinkedHashMap<>(common);
            filters.put("startMode", "Scheduled");
            filters.put("checkinAt", StayPolicy.iso(start));
            filters.put("checkoutAt", StayPolicy.iso(end));
            candidates.add(new AlternativeQuery(filters, shift));
        }
        return candidates;
    }
    private Map<String,Object> execute(Map<String,String> params,Integer requestedRoom) {
        Clock observation=Clock.fixed(clock.instant(),RoomSchedule.ZONE);
        try(var connection=DBConnection.getConnection()) {
            var result=execute(connection,params,requestedRoom,observation);
            attachPublicDetails(connection,result,requestedRoom);
            return result;
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    @SuppressWarnings("unchecked")
    private static void attachPublicDetails(Connection connection,Map<String,Object> result,Integer requestedRoom)throws SQLException {
        var rooms=requestedRoom==null?(List<Map<String,Object>>)result.get("rooms"):
                List.of((Map<String,Object>)result.get("room"));
        RoomPhotoController.attach(connection,rooms,requestedRoom==null);
        RoomReviewController.ratings(connection,rooms);
    }
    // Quotes use the same rules and the same JDBC transaction for all captured fields.
    Map<String,Object> execute(Connection connection,Map<String,String> params,Integer requestedRoom,Clock observation) throws SQLException {return execute(connection,params,requestedRoom,observation,0);}
    // The pricing maps are created by the typed pricing readers in PublicRoomController.room.
    Map<String,Object> execute(Connection connection,Map<String,String> params,Integer requestedRoom,Clock observation,int excludeBooking) throws SQLException {
        return execute(connection,params,requestedRoom,observation,excludeBooking,false);
    }
    private Map<String,Object> execute(Connection connection,Map<String,String> params,Integer requestedRoom,Clock observation,int excludeBooking,boolean verifiedFirst) throws SQLException {
        return execute(connection,params,requestedRoom,observation,excludeBooking,verifiedFirst,false);
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> execute(Connection connection,Map<String,String> params,Integer requestedRoom,Clock observation,int excludeBooking,boolean verifiedFirst,boolean futureOnly) throws SQLException {
            Criteria criteria=new Criteria(params,observation);
            Integer roomId=requestedRoom==null?null:RoomCatalogMigration.resolveId(connection,requestedRoom);
            List<Map<String,Object>> candidates=new ArrayList<>();Map<Integer,StayPolicy.Policy> properties=new LinkedHashMap<>();
            try(var statement=connection.prepareStatement(PublicRoomController.SELECT+(roomId==null?" WHERE p.accepting_bookings=1":" WHERE 1=1")+(roomId==null?"":" AND r.room_id=?")+(criteria.property==null?"":" AND r.property_id=?"))) {
                int index=1;if(roomId!=null)statement.setInt(index++,roomId);if(criteria.property!=null)statement.setInt(index,criteria.property);
                try(var rows=statement.executeQuery()) {while(rows.next()) {
                    Map<String,Object> room=PublicRoomController.roomFields(rows);
                    int propertyId=(Integer)room.get("propertyId");
                    if(!properties.containsKey(propertyId))properties.put(propertyId,PublicRoomController.policy(rows));
                    if(excludeBooking==0 && !rows.getBoolean("accepting_bookings")){
                        room.put("acceptingGuests",false);
                        room.put("propertyPaused",true);
                    }
                    candidates.add(room);
                }}
            }
            if(roomId!=null && candidates.isEmpty())throw ApiErrors.notFound("Không tìm thấy phòng thuộc cơ sở đang chọn!");
            Set<Integer> available=new HashSet<>();
            // One availability query per property, rather than one query per room.
            for(var entry:properties.entrySet()) {
                Period period=criteria.period(entry.getValue());
                if(futureOnly && !period.start().isAfter(HourlyStay.now(observation)))continue;
                try(var statement=connection.prepareStatement("SELECT r.room_id FROM dbo.Rooms r WHERE r.property_id=?"+(roomId==null?"":" AND r.room_id=?")+" AND r.status<>N'Bảo trì' AND NOT("+StayTiming.unavailable("r.room_id")+")")) {
                    statement.setInt(1,entry.getKey());int index=2;if(roomId!=null)statement.setInt(index++,roomId);StayTiming.bind(statement,index,excludeBooking,period.start(),period.end(),entry.getValue().buffer(),observation);
                    try(var rows=statement.executeQuery()){while(rows.next())available.add(rows.getInt(1));}
                }
            }
            List<Map<String,Object>> matches=new ArrayList<>();Map<String,Integer> excluded=new LinkedHashMap<>();
            String checkedAt=StayPolicy.iso(HourlyStay.now(observation));
            long duration=criteria.hours==null?ChronoUnit.DAYS.between(criteria.nights.checkin(),criteria.nights.checkout()):criteria.hours.hours();
            for(var room:candidates) {
                int id=((Number)room.get("roomId")).intValue();
                String reason=null;
                if(Boolean.TRUE.equals(room.get("propertyPaused")))reason="PROPERTY_PAUSED";
                else if(!Boolean.TRUE.equals(room.get("acceptingGuests")))reason="MAINTENANCE";
                else if(!available.contains(id))reason="UNAVAILABLE";
                if(roomId==null && reason!=null) {
                    excluded.merge(reason, 1, (count, increment) -> count + increment);
                    continue;
                }
                BigDecimal estimate=null;
                if("Night".equals(criteria.unit))estimate=NightlyPricing.quote((BigDecimal)room.get("price"),(Map<String,Object>)room.get("nightlyPricing"),criteria.nights.checkin(),criteria.nights.checkout()).total();
                else if(room.get("hourlyPrice") instanceof BigDecimal rate && rate.signum()>0)
                    estimate=HourlyPricing.quote(rate,(Map<String,Long>)room.get("hourlyPackages"),duration).total();
                if(reason==null) {
                    Map<?,?> facts=(Map<?,?>)room.get("facts");
                    boolean verified=Boolean.TRUE.equals(facts.get("verified"));
                    Integer capacity=bookingCapacity(facts,criteria.suggestions);
                    if(estimate==null)reason="NO_HOURLY_RATE";
                    else if(criteria.guests!=null && capacity==null)reason="CAPACITY_UNCONFIRMED";
                    else if(criteria.guests!=null && criteria.guests>capacity)reason="CAPACITY_TOO_SMALL";
                    else if(!criteria.amenities.isEmpty() && ((!verified && !criteria.suggestions) || !((List<?>)facts.get("amenities")).containsAll(criteria.amenities)))reason="AMENITY_MISMATCH";
                    else if((criteria.min!=null && estimate.compareTo(BigDecimal.valueOf(criteria.min))<0)||(criteria.max!=null && estimate.compareTo(BigDecimal.valueOf(criteria.max))>0))reason="BUDGET_MISMATCH";
                    else if(!criteria.type.isBlank() && !criteria.type.equals(room.get("roomType")))reason="TYPE_MISMATCH";
                    else if(!criteria.roomCode.isBlank() && !criteria.roomCode.equalsIgnoreCase((String) room.get("roomCode")))reason="QUERY_MISMATCH";
                    else if(!criteria.query.isBlank() && !String.join(" ",String.valueOf(room.get("roomCode")),String.valueOf(room.get("roomName")),String.valueOf(room.get("propertyName")),String.valueOf(room.get("propertyAddress"))).toLowerCase(Locale.ROOT).contains(criteria.query))reason="QUERY_MISMATCH";
                }
                room.put("estimatedRoomTotal",estimate);
                if(roomId!=null) {
                    describe(room,criteria,properties.get(room.get("propertyId")),checkedAt,duration,reason);
                    return Map.of("success",true,"room",room);
                }
                if(reason==null)matches.add(room);else excluded.merge(reason, 1, (count, increment) -> count + increment);
            }
            Comparator<Map<String,Object>> order=Comparator.comparing(room->String.valueOf(room.get("roomCode")));
            if(!"code".equals(criteria.sort)){order=Comparator.comparing(room->(BigDecimal)room.get("estimatedRoomTotal"));if("price-down".equals(criteria.sort))order=order.reversed();}
            if (verifiedFirst) {
                order = Comparator.<Map<String,Object>,Boolean>comparing(room ->
                        !Boolean.TRUE.equals(((Map<?,?>) room.get("facts")).get("verified"))).thenComparing(order);
            }
            matches.sort(order.thenComparingInt(room->((Number)room.get("roomId")).intValue()));
            int start=Math.min(criteria.offset,matches.size()),end=Math.min(start+criteria.limit,matches.size());
            var page=new ArrayList<>(matches.subList(start,end));
            for(var room:page)describe(room,criteria,properties.get(room.get("propertyId")),checkedAt,duration,null);
            return Map.of("success",true,"rooms",page,"totalMatches",matches.size(),"offset",criteria.offset,
                "hasMore",end<matches.size(),"excluded",excluded,"checkedAt",checkedAt,
                "notice","Khả dụng và giá tạm tính tại lúc tra cứu, chưa giữ chỗ. Thông tin gợi ý từ ảnh cần cơ sở xác nhận.");
    }
    static Integer bookingCapacity(Map<?,?> facts,boolean suggestions) {
        if(Boolean.TRUE.equals(facts.get("verified")))return (Integer)facts.get("maxGuests");
        if(facts.get("demoMaxGuests") instanceof Integer limit)return limit;
        return suggestions?(Integer)facts.get("suggestedGuests"):null;
    }

    private static void describe(Map<String,Object> room,Criteria criteria,StayPolicy.Policy policy,String checkedAt,long duration,String reason) {
        PublicRoomController.describe(room,policy);
        Map<?,?> facts=(Map<?,?>)room.get("facts");
        boolean verified=Boolean.TRUE.equals(facts.get("verified"));
        Map<String,Object> state=new LinkedHashMap<>();
        state.put("available",reason==null);state.put("reasonCode",reason);state.put("message",message(reason));
        state.put("capacityConfirmed",verified);state.put("capacityBasis",verified?"confirmed":facts.containsKey("demoMaxGuests")?"demo":facts.get("suggestedGuests")==null?"unknown":"suggested");
        state.put("checkedAt",checkedAt);room.put("availability",state);
        Period period=criteria.period(policy);
        room.put("selection",Map.of("billingUnit",criteria.unit,"scheduledStartAt",StayPolicy.iso(period.start()),"scheduledEndAt",StayPolicy.iso(period.end())));
        room.put(criteria.hours==null?"nights":"billedHours",duration);
    }
    private static String message(String code) {
        if(code==null)return "Còn phòng theo lịch đang tìm; giá tạm tính chưa gồm dịch vụ.";
        return switch(code) {
            case "PROPERTY_PAUSED" -> "Cơ sở đang tạm dừng nhận đơn mới.";
            case "MAINTENANCE" -> "Phòng đang tạm ngừng nhận khách.";
            case "UNAVAILABLE" -> "Phòng không còn phù hợp khung ở hoặc cần thời gian dọn. Thử thời gian/phòng khác.";
            case "NO_HOURLY_RATE" -> "Phòng chưa khai báo giá theo giờ.";
            case "CAPACITY_UNCONFIRMED" -> "Chưa rõ sức chứa phòng. Vui lòng liên hệ cơ sở.";
            case "CAPACITY_TOO_SMALL" -> "Số khách vượt sức chứa của phòng.";
            case "AMENITY_MISMATCH" -> "Chưa có đủ tiện nghi phù hợp và nguồn xác nhận bạn chọn.";
            case "BUDGET_MISMATCH" -> "Giá tạm tính cả kỳ nằm ngoài ngân sách đang chọn.";
            default -> "Phòng không khớp bộ lọc đang chọn.";
        };
    }
}
