package com.homestay.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.api.*;
import com.homestay.db.DBConnection;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** Public room facts are distinct from operational notes and keep their evidence source. */
@Service
public final class RoomGuestDetails {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Pattern CODE=Pattern.compile("^(?:(?:DEMO-)?P|ROOM\\s*)([0-9]{3})$",Pattern.CASE_INSENSITIVE);
    static final Map<String,String> AMENITIES;
    private static final Map<String,Map<String,Object>> PHOTOS;
    static {
        Map<String,String> names=new LinkedHashMap<>();
        names.put("wifi","Wi-Fi");names.put("air_conditioning","Điều hòa");names.put("kitchen","Khu bếp");
        names.put("projector","Máy chiếu");names.put("bathtub","Bồn tắm");names.put("balcony","Ban công");
        names.put("private_bathroom","Phòng tắm riêng");names.put("hot_water","Nước nóng");
        names.put("toiletries","Đồ dùng vệ sinh");names.put("sofa","Sofa");names.put("reading_corner","Góc đọc / thư giãn");
        AMENITIES=Collections.unmodifiableMap(names);
        try(var input=RoomGuestDetails.class.getResourceAsStream("/room-guest-details.json")) {
            if(input==null)throw new IllegalStateException("Missing room photo catalog");
            Map<String,Map<String,Object>> photos=new HashMap<>();
            for(var entry:JSON.readTree(input).get("rooms")) {
                String number=entry.get("number").asText(),url=entry.get("photo").get("url").asText();
                if(!number.matches("[0-9]{3}") || !url.equals("/css/images/rooms/room-"+number+".webp"))throw new IllegalStateException("Invalid approved room image");
                photos.put(number,JSON.convertValue(entry.get("photo"),new TypeReference<Map<String,Object>>(){}));
            }
            PHOTOS=Collections.unmodifiableMap(photos);
        } catch(Exception error) {throw new ExceptionInInitializerError(error);}
    }
    private final Clock clock;
    public RoomGuestDetails(Clock clock){this.clock=clock;}
    static List<Map<String,Object>> photoLibrary(String code) {
        var match=CODE.matcher(code==null?"":code.trim());
        if(!match.matches() || !PHOTOS.containsKey(match.group(1)))return List.of();
        return List.of(PHOTOS.get(match.group(1)));
    }
    static List<String> amenities(Object value) {
        if(value==null)return List.of();
        if(!(value instanceof List<?> list) || list.size()>AMENITIES.size())throw ApiErrors.invalid("Danh sách tiện nghi không hợp lệ!");
        Set<String> unique=new LinkedHashSet<>();
        for(Object code:list) {
            if(!(code instanceof String text) || !AMENITIES.containsKey(text) || !unique.add(text))throw ApiErrors.invalid("Tiện nghi không hợp lệ hoặc bị lặp!");
        }
        return List.copyOf(unique);
    }
    private static Integer optionalInteger(Map<String,Object> fields,String key,int max) {
        return fields.get(key)==null?null:Input.integer(fields,key,1,max);
    }
    // Booking limits for the bundled demo catalog only. Never certify an illustration
    // or replace an administrator's explicitly saved draft or verified capacity.
    static Integer demoLimit(String code,String type,String source,Object image) {
        if(!"image".equals(source) || type==null)return null;
        var match=CODE.matcher(code==null?"":code.trim());
        if(!match.matches())return null;
        var photo=PHOTOS.get(match.group(1));
        if(photo==null || !photo.get("url").equals(image))return null;
        return switch(type) {
            case "Single" -> 1;
            case "Double","VIP" -> 2;
            case "Family" -> 4;
            default -> null;
        };
    }

    static Map<String,Object> readFacts(ResultSet rows) throws SQLException {
        String raw=rows.getString("guest_details"),source=rows.getString("guest_details_source");
        Map<String,Object> stored;
        try {stored=raw==null?Map.of():JSON.readValue(raw,new TypeReference<Map<String,Object>>(){});}
        catch(Exception error){throw new SQLException("Invalid saved room details",error);}
        if(stored==null)throw new SQLException("Missing saved room facts object");
        Integer maximum=optionalInteger(stored,"maxGuests",20),suggested=optionalInteger(stored,"suggestedGuests",20);
        Timestamp verifiedAt=rows.getTimestamp("guest_details_verified_at_utc");
        boolean verified="confirmed".equals(source) && verifiedAt!=null && maximum!=null;
        Map<String,Object> facts=new LinkedHashMap<>();
        facts.put("source",source==null?"unknown":source);facts.put("verified",verified);
        facts.put("maxGuests",verified?maximum:null);facts.put("suggestedGuests",verified?null:suggested);
        Integer demo=demoLimit(rows.getString("room_code"),rows.getString("room_type"),source,stored.get("sourceImage"));
        if(demo!=null)facts.put("demoMaxGuests",demo);
        facts.put("bedCount",optionalInteger(stored,"bedCount",20));facts.put("bedType",stored.get("bedType"));
        facts.put("amenities",amenities(stored.get("amenities")));facts.put("evidenceNote",stored.get("evidenceNote"));
        facts.put("revision",rows.getInt("guest_details_revision"));
        facts.put("verifiedAt",verified&&verifiedAt!=null?verifiedAt.toLocalDateTime().atOffset(ZoneOffset.UTC).toString():null);
        return facts;
    }
    public Map<String,Object> get(AppUser actor,int roomId) {
        admin(actor);Input.id(roomId);
        try(var connection=DBConnection.getConnection();var statement=connection.prepareStatement("SELECT room_id,room_code,room_type,guest_details,guest_details_source,guest_details_revision,guest_details_verified_at_utc FROM dbo.Rooms WHERE room_id=?")) {
            statement.setInt(1,roomId);try(var rows=statement.executeQuery()) {
                if(!rows.next())throw ApiErrors.notFound("Không tìm thấy phòng!");
                Map<String,Object> result=new LinkedHashMap<>(readFacts(rows));result.put("roomId",roomId);result.put("roomCode",rows.getString("room_code"));return result;
            }
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    public Map<String,Object> save(AppUser actor,int roomId,Map<String,Object> body) {
        admin(actor);Input.id(roomId);
        if(body==null || !(body.get("verified") instanceof Boolean))throw ApiErrors.invalid("Cần chọn thông tin đã được xác nhận hay còn dự kiến!");
        boolean verified=Boolean.TRUE.equals(body.get("verified"));
        Integer maximum=optionalInteger(body,"maxGuests",20),suggested=optionalInteger(body,"suggestedGuests",20);
        if(verified && maximum==null)throw ApiErrors.invalid("Nhập sức chứa tối đa đã xác nhận (1–20 khách)!");
        Map<String,Object> fields=new LinkedHashMap<>();fields.put("maxGuests",verified?maximum:null);
        fields.put("suggestedGuests",verified?null:suggested);fields.put("bedCount",optionalInteger(body,"bedCount",20));
        String bed=Input.text(body,"bedType",80,false,"").trim();fields.put("bedType",bed.isBlank()?null:bed);
        fields.put("amenities",amenities(body.get("amenities")));
        fields.put("evidenceNote",Input.text(body,"evidenceNote",500,false,verified?"Cơ sở đã xác nhận thông tin phòng.":"Thông tin dự kiến, cần cơ sở xác nhận."));
        int revision=Input.integer(body,"expectedRevision",0,Integer.MAX_VALUE);
        return RoomSchedule.transaction(connection -> {
            RoomSchedule.lockRoom(connection,roomId);
            try(var statement=connection.prepareStatement("UPDATE dbo.Rooms SET guest_details=?,guest_details_source=?,guest_details_verified_at_utc=?,guest_details_updated_by=?,guest_details_revision=guest_details_revision+1 WHERE room_id=? AND guest_details_revision=?")) {
                try {statement.setString(1,JSON.writeValueAsString(fields));}catch(Exception error){throw new SQLException("Cannot save room facts",error);}
                statement.setString(2,verified?"confirmed":"draft");
                statement.setTimestamp(3,verified?Timestamp.valueOf(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC)):null);
                statement.setInt(4,actor.userId());statement.setInt(5,roomId);statement.setInt(6,revision);
                if(statement.executeUpdate()!=1)throw new ApiProblem(409,"DETAILS_CHANGED","Thông tin phòng vừa được sửa. Hãy tải lại trước khi lưu!");
            }
            return Map.of("success",true,"revision",revision+1,"message","Đã lưu thông tin dành cho khách!");
        },"Không thể lưu thông tin phòng!");
    }
    private static void admin(AppUser actor) {
        if(actor==null || !actor.isEnabled())throw new ApiProblem(401,"UNAUTHENTICATED","Vui lòng đăng nhập lại!");
        if(!"admin".equals(actor.role()))throw new ApiProblem(403,"FORBIDDEN","Chỉ admin được xác nhận thông tin phòng!");
    }
}
