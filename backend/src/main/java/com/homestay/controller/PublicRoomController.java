package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.db.DBConnection;
import com.homestay.db.RoomCatalogMigration;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.util.*;

/** Public presentation fields only; booking and operational data remain protected. */
// NOTE API: Danh mục phòng công khai cho trang giới thiệu; chỉ trả trường cần trình bày, không trả khách hoặc booking.
// @...Mapping xác định phương thức HTTP và đường dẫn; @RequestBody đọc JSON,
// @PathVariable đọc ID trong URL, @RequestParam đọc tham số sau dấu ?. Quyền truy cập nằm trong SecurityConfig.
@RestController
@RequestMapping("/api/public/rooms")
public class PublicRoomController {
    static final String SELECT="SELECT r.*,p.contact_phone,p.contact_email,p.accepting_bookings,p.property_name,p.address AS property_address,p.night_checkin_time,p.night_checkout_time,p.grace_minutes,p.cleaning_minutes FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id=r.property_id";
    private static final String CARD_SELECT = """
            SELECT r.room_id, r.room_code, r.room_name, r.room_type, r.property_id,
                   p.property_name, p.address AS property_address, r.price, r.hourly_price,
                   r.hourly_package_2, r.hourly_package_4, r.hourly_package_8, r.weekend_price, r.weekend_days, r.holiday_prices,
                   r.guest_details, r.guest_details_source, r.guest_details_revision, r.guest_details_verified_at_utc
            FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id = r.property_id
            """;

    // NOTE API: GET /api/public/rooms xem danh sách phòng giới thiệu mà không cần đăng nhập.
    // Ẩn phòng bảo trì; dữ liệu gồm tên, loại, giá, mô tả và cơ sở, không phải cam kết phòng trống theo lịch.
    @GetMapping
    public List<Map<String,Object>> list() { return read(null, false); }

    @GetMapping(params = "view=cards")
    public List<Map<String,Object>> cards() { return read(null, true); }

    @GetMapping("/summary")
    public Map<String,Object> summary() {
        String sql = """
                SELECT r.property_id, r.room_type, COUNT(*) AS rooms
                FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id = r.property_id
                WHERE p.accepting_bookings=1 AND r.status <> N'Bảo trì'
                GROUP BY r.property_id, r.room_type
                ORDER BY r.room_type
                """;
        Set<Integer> properties = new HashSet<>();
        Set<String> types = new LinkedHashSet<>();
        int total = 0;
        try (var connection = DBConnection.getConnection();
             var statement = connection.prepareStatement(sql);
             var rows = statement.executeQuery()) {
            while (rows.next()) {
                total += rows.getInt("rooms");
                properties.add(rows.getInt("property_id"));
                types.add(rows.getString("room_type"));
            }
        } catch (SQLException error) {
            throw new ApiProblem(503, "CATALOG_UNAVAILABLE", "Chưa tải được thống kê phòng.");
        }
        return Map.of("roomCount", total, "propertyCount", properties.size(), "roomTypes", types);
    }

    @GetMapping("/booking-terms")
    public Map<String,String> bookingTerms() { return BookingTerms.CURRENT; }

    // NOTE API: GET /api/public/rooms/{id} xem chi tiết công khai của một phòng.
    // Phòng bảo trì vẫn đọc được qua liên kết cũ với acceptingGuests=false; ID không tồn tại trả 404.
    @GetMapping("/{id}")
    public Map<String,Object> detail(@PathVariable int id) {
        Input.id(id);
        var rows=read(id, false);
        if(rows.isEmpty()) throw new ApiProblem(404,"NOT_FOUND","Phòng không còn trong danh mục giới thiệu.");
        return rows.get(0);
    }
    // NOTE BACKEND: Đọc trường công khai của phòng và cơ sở, ẩn phòng bảo trì; có ID thì lọc một phòng và xử lý ánh xạ ID cũ.
    private List<Map<String,Object>> read(Integer id, boolean cardsOnly) {
        String sql=(cardsOnly ? CARD_SELECT : SELECT)+" WHERE p.accepting_bookings=1"+(id==null?" AND r.status<>N'Bảo trì'":"")
            +(id==null?" ORDER BY r.room_code":" AND r.room_id=?");
        try(Connection conn=DBConnection.getConnection();PreparedStatement st=conn.prepareStatement(sql)) {
            if(id!=null)st.setInt(1,RoomCatalogMigration.resolveId(conn,id));
            List<Map<String,Object>> rows=new ArrayList<>();
            try(ResultSet rs=st.executeQuery()) {
                while(rs.next()) {
                    rows.add(cardsOnly ? cardFields(rs) : room(rs));
                }
            }
            RoomPhotoController.attach(conn,rows,cardsOnly);
            RoomReviewController.ratings(conn,rows);
            return rows;
        } catch(SQLException error) { throw new ApiProblem(503,"CATALOG_UNAVAILABLE","Chưa tải được thông tin phòng. Vui lòng thử lại."); }
    }
    static Map<String,Object> room(ResultSet rs) throws SQLException {
        Map<String,Object> row=roomFields(rs);
        describe(row,policy(rs));
        return row;
    }
    private static Map<String,Object> listingFields(ResultSet rs) throws SQLException {
        Map<String,Object> row=new LinkedHashMap<>();
        row.put("roomId",rs.getInt("room_id"));row.put("roomCode",rs.getString("room_code"));
        row.put("roomName",rs.getString("room_name"));row.put("roomType",rs.getString("room_type"));
        row.put("propertyId",rs.getInt("property_id"));row.put("propertyName",rs.getString("property_name"));row.put("propertyAddress",rs.getString("property_address"));
        row.put("price",rs.getBigDecimal("price"));row.put("hourlyPrice",rs.getBigDecimal("hourly_price"));
        row.put("hourlyPackages",HourlyPricing.packages(rs));row.put("nightlyPricing",NightlyPricing.room(rs));
        return row;
    }

    private static Map<String,Object> cardFields(ResultSet rs) throws SQLException {
        var row = listingFields(rs);
        var facts = RoomGuestDetails.readFacts(rs);
        facts.keySet().retainAll(Set.of("verified", "maxGuests", "demoMaxGuests", "suggestedGuests", "source"));
        row.put("facts", facts);
        return row;
    }

    static Map<String,Object> roomFields(ResultSet rs) throws SQLException {
        var row = listingFields(rs);
        row.put("description",rs.getString("description"));row.put("facts",RoomGuestDetails.readFacts(rs));
        if(!rs.getString("contact_phone").isBlank())row.put("propertyPhone",rs.getString("contact_phone"));
        if(!rs.getString("contact_email").isBlank())row.put("propertyEmail",rs.getString("contact_email"));
        row.put("acceptingGuests",!"Bảo trì".equals(rs.getString("status")));
        return row;
    }
    static StayPolicy.Policy policy(ResultSet rs) throws SQLException {
        return new StayPolicy.Policy(StayPolicy.VERSION,rs.getTime("night_checkin_time").toLocalTime(),
            rs.getTime("night_checkout_time").toLocalTime(),rs.getInt("grace_minutes"),rs.getInt("cleaning_minutes"));
    }
    static void describe(Map<String,Object> room,StayPolicy.Policy policy) {
        room.put("photos",RoomGuestDetails.photoLibrary((String)room.get("roomCode")));
        room.put("stayPolicy",policy.fields());
    }
}
