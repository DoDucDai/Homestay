package com.homestay.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.api.*;
import com.homestay.db.DBConnection;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Server-priced, account-owned snapshots. No inventory, guest or payment writes. */
@Service
public final class GuestQuoteService {
    private static final ObjectMapper JSON=new ObjectMapper().enable(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final Set<String> FIELDS=Set.of("roomId","propertyId","billingUnit","guests","includeSuggestions",
        "checkinDate","checkoutDate","checkinAt","checkoutAt","startMode","durationMinutes","services","voucherCode");
    private final Clock clock;
    private final GuestRoomSearch search;
    final boolean bookingEnabled;
    public GuestQuoteService(Clock clock,GuestRoomSearch search,@Value("${homestay.booking.enabled:false}") boolean enabled){this.clock=clock;this.search=search;this.bookingEnabled=enabled;}
    record Saved(String id,int owner,int version,Instant created,Instant expires,Map<String,Object> request,
                         Map<String,Object> snapshot,String superseded,Integer bookingId){}
    @FunctionalInterface private interface Work { Map<String,Object> run(Connection connection,Clock observed) throws SQLException; }
    private Map<String,Object> transaction(Work work) {
        try(var connection=DBConnection.getConnection()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);connection.setAutoCommit(false);
            try {
                var result=work.run(connection,Clock.fixed(clock.instant().truncatedTo(ChronoUnit.SECONDS),RoomSchedule.ZONE));
                connection.commit();return result;
            }catch(RuntimeException|SQLException error){connection.rollback();throw error;}
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    private static void actor(AppUser actor) {
        if(actor==null||!actor.isEnabled())throw new ApiProblem(401,"UNAUTHENTICATED","Vui lòng đăng nhập để xem báo giá.");
    }
    static Map<String,Object> request(Map<String,Object> body) {
        if(body==null||!FIELDS.containsAll(body.keySet()))throw ApiErrors.invalid("Báo giá chỉ nhận lựa chọn phòng, lịch ở, số khách, dịch vụ và mã giảm giá; tiền và người tạo do server xác định.");
        Map<String,Object> value=new LinkedHashMap<>();
        if(body.containsKey("voucherCode"))value.put("voucherCode",Vouchers.code(body.get("voucherCode")));
        value.put("roomId",Input.integer(body,"roomId",1,Integer.MAX_VALUE));
        value.put("guests",Input.integer(body,"guests",1,20));
        if(body.containsKey("propertyId"))value.put("propertyId",Input.integer(body,"propertyId",1,Integer.MAX_VALUE));
        Object suggestions=body.getOrDefault("includeSuggestions",false);
        if(!(suggestions instanceof Boolean))throw ApiErrors.invalid("includeSuggestions phải là true hoặc false.");
        value.put("includeSuggestions",suggestions);
        String unit=Input.oneOf(Input.text(body,"billingUnit",5,true,null),Set.of("Night","Hour"),"Cách lưu trú");value.put("billingUnit",unit);
        Set<String> period;
        if("Night".equals(unit))period=Set.of("checkinDate","checkoutDate");
        else {
            String mode=Input.oneOf(Input.text(body,"startMode",9,false,"Scheduled"),Set.of("Now","Scheduled"),"Giờ nhận");value.put("startMode",mode);
            period="Now".equals(mode)?Set.of("durationMinutes"):Set.of("checkinAt","checkoutAt");
        }
        for(String key:Set.of("checkinDate","checkoutDate","checkinAt","checkoutAt","durationMinutes","startMode"))
            if(body.containsKey(key)&&!period.contains(key)&&!("Hour".equals(unit)&&"startMode".equals(key)))throw ApiErrors.invalid("Lịch ở có trường không phù hợp hình thức đã chọn.");
        for(String key:period)value.put(key,"durationMinutes".equals(key)?Input.integer(body,key,1,10080):Input.text(body,key,40,true,null));
        Object raw=body.getOrDefault("services",List.of());
        if(!(raw instanceof List<?> items)||items.size()>20)throw ApiErrors.invalid("Mỗi báo giá tối đa 20 dịch vụ.");
        TreeMap<Integer,Map<String,Object>> services=new TreeMap<>();
        for(Object rawItem:items) {
            if(!(rawItem instanceof Map<?,?> item)||!item.keySet().equals(Set.of("serviceId","quantity","serviceAt")))throw ApiErrors.invalid("Dịch vụ cần serviceId, quantity và serviceAt.");
            Map<String,Object> fields=new HashMap<>();fields.put("serviceId",item.get("serviceId"));fields.put("quantity",item.get("quantity"));fields.put("serviceAt",item.get("serviceAt"));
            int id=Input.integer(fields,"serviceId",1,Integer.MAX_VALUE);
            Input.integer(fields,"quantity",1,999);
            fields.put("serviceAt",StayPolicy.iso(HourlyStay.parse(Input.text(fields,"serviceAt",40,true,null))));
            if(services.put(id,fields)!=null)throw ApiErrors.invalid("Không lặp mã dịch vụ trong báo giá.");
        }
        value.put("services",new ArrayList<>(services.values()));
        return value;
    }
    public Map<String,Object> create(AppUser actor,Map<String,Object> body) {
        actor(actor);var request=request(body);
        return transaction((connection,observed)->{
            lockActor(connection,actor);
            RoomSchedule.lockRoom(connection,((Number)request.get("roomId")).intValue());
            // Bound snapshot growth per account; this range lock also handles concurrent requests.
            try(var statement=connection.prepareStatement("SELECT COUNT(*) FROM dbo.GuestQuotes WHERE creator_user_id=? AND created_at_utc>=?")) {
                statement.setInt(1,actor.userId());statement.setTimestamp(2,Timestamp.valueOf(LocalDateTime.ofInstant(observed.instant().minusSeconds(600),ZoneOffset.UTC)));
                try(var rows=statement.executeQuery()){rows.next();if(rows.getInt(1)>=30)throw new ApiProblem(429,"QUOTE_RATE_LIMIT","Bạn đã tạo nhiều báo giá. Vui lòng chờ ít phút rồi thử lại.");}
            }
            return response(save(connection,actor.userId(),1,request,calculate(connection,request,observed,0,actor.userId()),observed),observed);
        });
    }
    public Map<String,Object> detail(AppUser actor,String id) {
        actor(actor);return transaction((connection,observed)->response(load(connection,actor,id,false),observed));
    }
    public Map<String,Object> review(AppUser actor,String id,Map<String,Object> body) {
        actor(actor);
        if(body==null||!body.keySet().equals(Set.of("expectedVersion")))throw ApiErrors.invalid("Gửi đúng phiên bản báo giá đang xem.");
        int expected=Input.integer(body,"expectedVersion",1,Integer.MAX_VALUE);
        int room=locateRoom(actor,id);
        return transaction((connection,observed)->{
            lockActor(connection,actor);RoomSchedule.lockRoom(connection,room);
            return reviewLocked(connection,actor,id,expected,observed);
        });
    }
    Map<String,Object> reviewLocked(Connection connection,AppUser actor,String id,int expected,Clock observed) throws SQLException {
            Saved saved=load(connection,actor,id,true);
            if(saved.bookingId()!=null){var result=conflict("QUOTE_RESERVED","Báo giá này đã tạo một đặt phòng.");result.put("bookingId",saved.bookingId());return result;}
            if(saved.superseded()!=null)return changed(response(load(connection,actor,saved.superseded(),false),observed));
            if(saved.version()!=expected)return conflict("QUOTE_VERSION_MISMATCH","Phiên bản báo giá không khớp. Hãy tải lại báo giá.");
            if(!observed.instant().isBefore(saved.expires()))return conflict("QUOTE_EXPIRED","Báo giá đã hết hạn. Hãy lấy báo giá mới theo lịch ở hiện tại.");
            Map<String,Object> current;
            try{current=calculate(connection,saved.request(),observed,0,actor.userId());}
            catch(ApiProblem error){if(error.code.startsWith("VOUCHER_"))return conflict("QUOTE_UNAVAILABLE",error.getMessage());if(error.status==400||error.status==404||error.status==409)return conflict("QUOTE_UNAVAILABLE","Lựa chọn không còn khả dụng. Hãy kiểm tra lại phòng, lịch ở, số khách hoặc dịch vụ.");throw error;}
            if(!same(saved.snapshot(),current)) {
                Saved replacement=save(connection,actor.userId(),saved.version()+1,saved.request(),current,observed);
                try(var statement=connection.prepareStatement("UPDATE dbo.GuestQuotes SET superseded_by=? WHERE quote_id=?")) {
                    statement.setString(1,replacement.id());statement.setString(2,saved.id());statement.executeUpdate();
                }
                return changed(response(replacement,observed));
            }
            Map<String,Object> result=response(saved,observed);result.put("reviewedSelection",current.get("selection"));result.put("message","Giá và lựa chọn còn phù hợp tại lúc kiểm tra; chưa giữ chỗ hoặc tạo đặt phòng.");return result;
    }
    int locateRoom(AppUser actor,String id) {
        actor(actor);
        try(var connection=DBConnection.getConnection()) {
            return ((Number)((Map<?,?>)load(connection,actor,id,false).snapshot().get("room")).get("roomId")).intValue();
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    static void lockActor(Connection connection,AppUser actor) throws SQLException {
        // A normal table read starts JDBC's transaction and serializes writes for
        // one account without nested BEGIN TRANSACTION / application-lock state.
        try(var statement=connection.prepareStatement("SELECT user_id FROM dbo.Users WITH(UPDLOCK,HOLDLOCK) WHERE user_id=? AND role IN ('admin','customer')")) {
            statement.setInt(1,actor.userId());
            try(var rows=statement.executeQuery()){if(!rows.next())throw new ApiProblem(401,"UNAUTHENTICATED","Vui lòng đăng nhập lại.");}
        }
    }

    private static Map<String,Object> conflict(String code,String message){return ApiErrors.error(409,code,message);}
    private static Map<String,Object> changed(Map<String,Object> replacement){
        var result=conflict("QUOTE_CHANGED","Giá hoặc điều kiện đã thay đổi. Hãy đọc báo giá mới và kiểm tra lại trước khi tiếp tục.");result.put("replacementQuote",replacement);return result;
    }
    Map<String,Object> calculate(Connection connection,Map<String,Object> request,Clock observed,int excludeBooking) throws SQLException {
        return calculate(connection,request,observed,excludeBooking,0);
    }
    // Room fields come from GuestRoomSearch and service lines from the validated quote request.
    @SuppressWarnings("unchecked")
    private Map<String,Object> calculate(Connection connection,Map<String,Object> request,Clock observed,int excludeBooking,int owner) throws SQLException {
        Map<String,String> params=new HashMap<>();request.forEach((key,value)->{if(!Set.of("services","roomId","voucherCode").contains(key))params.put(key,String.valueOf(value));});
        if(excludeBooking==0)PropertyController.requireOpen(connection,((Number)request.get("roomId")).intValue(),null);
        var room=(Map<String,Object>)search.execute(connection,params,((Number)request.get("roomId")).intValue(),observed,excludeBooking).get("room");
        var available=(Map<?,?>)room.get("availability");
        if(!Boolean.TRUE.equals(available.get("available")))throw new ApiProblem(409,"QUOTE_UNAVAILABLE",String.valueOf(available.get("message")));
        var selection=new LinkedHashMap<>((Map<String,Object>)room.get("selection"));selection.put("startMode",request.getOrDefault("startMode","Scheduled"));
        if(request.containsKey("durationMinutes"))selection.put("durationMinutes",request.get("durationMinutes"));
        List<Map<String,Object>> lines=new ArrayList<>();BigDecimal roomTotal=(BigDecimal)room.get("estimatedRoomTotal"),serviceTotal=BigDecimal.ZERO;
        BigDecimal base=(BigDecimal)room.get("price"),hourly=(BigDecimal)room.get("hourlyPrice");
        if("Hour".equals(request.get("billingUnit"))) {
            var quote=HourlyPricing.quote(hourly,(Map<String,Long>)room.get("hourlyPackages"),((Number)room.get("billedHours")).longValue());
            if(quote.packageHours()>0)lines.add(line("room","Gói "+quote.packageHours()+" giờ",1,quote.packagePrice()));
            if(quote.extraHours()>0)lines.add(line("room",quote.packageHours()>0?"Giờ thêm ngoài gói":"Tiền phòng theo giờ",quote.extraHours(),quote.extraPricePerHour()));
        }else{
            var quote=NightlyPricing.quote(base,(Map<String,Object>)room.get("nightlyPricing"),LocalDate.parse(request.get("checkinDate").toString()),LocalDate.parse(request.get("checkoutDate").toString()));
            if(quote.weekdayNights()>0)lines.add(line("room","Đêm ngày thường",quote.weekdayNights(),quote.weekdayPrice()));
            if(quote.weekendNights()>0)lines.add(line("room","Đêm cuối tuần",quote.weekendNights(),quote.weekendPrice()));
            var date=java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
            for(var holiday:quote.holidays()){
                String label="Đêm ngày lễ "+holiday.start().format(date);
                if(!holiday.start().equals(holiday.end()))label+=" – "+holiday.end().format(date);
                lines.add(line("room",label,holiday.nights(),holiday.price()));
            }
        }
        for(var item:(List<Map<String,Object>>)request.get("services")) {
            var serviceLine=GuestServices.line(connection,item,((Number)room.get("propertyId")).intValue(),request.get("billingUnit").toString(),HourlyStay.parse(selection.get("scheduledStartAt").toString()),HourlyStay.parse(selection.get("scheduledEndAt").toString()),((Number)request.get("guests")).intValue(),observed);
            lines.add(serviceLine);serviceTotal=serviceTotal.add((BigDecimal)serviceLine.get("total"));
        }
        var result=new LinkedHashMap<String,Object>();var summary=new LinkedHashMap<String,Object>();
        for(String key:List.of("roomId","roomCode","roomName","propertyId","propertyName","propertyAddress","facts"))summary.put(key,room.get(key));
        result.put("room",summary);result.put("selection",selection);result.put("guests",request.get("guests"));result.put("includeSuggestions",request.get("includeSuggestions"));
        roomTotal=Vouchers.apply(connection,(String)request.get("voucherCode"),owner,((Number)room.get("propertyId")).intValue(),
            roomTotal,serviceTotal,excludeBooking,clock,result,lines);
        result.put("currency","VND");result.put("lineItems",lines);result.put("roomTotal",roomTotal);result.put("serviceTotal",BookingInvoiceSnapshot.money(serviceTotal));
        result.put("additionalFees",BigDecimal.ZERO);result.put("grandTotal",BookingInvoiceSnapshot.money(roomTotal.add(serviceTotal)));
        var pricing=new LinkedHashMap<String,Object>();for(String key:List.of("price","hourlyPrice","hourlyPackages","nightlyPricing"))pricing.put(key,room.get(key));result.put("capturedPricing",pricing);
        result.put("stayPolicy",room.get("stayPolicy"));
        result.put("terms",BookingTerms.CURRENT);
        return result;
    }
    private static Map<String,Object> line(String kind,String label,long quantity,BigDecimal price) throws SQLException {
        var result=new LinkedHashMap<String,Object>();result.put("kind",kind);result.put("label",label);result.put("quantity",quantity);result.put("unitPrice",price);result.put("total",BookingInvoiceSnapshot.money(price.multiply(BigDecimal.valueOf(quantity))));return result;
    }
    @SuppressWarnings("unchecked") static boolean same(Map<String,Object> old,Map<String,Object> current) throws SQLException {
        var left=decode(encode(old));var right=decode(encode(current));
        for(var value:List.of(left,right)) {
            var selection=(Map<String,Object>)value.get("selection");
            if("Now".equals(selection.get("startMode"))){selection.remove("scheduledStartAt");selection.remove("scheduledEndAt");}
        }
        try{return JSON.readTree(encode(left)).equals(JSON.readTree(encode(right)));}catch(Exception error){throw new SQLException("Cannot compare captured quotes",error);}
    }
    private static Saved save(Connection connection,int owner,int version,Map<String,Object> request,Map<String,Object> snapshot,Clock observed) throws SQLException {
        var saved=new Saved(UUID.randomUUID().toString(),owner,version,observed.instant(),observed.instant().plusSeconds(600),request,snapshot,null,null);
        try(var statement=connection.prepareStatement("INSERT dbo.GuestQuotes(quote_id,creator_user_id,version,created_at_utc,expires_at_utc,request_json,snapshot_json) VALUES(?,?,?,?,?,?,?)")) {
            statement.setString(1,saved.id());statement.setInt(2,owner);statement.setInt(3,version);statement.setTimestamp(4,Timestamp.valueOf(LocalDateTime.ofInstant(saved.created(),ZoneOffset.UTC)));statement.setTimestamp(5,Timestamp.valueOf(LocalDateTime.ofInstant(saved.expires(),ZoneOffset.UTC)));
            statement.setString(6,encode(request));statement.setString(7,encode(snapshot));statement.executeUpdate();
        }
        return saved;
    }
    static Saved load(Connection connection,AppUser actor,String id,boolean lock) throws SQLException {
        if(id==null||!id.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))throw ApiErrors.notFound("Không tìm thấy báo giá của bạn.");
        try(var statement=connection.prepareStatement("SELECT q.*,g.booking_id AS consumed_booking_id FROM dbo.GuestQuotes q"+(lock?" WITH(UPDLOCK,HOLDLOCK)":"")+" LEFT JOIN dbo.GuestBookingReservations g ON g.quote_id=q.quote_id WHERE q.quote_id=? AND q.creator_user_id=?")) {
            statement.setString(1,id);statement.setInt(2,actor.userId());
            try(var rows=statement.executeQuery()) {
                if(!rows.next())throw ApiErrors.notFound("Không tìm thấy báo giá của bạn.");
                return new Saved(id,rows.getInt("creator_user_id"),rows.getInt("version"),rows.getTimestamp("created_at_utc").toLocalDateTime().toInstant(ZoneOffset.UTC),rows.getTimestamp("expires_at_utc").toLocalDateTime().toInstant(ZoneOffset.UTC),decode(rows.getString("request_json")),decode(rows.getString("snapshot_json")),rows.getString("superseded_by"),(Integer)rows.getObject("consumed_booking_id"));
            }
        }
    }
    private Map<String,Object> response(Saved saved,Clock observed) {
        var result=new LinkedHashMap<>(saved.snapshot());result.put("success",true);result.put("quoteId",saved.id());result.put("version",saved.version());result.put("creatorUserId",saved.owner());
        result.put("createdAt",saved.created().toString());result.put("expiresAt",saved.expires().toString());result.put("checkedAt",observed.instant().toString());
        result.put("state",saved.bookingId()!=null?"Reserved":saved.superseded()!=null?"Superseded":!observed.instant().isBefore(saved.expires())?"Expired":"Open");result.put("bookingEnabled",bookingEnabled&&saved.bookingId()==null);result.put("bookingId",saved.bookingId());return result;
    }
    static String encode(Object value) throws SQLException {try{return JSON.writeValueAsString(value);}catch(Exception error){throw new SQLException("Cannot capture quote",error);}}
    static Map<String,Object> decode(String value) throws SQLException {try{return JSON.readValue(value,new TypeReference<Map<String,Object>>(){});}catch(Exception error){throw new SQLException("Invalid captured quote",error);}}
}
