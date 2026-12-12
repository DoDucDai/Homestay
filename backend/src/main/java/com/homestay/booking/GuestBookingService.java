package com.homestay.booking;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.*;
import com.homestay.api.*;
import com.homestay.db.DBConnection;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.util.*;

/** All queries scope the booking to the session account before returning any data. */
@Service
public final class GuestBookingService {
    private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final String BOOKING_SELECT="""
        SELECT b.booking_id,b.billing_unit,b.checkin_date,b.checkout_date,b.checkin_at,b.checkout_at,
            COALESCE(gs.guests,TRY_CONVERT(int,JSON_VALUE(g.accepted_snapshot,'$.guests'))) AS current_guests,b.status,b.created_at,b.price_per_night,b.price_per_hour,b.hold_expires_at,g.reference,g.amount_due,g.quote_id,g.quote_version,g.accepted_at_utc,
            b.scheduled_start_at,b.scheduled_end_at,b.actual_checkin_at,b.actual_checkout_at,b.extension_total,
            CASE WHEN b.status='PendingPayment' THEN
                (SELECT COALESCE(SUM(CASE WHEN e.kind='Receipt' THEN e.amount ELSE -e.amount END),0)
                 FROM dbo.PaymentEntries e WHERE e.booking_id=b.booking_id) END AS hold_net_received,
            r.room_id,r.room_code,r.room_name,r.room_type,p.property_id,p.property_name,p.address AS property_address
        FROM dbo.Bookings b LEFT JOIN dbo.BookingGuestState gs ON gs.booking_id=b.booking_id LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id JOIN dbo.Rooms r ON r.room_id=b.room_id
        JOIN dbo.Properties p ON p.property_id=r.property_id
        """;
    private static final List<String> INVOICE_FIELDS=List.of("paymentId","bookingId","roomCode","roomName",
        "billingUnit","checkinDate","checkoutDate","checkinAt","checkoutAt","billedHours","nights",
        "pricePerNight","pricePerHour","roomTotal","serviceTotal","grandTotal","voucherCode","discountAmount","roomSubtotal","bookedRoomTotal","extensionTotal","overstayTotal",
        "overstaySeconds","overstayHours","scheduledStartAt","scheduledEndAt","actualCheckinAt","actualCheckoutAt","roomReadyAt",
        "paymentMethod","paymentStatus","paidAt","snapshotEstimated");
    private static final List<String> SERVICE_FIELDS=List.of("bookingServiceId","serviceName","quantity",
        "unitPrice","totalPrice","snapshotEstimated");

    private final java.time.Clock clock;
    public GuestBookingService(java.time.Clock clock){this.clock=clock;}

    @FunctionalInterface private interface Read<T> { T execute(Connection connection) throws SQLException; }

    private <T> T read(Read<T> work) {
        try(var connection=DBConnection.getConnection()) { return work.execute(connection); }
        catch(SQLException error) { throw ApiErrors.databaseFailure(error); }
    }

    public List<Map<String,Object>> list(AppUser actor,String status,Integer beforeId,int limit) {
        int owner=BookingOwnership.userId(actor);
        if(limit<1 || limit>100) throw ApiErrors.invalid("Số đặt phòng mỗi trang phải từ 1 đến 100!");
        if(beforeId!=null) Input.id(beforeId);
        String filter=status==null || status.isBlank() || "all".equals(status)?null:
            Input.oneOf(status,Set.of("Confirmed","CheckedIn","CheckedOut","Cancelled","PendingPayment","Expired","NoShow"),"Trạng thái booking");
        return read(connection -> {
            String sql=BOOKING_SELECT.replace("SELECT b.booking_id","SELECT TOP (?) b.booking_id")
                +" WHERE b.booker_user_id=?"+(filter==null?"":expiredFilter(filter)?" AND (b.status='Expired' OR (b.status='PendingPayment' AND b.hold_expires_at<=?))":"PendingPayment".equals(filter)?" AND b.status='PendingPayment' AND b.hold_expires_at>?":" AND b.status=?")
                +(beforeId==null?"":" AND b.booking_id<?")+" ORDER BY b.booking_id DESC";
            try(var statement=connection.prepareStatement(sql)) {
                int index=1;
                statement.setInt(index++,limit);statement.setInt(index++,owner);
                if(filter!=null){if(expiredFilter(filter)||"PendingPayment".equals(filter))statement.setTimestamp(index++,Timestamp.valueOf(java.time.LocalDateTime.now(clock.withZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")))));else statement.setString(index++,filter);}
                if(beforeId!=null) statement.setInt(index,beforeId);
                try(var rows=statement.executeQuery()) {
                    List<Map<String,Object>> result=new ArrayList<>();
                    while(rows.next()) result.add(booking(rows));
                    return result;
                }
            }
        });
    }

    private static boolean expiredFilter(String filter){return "Expired".equals(filter);}

    public Map<String,Object> detail(AppUser actor,int bookingId) {
        int owner=BookingOwnership.userId(actor);Input.id(bookingId);
        return read(connection -> {
            try(var statement=connection.prepareStatement(BOOKING_SELECT.replace("SELECT b.booking_id", "SELECT JSON_QUERY(g.accepted_snapshot,'$.terms') AS accepted_terms,"
                    +"JSON_VALUE(g.accepted_snapshot,'$.voucherCode') AS held_code,"
                    +"JSON_VALUE(g.accepted_snapshot,'$.discountAmount') AS held_discount,b.booking_id")+" WHERE b.booker_user_id=? AND b.booking_id=?")) {
                statement.setInt(1,owner);statement.setInt(2,bookingId);
                try(var rows=statement.executeQuery()) {
                    if(!rows.next()) throw BookingOwnership.missing();
                    var detail=booking(rows);
                    if("PendingPayment".equals(detail.get("status")) && rows.getString("held_code")!=null){
                        detail.put("voucherCode",rows.getString("held_code"));
                        detail.put("discountAmount",rows.getBigDecimal("held_discount"));
                    }
                    String terms=rows.getString("accepted_terms");
                    if(terms!=null) {
                        try {detail.put("acceptedTerms",JSON.readValue(terms,new TypeReference<Map<String,Object>>(){}));}
                        catch(com.fasterxml.jackson.core.JsonProcessingException e) {throw new SQLException("Invalid accepted terms",e);}
                    }
                    return detail;
                }
            }
        });
    }

    public List<Map<String,Object>> services(AppUser actor,int bookingId) {
        int owner=BookingOwnership.userId(actor);Input.id(bookingId);
        return read(connection -> {
            try(var statement=connection.prepareStatement("""
                SELECT s.id,s.service_name_snapshot,s.quantity,s.unit_price_snapshot,s.total_price,s.snapshot_estimated
                FROM dbo.Bookings b LEFT JOIN dbo.Booking_Services s ON s.booking_id=b.booking_id AND NOT EXISTS(SELECT 1 FROM dbo.GuestServiceRequests q WHERE q.booking_service_id=s.id AND q.status='Voided')
                WHERE b.booker_user_id=? AND b.booking_id=? ORDER BY s.id
                """)) {
                statement.setInt(1,owner);statement.setInt(2,bookingId);
                try(var rows=statement.executeQuery()) {
                    if(!rows.next()) throw BookingOwnership.missing();
                    List<Map<String,Object>> result=new ArrayList<>();
                    do {
                        if(rows.getObject("id")==null) continue;
                        Map<String,Object> service=new LinkedHashMap<>();
                        service.put("bookingServiceId",rows.getInt("id"));
                        service.put("serviceName",rows.getString("service_name_snapshot"));
                        service.put("quantity",rows.getInt("quantity"));
                        service.put("unitPrice",rows.getBigDecimal("unit_price_snapshot"));
                        service.put("totalPrice",rows.getBigDecimal("total_price"));
                        service.put("snapshotEstimated",rows.getBoolean("snapshot_estimated"));
                        result.add(service);
                    } while(rows.next());
                    return result;
                }
            }
        });
    }

    public List<Map<String,Object>> payments(AppUser actor,int bookingId) {
        int owner=BookingOwnership.userId(actor);Input.id(bookingId);
        return read(connection -> {
            try(var statement=connection.prepareStatement("""
                SELECT p.payment_id,p.booking_id,p.room_total,p.service_total,p.grand_total,
                    p.payment_method,p.payment_status,p.paid_at
                FROM dbo.Bookings b LEFT JOIN dbo.Payments p ON p.booking_id=b.booking_id
                WHERE b.booker_user_id=? AND b.booking_id=? ORDER BY p.payment_id DESC
                """)) {
                statement.setInt(1,owner);statement.setInt(2,bookingId);
                try(var rows=statement.executeQuery()) {
                    if(!rows.next()) throw BookingOwnership.missing();
                    List<Map<String,Object>> result=new ArrayList<>();
                    do {
                        if(rows.getObject("payment_id")==null) continue;
                        Map<String,Object> payment=new LinkedHashMap<>();
                        payment.put("paymentId",rows.getInt("payment_id"));payment.put("bookingId",rows.getInt("booking_id"));
                        payment.put("roomTotal",rows.getBigDecimal("room_total"));payment.put("serviceTotal",rows.getBigDecimal("service_total"));
                        payment.put("grandTotal",rows.getBigDecimal("grand_total"));
                        payment.put("paymentMethod",rows.getString("payment_method"));payment.put("paymentStatus",rows.getString("payment_status"));
                        payment.put("paidAt",timestamp(rows,"paid_at"));result.add(payment);
                    } while(rows.next());
                    return result;
                }
            }
        });
    }

    public Map<String,Object> invoice(AppUser actor,int paymentId) {
        int owner=BookingOwnership.userId(actor);Input.id(paymentId);
        return read(connection -> {
            try(var statement=connection.prepareStatement("""
                SELECT p.invoice_snapshot,p.booking_id FROM dbo.Payments p
                JOIN dbo.Bookings b ON b.booking_id=p.booking_id WHERE b.booker_user_id=? AND p.payment_id=?
                """)) {
                statement.setInt(1,owner);statement.setInt(2,paymentId);
                try(var rows=statement.executeQuery()) {
                    if(!rows.next()) throw BookingOwnership.missing();
                    String snapshot=rows.getString("invoice_snapshot");
                    if(snapshot==null) throw new ApiProblem(409,"INVOICE_UNAVAILABLE","Chứng từ chưa có bản lưu. Vui lòng liên hệ cơ sở!");
                    Map<String,Object> invoice;
                    try { invoice=JSON.readValue(snapshot,new TypeReference<Map<String,Object>>(){}); }
                    catch(Exception error) { throw invalidInvoice(); }
                    if(invoice==null || !Objects.equals(invoice.get("paymentId"),paymentId)
                            || !Objects.equals(invoice.get("bookingId"),rows.getInt("booking_id"))) throw invalidInvoice();
                    Map<String,Object> safe=project(invoice,INVOICE_FIELDS);
                    if(!(invoice.get("services") instanceof List<?> services)) throw invalidInvoice();
                    List<Map<String,Object>> lines=new ArrayList<>();
                    for(Object value:services) {
                        if(!(value instanceof Map<?,?> service)) throw invalidInvoice();
                        lines.add(project(service,SERVICE_FIELDS));
                    }
                    safe.put("services",lines);
                    return Map.of("success",true,"invoice",safe);
                }
            }
        });
    }

    private static Map<String,Object> project(Map<?,?> source,List<String> fields) {
        Map<String,Object> result=new LinkedHashMap<>();
        for(String field:fields) if(source.containsKey(field)) {
            Object value=source.get(field);
            if(value!=null && !(value instanceof String || value instanceof Number || value instanceof Boolean))
                throw invalidInvoice();
            result.put(field,value);
        }
        return result;
    }

    private static ApiProblem invalidInvoice() {
        return new ApiProblem(409,"INVOICE_UNAVAILABLE","Bản lưu chứng từ chưa hợp lệ. Vui lòng liên hệ cơ sở!");
    }

    private static String timestamp(ResultSet rows,String column) throws SQLException {
        Timestamp value=rows.getTimestamp(column);
        return value==null?null:value.toLocalDateTime().toString();
    }

    private Map<String,Object> booking(ResultSet rows) throws SQLException {
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("guests",rows.getObject("current_guests"));result.put("bookingId",rows.getInt("booking_id"));result.put("billingUnit",rows.getString("billing_unit"));
        result.put("checkinDate",rows.getString("checkin_date"));result.put("checkoutDate",rows.getString("checkout_date"));
        result.put("checkinAt",timestamp(rows,"checkin_at"));result.put("checkoutAt",timestamp(rows,"checkout_at"));
        String state=rows.getString("status");Timestamp expires=rows.getTimestamp("hold_expires_at");
        if("PendingPayment".equals(state)&&expires!=null&&!java.time.LocalDateTime.now(clock.withZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"))).isBefore(expires.toLocalDateTime()))state="Expired";
        result.put("status",state);result.put("holdExpiresAt",expires==null?null:expires.toLocalDateTime().atOffset(java.time.ZoneOffset.ofHours(7)).toString());
        result.put("canCancelHold","PendingPayment".equals(state)&&rows.getBigDecimal("hold_net_received").signum()<=0);
        result.put("reference",rows.getString("reference"));result.put("amountDue",rows.getBigDecimal("amount_due"));result.put("quoteId",rows.getString("quote_id"));result.put("quoteVersion",rows.getObject("quote_version"));result.put("acceptedAt",timestamp(rows,"accepted_at_utc"));result.put("paymentAvailable",false);result.put("createdAt",timestamp(rows,"created_at"));
        result.put("pricePerNight",rows.getBigDecimal("price_per_night"));result.put("pricePerHour",rows.getBigDecimal("price_per_hour"));
        for(String field:List.of("scheduled_start_at","scheduled_end_at","actual_checkin_at","actual_checkout_at")) {
            String key=switch(field) {case "scheduled_start_at" -> "scheduledStartAt";case "scheduled_end_at" -> "scheduledEndAt";
                case "actual_checkin_at" -> "actualCheckinAt";default -> "actualCheckoutAt";};
            Timestamp time=rows.getTimestamp(field);
            result.put(key,time==null?null:time.toLocalDateTime().atOffset(java.time.ZoneOffset.ofHours(7)).toString());
        }
        result.put("extensionTotal",rows.getBigDecimal("extension_total"));
        result.put("roomId",rows.getInt("room_id"));result.put("roomCode",rows.getString("room_code"));
        result.put("roomName",rows.getString("room_name"));result.put("roomType",rows.getString("room_type"));
        result.put("propertyId",rows.getInt("property_id"));result.put("propertyName",rows.getString("property_name"));
        result.put("propertyAddress",rows.getString("property_address"));
        return result;
    }
}
