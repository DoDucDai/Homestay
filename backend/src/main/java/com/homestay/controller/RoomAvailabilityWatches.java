package com.homestay.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.api.ApiErrors;
import com.homestay.api.ApiProblem;
import com.homestay.api.Input;
import com.homestay.db.RoomCatalogMigration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.homestay.controller.BookingWork.*;

@Service
final class RoomAvailabilityWatches {
    private static final Logger LOG = LoggerFactory.getLogger(RoomAvailabilityWatches.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final GuestRoomSearch search;
    private final Clock clock;

    RoomAvailabilityWatches(GuestRoomSearch search, Clock clock) {
        this.search = search;
        this.clock = clock;
    }

    Map<String,Object> create(int owner, Map<String,Object> request) {
        fields(request,"room","billingUnit","propertyId","guests","includeSuggestions","q","roomCode","type",
                "amenities","minTotal","maxTotal","checkinDate","checkoutDate","startMode","checkinAt","checkoutAt");
        Map<String,String> params = new LinkedHashMap<>();
        request.forEach((key, value) -> {
            if (!(value instanceof String text)) throw ApiErrors.invalid("Bộ lọc theo dõi không hợp lệ.");
            params.put(key, text);
        });
        var observation = Clock.fixed(clock.instant(), RoomSchedule.ZONE);
        var filters = GuestRoomSearch.watchFilters(params, observation);
        Integer requestedRoom = params.containsKey("room") ? Input.integer(request,"room",1,Integer.MAX_VALUE) : null;
        return transaction(connection -> {
            // Serialize an account's submissions, including retries and the active watch limit.
            one(connection,"SELECT user_id FROM dbo.Users WITH (UPDLOCK, ROWLOCK) WHERE user_id=?",owner);
            Timestamp now = utc(observation);
            update(connection,"UPDATE dbo.RoomAvailabilityWatches SET state='Expired' WHERE owner_user_id=? AND state='Watching' AND expires_at_utc<=?",owner,now);
            Integer roomId = requestedRoom == null ? null : RoomCatalogMigration.resolveId(connection,requestedRoom);
            if (roomId != null) filters.put("room", roomId.toString());
            Integer property = filters.containsKey("propertyId") ? Integer.valueOf(filters.get("propertyId")) : null;
            if(roomId!=null || property!=null)PropertyController.requireOpen(connection,roomId,property);
            Timestamp expiry = expiry(connection,filters,roomId);
            if (!expiry.after(now)) throw ApiErrors.invalid("Giờ nhận phòng đã qua. Chọn lịch khác để theo dõi.");
            String data = encode(filters);
            String fingerprint = hash(data);
            var existing = one(connection,"SELECT watch_id FROM dbo.RoomAvailabilityWatches WHERE owner_user_id=? AND filter_hash=? AND state='Watching'",owner,fingerprint);
            if (existing != null) return Map.of("success",true,"watchId",number(existing,"watch_id"));
            var active = one(connection,"SELECT COUNT(*) AS total FROM dbo.RoomAvailabilityWatches WHERE owner_user_id=? AND state='Watching'",owner);
            if (number(active,"total") >= 10) throw new ApiProblem(409,"WATCH_LIMIT","Bạn đang theo dõi 10 lịch. Hủy một lịch trước khi thêm lịch mới.");
            if (search.matchesWatch(connection,filters,roomId,observation)) {
                return Map.of("success",true,"available",true);
            }
            int id = insert(connection,"""
                    INSERT dbo.RoomAvailabilityWatches(owner_user_id,filters_json,filter_hash,state,created_at_utc,expires_at_utc,next_check_at_utc)
                    VALUES(?,?,?,'Watching',?,?,?)
                    """,owner,data,fingerprint,now,expiry,now);
            return Map.of("success",true,"watchId",id);
        });
    }

    List<Map<String,Object>> list(int owner) {
        return transaction(connection -> {
            var results = rows(connection,"""
                    SELECT TOP (100) w.watch_id AS watchId, w.filters_json AS filters,
                        CASE WHEN w.state='Watching' AND w.expires_at_utc<=? THEN 'Expired' ELSE w.state END AS state,
                        n.created_at_utc AS notifiedAt, n.read_at_utc AS readAt
                    FROM dbo.RoomAvailabilityWatches w
                    LEFT JOIN dbo.RoomAvailabilityNotices n ON n.watch_id=w.watch_id
                    WHERE w.owner_user_id=?
                    ORDER BY CASE WHEN w.state='Watching' OR (n.created_at_utc IS NOT NULL AND n.read_at_utc IS NULL) THEN 0 ELSE 1 END, w.watch_id DESC
                    """,utc(clock),owner);
            for (var row : results) {
                row.put("filters", decode((String) row.get("filters")));
                row.put("notifiedAt", utcLabel(time(row,"notifiedAt")));
                row.put("readAt", utcLabel(time(row,"readAt")));
            }
            return results;
        });
    }

    void cancel(int owner, int id) {
        transaction(connection -> {
            int changed = update(connection,"UPDATE dbo.RoomAvailabilityWatches SET state='Cancelled' WHERE watch_id=? AND owner_user_id=? AND state='Watching' AND expires_at_utc>?",id,owner,utc(clock));
            if (changed == 0) {
                var row = one(connection,"SELECT state FROM dbo.RoomAvailabilityWatches WHERE watch_id=? AND owner_user_id=?",id,owner);
                if (row == null) throw missing();
            }
            return null;
        });
    }

    void markRead(int owner, int id) {
        transaction(connection -> {
            if (update(connection,"""
                    UPDATE n SET read_at_utc=COALESCE(n.read_at_utc,?) FROM dbo.RoomAvailabilityNotices n
                    JOIN dbo.RoomAvailabilityWatches w ON w.watch_id=n.watch_id WHERE n.watch_id=? AND w.owner_user_id=?
                    """,utc(clock),id,owner) == 0) throw missing();
            return null;
        });
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 30_000)
    void checkDue() {
        Timestamp now = utc(clock);
        try {
            var due = transaction(connection -> {
                update(connection,"UPDATE TOP (100) dbo.RoomAvailabilityWatches SET state='Expired' WHERE state='Watching' AND expires_at_utc<=?",now);
                return rows(connection,"""
                        SELECT TOP (10) watch_id, filters_json FROM dbo.RoomAvailabilityWatches
                        WHERE state='Watching' AND next_check_at_utc<=? AND expires_at_utc>?
                        ORDER BY next_check_at_utc, watch_id
                        """,now,now);
            });
            for (var row : due) {
                int id = number(row,"watch_id");
                try { checkOne(id,(String) row.get("filters_json")); }
                catch (RuntimeException error) { LOG.warn("Could not check room availability watch {} ({})",id,error.getClass().getSimpleName()); }
            }
        } catch (RuntimeException error) {
            LOG.warn("Could not load due room availability watches ({})",error.getClass().getSimpleName());
        }
    }

    private void checkOne(int id, String data) {
        var observation = Clock.fixed(clock.instant(),RoomSchedule.ZONE);
        Timestamp now = utc(observation);
        int claimed = transaction(connection -> update(connection,"""
                UPDATE dbo.RoomAvailabilityWatches SET next_check_at_utc=DATEADD(second,60,CAST(? AS datetime2))
                WHERE watch_id=? AND state='Watching' AND next_check_at_utc<=? AND expires_at_utc>?
                """,now,id,now,now));
        if (claimed == 0) return;
        transaction(connection -> {
            var filters = decode(data);
            Integer room = filters.containsKey("room") ? Integer.valueOf(filters.get("room")) : null;
            boolean available;
            try { available = search.matchesWatch(connection,filters,room,observation); }
            catch (ApiProblem problem) {
                if (problem.status != 404) throw problem;
                update(connection,"UPDATE dbo.RoomAvailabilityWatches SET state='Expired' WHERE watch_id=? AND state='Watching'",id);
                return null;
            }
            Timestamp checked = utc(clock);
            if (available && update(connection,"UPDATE dbo.RoomAvailabilityWatches SET state='Notified' WHERE watch_id=? AND state='Watching' AND expires_at_utc>?",id,checked) == 1) {
                update(connection,"INSERT dbo.RoomAvailabilityNotices(watch_id,created_at_utc) VALUES(?,?)",id,checked);
            }
            return null;
        });
    }

    private static Timestamp expiry(Connection connection, Map<String,String> filters, Integer room) throws SQLException {
        if (filters.containsKey("checkinAt")) return asUtc(HourlyStay.parse(filters.get("checkinAt")));
        Integer property = filters.containsKey("propertyId") ? Integer.valueOf(filters.get("propertyId")) : null;
        var checkin = one(connection,"""
                SELECT MAX(CONVERT(char(8),p.night_checkin_time,108)) AS latest
                FROM dbo.Properties p
                WHERE (CAST(? AS int) IS NULL OR p.property_id=?)
                AND (CAST(? AS int) IS NULL OR EXISTS (SELECT 1 FROM dbo.Rooms r WHERE r.property_id=p.property_id AND r.room_id=?))
                """,property,property,room,room);
        if (checkin.get("latest") == null) throw ApiErrors.notFound("Không tìm thấy phòng hoặc cơ sở đang chọn.");
        return asUtc(LocalDate.parse(filters.get("checkinDate")).atTime(LocalTime.parse((String) checkin.get("latest"))));
    }

    private static Timestamp asUtc(LocalDateTime local) {
        return Timestamp.valueOf(local.atZone(RoomSchedule.ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
    }

    private static String utcLabel(LocalDateTime date) {
        return date == null ? null : date.atOffset(ZoneOffset.UTC).toString();
    }

    private static ApiProblem missing() {
        return ApiErrors.notFound("Không tìm thấy lịch theo dõi.");
    }

    private static String encode(Map<String,String> filters) throws SQLException {
        try { return JSON.writeValueAsString(filters); }
        catch (JsonProcessingException error) { throw new SQLException("Could not encode room watch",error); }
    }

    private static Map<String,String> decode(String data) throws SQLException {
        try { return JSON.readValue(data,new TypeReference<Map<String,String>>() {}); }
        catch (JsonProcessingException error) { throw new SQLException("Could not decode room watch",error); }
    }
}
