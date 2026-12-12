package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.booking.BookingOwnership;
import com.homestay.booking.GuestBookingService;
import com.homestay.db.DBConnection;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Payment-required reservations. This service cannot mark money received or check in a guest. */
@Service
public final class GuestConfirmationService {
    private final Clock clock;
    private final GuestQuoteService quotes;
    private final GuestBookingService bookings;
    private final GuestServices services;
    public GuestConfirmationService(Clock clock,GuestQuoteService quotes,GuestBookingService bookings,GuestServices services){this.clock=clock;this.quotes=quotes;this.bookings=bookings;this.services=services;}
    private record Request(String quoteId,int version,String terms,Map<String,Object> contact,String key,String hash){}
    @FunctionalInterface private interface Work {Map<String,Object> run(Connection connection,Clock observation)throws SQLException;}
    private Map<String,Object> transaction(Work work){
        try(var connection=DBConnection.getConnection()){
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);connection.setAutoCommit(false);
            try{var result=work.run(connection,Clock.fixed(clock.instant().truncatedTo(ChronoUnit.SECONDS),RoomSchedule.ZONE));connection.commit();return result;}
            catch(RuntimeException|SQLException error){connection.rollback();throw error;}
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    @SuppressWarnings("unchecked") private static Request validate(Map<String,Object> body,String key){
        if(body==null||!body.keySet().equals(Set.of("quoteId","expectedVersion","acceptedTermsVersion","acceptedTerms","contact"))||!Boolean.TRUE.equals(body.get("acceptedTerms")))
            throw ApiErrors.invalid("Cần xác nhận đúng báo giá và điều kiện, kèm thông tin liên hệ; không gửi số tiền hoặc người đặt.");
        if(key==null||!key.matches("[A-Za-z0-9_-]{16,64}"))throw ApiErrors.invalid("Idempotency-Key cần 16–64 ký tự chữ, số, gạch ngang hoặc gạch dưới.");
        String quote=Input.text(body,"quoteId",36,true,null),terms=Input.text(body,"acceptedTermsVersion",80,true,null);int version=Input.integer(body,"expectedVersion",1,Integer.MAX_VALUE);
        if(!(body.get("contact") instanceof Map<?,?> raw)||!Set.of("fullName","phone","email","companions").containsAll(raw.keySet()))throw ApiErrors.invalid("Thông tin liên hệ cần họ tên, điện thoại, email và danh sách tên người đi cùng nếu có.");
        Map<String,Object> input=(Map<String,Object>)raw,contact=new LinkedHashMap<>();
        contact.put("fullName",Input.text(input,"fullName",100,true,null));contact.put("phone",Input.phone(Input.text(input,"phone",15,true,null)));contact.put("email",Input.email(Input.text(input,"email",100,false,"")));
        Object people=input.getOrDefault("companions",List.of());if(!(people instanceof List<?> list)||list.size()>19)throw ApiErrors.invalid("Danh sách người đi cùng không hợp lệ.");
        List<String> names=new ArrayList<>();for(Object item:(List<?>)people){if(!(item instanceof String name)||name.isBlank()||name.trim().length()>100)throw ApiErrors.invalid("Tên người đi cùng cần 1–100 ký tự.");names.add(name.trim());}contact.put("companions",names);
        String canonical;try{canonical=GuestQuoteService.encode(Map.of("quoteId",quote,"version",version,"terms",terms,"contact",contact));}catch(SQLException error){throw ApiErrors.databaseFailure(error);}
        try{return new Request(quote,version,terms,contact,key,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8))));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    public Map<String,Object> confirm(AppUser actor,Map<String,Object> body,String key){
        BookingOwnership.userId(actor);Request request=validate(body,key);
        // A first read only locates the immutable quote's room; authorization is repeated under lock.
        int room=quotes.locateRoom(actor,request.quoteId());
        return transaction((connection,observation)->{
            GuestQuoteService.lockActor(connection,actor);
            var replay=replay(connection,actor,request,observation);if(replay!=null)return replay;
            if(!quotes.bookingEnabled)throw new ApiProblem(503,"BOOKING_NOT_OPEN","Đặt phòng trực tuyến chưa sẵn sàng. Vui lòng liên hệ cơ sở để xác nhận và thanh toán.");
            RoomSchedule.lockRoom(connection,room);
            var reviewed=quotes.reviewLocked(connection,actor,request.quoteId(),request.version(),observation);
            if(reviewed instanceof ApiErrors.Body)return reviewed;
            var saved=GuestQuoteService.load(connection,actor,request.quoteId(),true);
            var terms=(Map<?,?>)saved.snapshot().get("terms");
            if(!Objects.equals(terms.get("version"),request.terms()))throw new ApiProblem(409,"TERMS_CHANGED","Điều kiện không khớp báo giá. Hãy đọc và xác nhận lại.");
            int guests=((Number)saved.snapshot().get("guests")).intValue();
            if(((List<?>)request.contact().get("companions")).size()>guests-1)throw ApiErrors.invalid("Số tên người đi cùng vượt số khách trong báo giá.");
            LocalDateTime now=HourlyStay.now(observation);
            try(var statement=connection.prepareStatement("SELECT COUNT(*) FROM dbo.Bookings WHERE booker_user_id=? AND status='PendingPayment' AND hold_expires_at>?")){
                statement.setInt(1,actor.userId());statement.setTimestamp(2,Timestamp.valueOf(now));try(var rows=statement.executeQuery()){rows.next();if(rows.getInt(1)>=3)throw new ApiProblem(429,"HOLD_LIMIT","Bạn đang có 3 đặt phòng chờ thanh toán. Hãy thanh toán, hủy hoặc chờ hết hạn trước khi giữ thêm.");}
            }
            @SuppressWarnings("unchecked") var selection=(Map<String,Object>)reviewed.get("reviewedSelection");
            LocalDateTime start=HourlyStay.parse(selection.get("scheduledStartAt").toString()),end=HourlyStay.parse(selection.get("scheduledEndAt").toString());
            if(!end.isAfter(now))throw new ApiProblem(409,"QUOTE_UNAVAILABLE","Khung ở đã kết thúc. Hãy chọn lại lịch.");
            StayPolicy.Policy policy=StayPolicy.capture(connection,room);StayTiming.requireAvailable(connection,room,start,end,policy.buffer(),0,observation);
            LocalDateTime expiry=now.plusMinutes(15);if(end.isBefore(expiry))expiry=end;
            Map<String,Object> accepted=new LinkedHashMap<>(saved.snapshot());accepted.put("selection",selection);
            int booking=insertBooking(connection,actor,room,accepted,start,end,expiry,now);
            StayTiming.capture(connection,booking,policy,start,end);
            try(var statement=connection.prepareStatement("INSERT dbo.GuestBookingReservations(booking_id,quote_id,creator_user_id,idempotency_key,request_hash,reference,quote_version,accepted_at_utc,accepted_snapshot,contact_snapshot,amount_due) VALUES(?,?,?,?,?,?,?,?,?,?,?)")){
                statement.setInt(1,booking);statement.setString(2,request.quoteId());statement.setInt(3,actor.userId());statement.setString(4,request.key());statement.setString(5,request.hash());statement.setString(6,"HS-"+UUID.randomUUID().toString().replace("-","").substring(0,20).toUpperCase(Locale.ROOT));statement.setInt(7,saved.version());
                statement.setTimestamp(8,Timestamp.valueOf(LocalDateTime.ofInstant(observation.instant(),ZoneOffset.UTC)));statement.setString(9,GuestQuoteService.encode(accepted));statement.setString(10,GuestQuoteService.encode(request.contact()));statement.setBigDecimal(11,new BigDecimal(accepted.get("grandTotal").toString()));statement.executeUpdate();
            }
            Vouchers.hold(connection,booking,actor.userId(),accepted,expiry,clock);
            services.capture(connection,booking,actor,accepted);
            GuestSearchMetrics.event(connection,observation,"Hold",Integer.toString(booking),
                ((Number)((Map<?,?>)accepted.get("room")).get("propertyId")).intValue(),false);
            return receipt(connection,actor,booking,observation,false);
        });
    }
    @SuppressWarnings("unchecked") private static int insertBooking(Connection connection,AppUser actor,int room,Map<String,Object> snapshot,LocalDateTime start,LocalDateTime end,LocalDateTime expiry,LocalDateTime now)throws SQLException{
        boolean hourly="Hour".equals(((Map<?,?>)snapshot.get("selection")).get("billingUnit"));var pricing=(Map<String,Object>)snapshot.get("capturedPricing");
        LocalDate dateEnd=end.toLocalDate();if(!dateEnd.isAfter(start.toLocalDate()))dateEnd=start.toLocalDate().plusDays(1);
        try(var statement=connection.prepareStatement("""
            INSERT dbo.Bookings(customer_id,booker_user_id,room_id,checkin_date,checkout_date,status,price_per_night,billing_unit,checkin_at,checkout_at,price_per_hour,created_at,hourly_packages_snapshot,nightly_pricing_snapshot,hold_expires_at)
            VALUES(NULL,?,?,?,?,'PendingPayment',?,?,?,?,?,?,?,?,?)
            """,Statement.RETURN_GENERATED_KEYS)){
            statement.setInt(1,actor.userId());statement.setInt(2,room);statement.setDate(3,java.sql.Date.valueOf(start.toLocalDate()));statement.setDate(4,java.sql.Date.valueOf(dateEnd));statement.setBigDecimal(5,hourly?BigDecimal.ZERO:new BigDecimal(pricing.get("price").toString()));statement.setString(6,hourly?"Hour":"Night");
            statement.setTimestamp(7,hourly?Timestamp.valueOf(start):null);statement.setTimestamp(8,hourly?Timestamp.valueOf(end):null);statement.setBigDecimal(9,hourly?new BigDecimal(pricing.get("hourlyPrice").toString()):null);statement.setTimestamp(10,Timestamp.valueOf(now));statement.setString(11,hourly?HourlyPricing.encode(HourlyPricing.validate(pricing.get("hourlyPackages"))):null);statement.setString(12,hourly?null:NightlyPricing.encode((Map<String,Object>)pricing.get("nightlyPricing")));statement.setTimestamp(13,Timestamp.valueOf(expiry));statement.executeUpdate();
            try(var rows=statement.getGeneratedKeys()){if(!rows.next())throw new SQLException("Missing reservation key");return rows.getInt(1);}
        }
    }
    private static Map<String,Object> replay(Connection connection,AppUser actor,Request request,Clock observation)throws SQLException{
        try(var statement=connection.prepareStatement("SELECT booking_id,request_hash FROM dbo.GuestBookingReservations WHERE creator_user_id=? AND idempotency_key=?")){
            statement.setInt(1,actor.userId());statement.setString(2,request.key());try(var rows=statement.executeQuery()){
                if(!rows.next())return null;
                if(!request.hash().equals(rows.getString("request_hash"))){
                    var conflict=ApiErrors.error(409,"IDEMPOTENCY_MISMATCH","Mã thao tác đã dùng cho lựa chọn hoặc thông tin khác. Hãy kiểm tra đơn đã tạo.");
                    conflict.put("bookingId",rows.getInt("booking_id"));return conflict;
                }
                return receipt(connection,actor,rows.getInt("booking_id"),observation,true);
            }
        }
    }
    private static Map<String,Object> receipt(Connection connection,AppUser actor,int booking,Clock observation,boolean replay)throws SQLException{
        try(var statement=connection.prepareStatement("SELECT b.status,b.hold_expires_at,b.scheduled_start_at,b.scheduled_end_at,g.reference,g.amount_due,JSON_VALUE(g.accepted_snapshot,'$.voucherCode') AS voucher_code,JSON_VALUE(g.accepted_snapshot,'$.discountAmount') AS discount_amount,g.quote_id,g.quote_version FROM dbo.Bookings b JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id WHERE b.booking_id=? AND b.booker_user_id=?")){
            statement.setInt(1,booking);statement.setInt(2,actor.userId());try(var rows=statement.executeQuery()){
                if(!rows.next())throw BookingOwnership.missing();String state=rows.getString("status");LocalDateTime expiry=rows.getTimestamp("hold_expires_at").toLocalDateTime();if("PendingPayment".equals(state)&&!HourlyStay.now(observation).isBefore(expiry))state="Expired";
                var result=new LinkedHashMap<String,Object>();result.put("success",true);result.put("bookingId",booking);result.put("reference",rows.getString("reference"));result.put("status",state);result.put("holdExpiresAt",StayPolicy.iso(expiry));result.put("amountDue",rows.getBigDecimal("amount_due"));result.put("currency","VND");result.put("quoteId",rows.getString("quote_id"));result.put("quoteVersion",rows.getInt("quote_version"));result.put("scheduledStartAt",StayPolicy.iso(rows.getTimestamp("scheduled_start_at").toLocalDateTime()));result.put("scheduledEndAt",StayPolicy.iso(rows.getTimestamp("scheduled_end_at").toLocalDateTime()));result.put("replayed",replay);result.put("paymentAvailable",false);result.put("paymentStatus","Unpaid");
                if(rows.getString("voucher_code")!=null){
                    result.put("voucherCode",rows.getString("voucher_code"));
                    result.put("discountAmount",rows.getBigDecimal("discount_amount"));
                }
                boolean hasFunds="PendingPayment".equals(state)&&hasNetReceipts(connection,booking);
                result.put("canCancelHold","PendingPayment".equals(state)&&!hasFunds);
                result.put("message","PendingPayment".equals(state)?"Đã giữ phòng để thanh toán. Đơn chưa được xác nhận; chỉ server có thể xác minh tiền đã thu.":"Expired".equals(state)?"Giữ chỗ đã hết hạn và phòng đã được giải phóng. Hãy kiểm tra lại phòng để đặt mới.":"Cancelled".equals(state)?"Đã hủy giữ chỗ chưa thanh toán.":"Trạng thái đặt phòng đã được cập nhật.");return result;
            }
        }
    }
    private static boolean hasNetReceipts(Connection connection,int booking)throws SQLException{
        var funds=BookingWork.one(connection,"SELECT COALESCE(SUM(CASE WHEN kind='Receipt' THEN amount ELSE -amount END),0) AS net FROM dbo.PaymentEntries WHERE booking_id=?",booking);
        return BookingWork.amount(funds,"net").signum()>0;
    }
    public Map<String,Object> cancel(AppUser actor,int booking){
        BookingOwnership.userId(actor);Input.id(booking);int room=((Number)bookings.detail(actor,booking).get("roomId")).intValue();
        return transaction((connection,observation)->{
            GuestQuoteService.lockActor(connection,actor);RoomSchedule.lockRoom(connection,room);
            try(var statement=connection.prepareStatement("SELECT b.status,b.hold_expires_at FROM dbo.Bookings b WITH(UPDLOCK,HOLDLOCK) JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id WHERE b.booking_id=? AND b.booker_user_id=?")){
                statement.setInt(1,booking);statement.setInt(2,actor.userId());try(var rows=statement.executeQuery()){
                    if(!rows.next())throw BookingOwnership.missing();String status=rows.getString("status");if(!Set.of("PendingPayment","Expired","Cancelled").contains(status))throw new ApiProblem(409,"CANCEL_NOT_ALLOWED","Chỉ hủy giữ chỗ chưa thanh toán ở bước này. Liên hệ cơ sở để xử lý đơn đã xác nhận.");
                    if(hasNetReceipts(connection,booking))throw new ApiProblem(409,"CANCELLATION_REVIEW_REQUIRED","Đơn đã có tiền thu. Liên hệ cơ sở để xử lý hủy và hoàn tiền.");
                    String next="Cancelled".equals(status)?status:!HourlyStay.now(observation).isBefore(rows.getTimestamp("hold_expires_at").toLocalDateTime())?"Expired":"Cancelled";
                    try(var update=connection.prepareStatement("UPDATE dbo.Bookings SET status=? WHERE booking_id=?")){update.setString(1,next);update.setInt(2,booking);update.executeUpdate();}
                }
            }
            Vouchers.release(connection,booking,observation);
            return receipt(connection,actor,booking,observation,false);
        });
    }
    /** Availability ignores expired holds immediately, even if this housekeeping job has not run. */
    public int expireDue(){
        Clock observed=Clock.fixed(clock.instant(),RoomSchedule.ZONE);LocalDateTime now=HourlyStay.now(observed);List<Integer> rooms=new ArrayList<>();
        try(var connection=DBConnection.getConnection();var statement=connection.prepareStatement("SELECT DISTINCT TOP (100) room_id FROM dbo.Bookings WHERE status='PendingPayment' AND hold_expires_at<=? ORDER BY room_id")){
            statement.setTimestamp(1,Timestamp.valueOf(now));try(var rows=statement.executeQuery()){while(rows.next())rooms.add(rows.getInt(1));}
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
        int count=0;
        for(int room:rooms){
            var result=transaction((connection,observation)->{
                RoomSchedule.lockRoom(connection,room);
                var expired=BookingWork.rows(connection,"""
                    UPDATE dbo.Bookings SET status='Expired' OUTPUT inserted.booking_id
                    WHERE room_id=? AND status='PendingPayment' AND hold_expires_at<=?
                    """,room,Timestamp.valueOf(HourlyStay.now(observation)));
                for(var row:expired)Vouchers.release(connection,BookingWork.number(row,"booking_id"),observation);
                return Map.of("expired",expired.size());
            });
            count+=((Number)result.get("expired")).intValue();
        }
        return count;
    }
}
