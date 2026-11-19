package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.booking.BookingOwnership;
import com.homestay.db.DBConnection;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Explicit guest policies; a request becomes a charge only when staff records fulfillment. */
@Service
public final class GuestServices {
    private final Clock clock;
    public GuestServices(Clock clock){this.clock=clock;}
    public static final Map<String,String> UNITS=Map.of("portion","suất","use","lần","night","đêm","guest","khách");
    private static final Set<String> ICONS=Set.of("meal","drink","laundry","transport","comfort","other");
    private static final Set<String> POLICY_FIELDS=Set.of("enabled","group","description","icon","unit","propertyIds","weekdays","opensAt","closesAt","maxQuantity","requiresConfirmation");
    record Context(int room,int property,String status,LocalDateTime start,LocalDateTime end,String unit,Integer guests){}
    record Catalog(Map<String,Object> policy,int revision,String name,BigDecimal price,String status){}

    @SuppressWarnings("unchecked")
    static Map<String,Object> policy(Object raw){
        if(!(raw instanceof Map<?,?> map)||!map.keySet().equals(POLICY_FIELDS))throw ApiErrors.invalid("Cấu hình dịch vụ cần đủ nhóm, mô tả, icon, đơn vị, cơ sở, ngày/giờ, giới hạn và chế độ xác nhận.");
        var input=(Map<String,Object>)map;var result=new LinkedHashMap<String,Object>();
        for(String flag:List.of("enabled","requiresConfirmation")){
            if(!(input.get(flag) instanceof Boolean))throw ApiErrors.invalid(flag+" phải là true/false.");result.put(flag,input.get(flag));
        }
        result.put("group",Input.text(input,"group",60,true,null));result.put("description",Input.text(input,"description",500,true,null));
        result.put("icon",Input.oneOf(Input.text(input,"icon",20,true,null),ICONS,"Icon"));
        result.put("unit",Input.oneOf(Input.text(input,"unit",10,true,null),UNITS.keySet(),"Đơn vị"));
        for(String key:List.of("propertyIds","weekdays")){
            if(!(input.get(key) instanceof List<?> list)||list.isEmpty()||list.size()>(key.equals("weekdays")?7:100))throw ApiErrors.invalid("Chọn cơ sở và ngày phục vụ.");
            var numbers=new TreeSet<Integer>();for(Object item:(List<?>)input.get(key)){
                int value=Input.integer(Map.of("n",item==null?"":item),"n",1,key.equals("weekdays")?7:Integer.MAX_VALUE);
                if(!numbers.add(value))throw ApiErrors.invalid("Không lặp cơ sở/ngày phục vụ.");
            }result.put(key,new ArrayList<>(numbers));
        }
        String opens=Input.text(input,"opensAt",5,true,null),closes=Input.text(input,"closesAt",5,true,null);
        if(!opens.matches("(?:[01]\\d|2[0-3]):[0-5]\\d")||!closes.matches("(?:[01]\\d|2[0-3]):[0-5]\\d")||opens.compareTo(closes)>=0)throw ApiErrors.invalid("Giờ phục vụ cùng ngày, giờ đóng phải sau giờ mở (HH:mm).");
        result.put("opensAt",opens);result.put("closesAt",closes);result.put("maxQuantity",Input.integer(input,"maxQuantity",1,999));return result;
    }
    static Catalog load(Connection connection,int id,boolean lock)throws SQLException{
        try(var statement=connection.prepareStatement("SELECT s.service_name,s.unit_price,s.status,p.revision,p.details_json FROM dbo.Services s"+(lock?" WITH(HOLDLOCK)":"")+" LEFT JOIN dbo.ServiceGuestPolicies p ON p.service_id=s.service_id WHERE s.service_id=?")){
            statement.setInt(1,id);try(var rows=statement.executeQuery()){
                if(!rows.next())throw ApiErrors.notFound("Không tìm thấy dịch vụ.");String json=rows.getString("details_json");
                return new Catalog(json==null?null:GuestQuoteService.decode(json),rows.getInt("revision"),rows.getString("service_name"),BookingInvoiceSnapshot.money(rows.getBigDecimal("unit_price")),rows.getString("status"));
            }
        }
    }
    public Map<String,Object> readPolicy(int id){
        Input.id(id);try(var connection=DBConnection.getConnection()){var value=load(connection,id,false);var result=new LinkedHashMap<String,Object>();result.put("success",true);result.put("policy",value.policy());result.put("revision",value.revision());return result;}
        catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    private static void admin(AppUser actor){BookingOwnership.userId(actor);if(!"admin".equals(actor.role()))throw new ApiProblem(403,"FORBIDDEN","Thao tác dành cho quản trị viên.");}
    public Map<String,Object> savePolicy(AppUser actor,int id,Map<String,Object> body){
        admin(actor);
        if(body==null||!body.keySet().equals(Set.of("expectedRevision","policy")))throw ApiErrors.invalid("Gửi phiên bản và cấu hình dịch vụ.");
        var value=policy(body.get("policy"));int expected=Input.integer(body,"expectedRevision",0,Integer.MAX_VALUE);Input.id(id);
        return RoomSchedule.transaction(connection->{
            try(var statement=connection.prepareStatement("SELECT service_id FROM dbo.Services WITH(UPDLOCK,HOLDLOCK) WHERE service_id=?")){statement.setInt(1,id);try(var rows=statement.executeQuery()){if(!rows.next())throw ApiErrors.notFound("Không tìm thấy dịch vụ.");}}
            var current=load(connection,id,false);if(current.revision()!=expected)throw new ApiProblem(409,"SERVICE_POLICY_CHANGED","Cấu hình đã được sửa. Hãy tải lại trước khi lưu.");
            for(Object property:(List<?>)value.get("propertyIds"))try(var statement=connection.prepareStatement("SELECT property_id FROM dbo.Properties WHERE property_id=?")){
                statement.setInt(1,((Number)property).intValue());try(var rows=statement.executeQuery()){if(!rows.next())throw ApiErrors.invalid("Cơ sở không tồn tại.");}
            }
            try(var statement=connection.prepareStatement(current.revision()==0?"INSERT dbo.ServiceGuestPolicies(details_json,revision,updated_by,updated_at_utc,service_id) VALUES(?,?,?,?,?)":"UPDATE dbo.ServiceGuestPolicies SET details_json=?,revision=?,updated_by=?,updated_at_utc=? WHERE service_id=?")){
                statement.setString(1,GuestQuoteService.encode(value));statement.setInt(2,expected+1);statement.setInt(3,actor.userId());statement.setTimestamp(4,utc());statement.setInt(5,id);statement.executeUpdate();
            }return Map.of("success",true,"revision",expected+1,"policy",value);
        },"Chưa lưu được cấu hình dịch vụ.");
    }
    public List<Map<String,Object>> catalog(int room){
        Input.id(room);try(var connection=DBConnection.getConnection()){
            int property;try(var statement=connection.prepareStatement("SELECT property_id FROM dbo.Rooms WHERE room_id=?")){statement.setInt(1,room);try(var rows=statement.executeQuery()){if(!rows.next())throw ApiErrors.notFound("Không tìm thấy phòng.");property=rows.getInt(1);}}
            var result=new ArrayList<Map<String,Object>>();try(var statement=connection.prepareStatement("SELECT service_id FROM dbo.ServiceGuestPolicies ORDER BY service_id");var rows=statement.executeQuery()){
                while(rows.next()){int id=rows.getInt(1);var item=load(connection,id,false);if(available(item,property)){
                    var entry=new LinkedHashMap<>(item.policy());entry.put("serviceId",id);entry.put("serviceName",item.name());entry.put("unitPrice",item.price());entry.put("policyRevision",item.revision());entry.put("unitLabel",UNITS.get(item.policy().get("unit")));result.add(entry);
                }}
            }return result;
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    private static boolean available(Catalog value,int property){return value.policy()!=null&&Boolean.TRUE.equals(value.policy().get("enabled"))&&"Hoạt động".equals(value.status())&&((List<?>)value.policy().get("propertyIds")).stream().anyMatch(id->((Number)id).intValue()==property);}
    static Map<String,Object> line(Connection connection,Map<String,Object> request,int property,String unit,LocalDateTime start,LocalDateTime end,Integer guests,Clock clock)throws SQLException{
        int id=((Number)request.get("serviceId")).intValue(),quantity=((Number)request.get("quantity")).intValue();var item=load(connection,id,true);
        if(!available(item,property))throw new ApiProblem(409,"SERVICE_UNAVAILABLE","Dịch vụ chưa được cấu hình, đã ngừng hoặc không phục vụ tại cơ sở này.");
        var p=item.policy();String basis=p.get("unit").toString();
        long expected=basis.equals("night")?(unit.equals("Night")?ChronoUnit.DAYS.between(start.toLocalDate(),end.toLocalDate()):-1):basis.equals("guest")?(guests==null?-1:guests):quantity;
        if(quantity!=expected||quantity<1||quantity>((Number)p.get("maxQuantity")).intValue())throw ApiErrors.invalid("Số lượng dịch vụ không đúng đơn vị hoặc vượt giới hạn. Theo đêm/khách dùng số đêm/khách của booking.");
        LocalDateTime at=HourlyStay.parse(Input.text(request,"serviceAt",40,true,null));
        if(at.isBefore(start)||!at.isBefore(end)||at.isBefore(HourlyStay.now(clock).truncatedTo(ChronoUnit.MINUTES))||((List<?>)p.get("weekdays")).stream().noneMatch(day->((Number)day).intValue()==at.getDayOfWeek().getValue())||at.toLocalTime().isBefore(LocalTime.parse(p.get("opensAt").toString()))||!at.toLocalTime().isBefore(LocalTime.parse(p.get("closesAt").toString())))throw ApiErrors.invalid("Giờ dùng dịch vụ phải trong kỳ ở, chưa qua và thuộc ngày/giờ phục vụ của cơ sở.");
        var line=new LinkedHashMap<String,Object>();line.put("kind","service");line.put("serviceId",id);line.put("label",item.name());line.put("quantity",quantity);line.put("unitPrice",item.price());line.put("total",BookingInvoiceSnapshot.money(item.price().multiply(BigDecimal.valueOf(quantity))));
        line.put("unit",basis);line.put("unitLabel",UNITS.get(basis));line.put("serviceAt",StayPolicy.iso(at));line.put("policyRevision",item.revision());line.put("requiresConfirmation",p.get("requiresConfirmation"));line.put("fulfillment","Requested");return line;
    }
    static String hash(Object body)throws SQLException{try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(GuestQuoteService.encode(body).getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException error){throw new IllegalStateException(error);}}
    private Timestamp utc(){return Timestamp.valueOf(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));}
    private void event(Connection connection,int id,int actor,String before,String after,String reason)throws SQLException{
        try(var statement=connection.prepareStatement("INSERT dbo.GuestServiceRequestEvents(request_id,actor_user_id,previous_status,next_status,reason,created_at_utc) VALUES(?,?,?,?,?,?)")){
            statement.setInt(1,id);statement.setInt(2,actor);statement.setString(3,before);statement.setString(4,after);statement.setString(5,reason);statement.setTimestamp(6,utc());statement.executeUpdate();
        }
    }
    private int insert(Connection connection,int booking,int actor,String key,String fingerprint,String origin,Map<String,Object> line)throws SQLException{
        String status=Boolean.TRUE.equals(line.get("requiresConfirmation"))?"Requested":"Accepted";
        try(var statement=connection.prepareStatement("INSERT dbo.GuestServiceRequests(booking_id,service_id,creator_user_id,idempotency_key,request_hash,origin,status,line_snapshot,created_at_utc) VALUES(?,?,?,?,?,?,?,?,?)",Statement.RETURN_GENERATED_KEYS)){
            statement.setInt(1,booking);statement.setInt(2,((Number)line.get("serviceId")).intValue());statement.setInt(3,actor);statement.setString(4,key);statement.setString(5,fingerprint);statement.setString(6,origin);statement.setString(7,status);statement.setString(8,GuestQuoteService.encode(line));statement.setTimestamp(9,utc());statement.executeUpdate();
            try(var rows=statement.getGeneratedKeys()){rows.next();int id=rows.getInt(1);event(connection,id,actor,null,status,"Khách chấp thuận giá và lịch dùng dịch vụ.");return id;}
        }
    }
    @SuppressWarnings("unchecked") void capture(Connection connection,int booking,AppUser actor,Map<String,Object> quote)throws SQLException{
        for(var raw:(List<?>)quote.get("lineItems")){var line=(Map<String,Object>)raw;if("service".equals(line.get("kind")))insert(connection,booking,actor.userId(),"quote-"+line.get("serviceId"),hash(line),"Quote",line);}
    }
    private Context context(Connection connection,int booking,AppUser actor,boolean admin,boolean lock)throws SQLException{
        try(var statement=connection.prepareStatement("SELECT b.*,r.property_id,g.accepted_snapshot FROM dbo.Bookings b"+(lock?" WITH(UPDLOCK,HOLDLOCK)":"")+" JOIN dbo.Rooms r ON r.room_id=b.room_id LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id WHERE b.booking_id=?"+(admin?"":" AND b.booker_user_id=?"))){
            statement.setInt(1,booking);if(!admin)statement.setInt(2,BookingOwnership.userId(actor));try(var rows=statement.executeQuery()){
                if(!rows.next())throw BookingOwnership.missing();String json=rows.getString("accepted_snapshot");Integer guests=json==null?null:((Number)GuestQuoteService.decode(json).get("guests")).intValue();var latest=BookingWork.one(connection,"SELECT guests FROM dbo.BookingGuestState WHERE booking_id=?",booking);if(latest!=null)guests=BookingWork.number(latest,"guests");String status=rows.getString("status");Timestamp expires=rows.getTimestamp("hold_expires_at");if(status.equals("PendingPayment")&&expires!=null&&!HourlyStay.now(clock).isBefore(expires.toLocalDateTime()))status="Expired";
                return new Context(rows.getInt("room_id"),rows.getInt("property_id"),status,StayTiming.time(rows,"scheduled_start_at"),StayTiming.time(rows,"scheduled_end_at"),rows.getString("billing_unit"),guests);
            }
        }
    }
    private Map<String,Object> requestRow(ResultSet rows)throws SQLException{
        var result=new LinkedHashMap<String,Object>();result.put("requestId",rows.getInt("request_id"));result.put("bookingId",rows.getInt("booking_id"));result.put("status",rows.getString("status"));result.put("revision",rows.getInt("revision"));result.put("origin",rows.getString("origin"));result.put("line",GuestQuoteService.decode(rows.getString("line_snapshot")));return result;
    }
    public Map<String,Object> list(AppUser actor,int booking,boolean admin,Integer focusedRequest){
        if(admin)admin(actor);Input.id(booking);try(var connection=DBConnection.getConnection()){
            var context=context(connection,booking,actor,admin,false);var requests=new ArrayList<Map<String,Object>>();
            try(var statement=connection.prepareStatement("""
                SELECT TOP (100) * FROM dbo.GuestServiceRequests WHERE booking_id=?
                ORDER BY CASE WHEN request_id=? THEN 0 ELSE 1 END,request_id DESC
                """)){
                statement.setInt(1,booking);
                statement.setInt(2,focusedRequest==null?0:Input.id(focusedRequest));
                try(var rows=statement.executeQuery()){while(rows.next())requests.add(requestRow(rows));}
            }
            for(var request:requests){
                var events=new ArrayList<Map<String,Object>>();
                try(var statement=connection.prepareStatement("SELECT TOP (50) next_status,reason,created_at_utc FROM dbo.GuestServiceRequestEvents WHERE request_id=? ORDER BY event_id")){
                    statement.setInt(1,((Number)request.get("requestId")).intValue());try(var rows=statement.executeQuery()){while(rows.next())events.add(Map.of("status",rows.getString(1),"reason",rows.getString(2),"at",rows.getTimestamp(3).toLocalDateTime().atOffset(ZoneOffset.UTC).toString()));}
                }request.put("events",events);
            }
            return Map.of("success",true,"bookingId",booking,"roomId",context.room(),"bookingStatus",context.status(),"guests",context.guests()==null?0:context.guests(),"requests",requests);
        }catch(SQLException error){throw ApiErrors.databaseFailure(error);}
    }
    private Context lockedContext(Connection connection,int booking,AppUser actor,boolean admin)throws SQLException{
        var located=context(connection,booking,actor,admin,false);RoomSchedule.lockRoom(connection,located.room());return context(connection,booking,actor,admin,true);
    }
    public Map<String,Object> create(AppUser actor,int booking,Map<String,Object> body,String key){
        BookingOwnership.userId(actor);Input.id(booking);
        if(body==null||!body.keySet().equals(Set.of("serviceId","quantity","serviceAt","expectedUnitPrice","expectedPolicyRevision","accepted"))||!Boolean.TRUE.equals(body.get("accepted")))throw ApiErrors.invalid("Cần chấp thuận dịch vụ, đơn giá, phiên bản và giờ dùng.");
        if(key==null||!key.matches("[A-Za-z0-9_-]{16,64}"))throw ApiErrors.invalid("Cần Idempotency-Key hợp lệ.");
        var choice=new LinkedHashMap<String,Object>();choice.put("serviceId",Input.integer(body,"serviceId",1,Integer.MAX_VALUE));choice.put("quantity",Input.integer(body,"quantity",1,999));choice.put("serviceAt",StayPolicy.iso(HourlyStay.parse(Input.text(body,"serviceAt",40,true,null))));
        long price=Input.money(body,"expectedUnitPrice",false);int version=Input.integer(body,"expectedPolicyRevision",1,Integer.MAX_VALUE);
        return RoomSchedule.transaction(connection->{
            var context=lockedContext(connection,booking,actor,false);String fingerprint=hash(body);
            try(var statement=connection.prepareStatement("SELECT * FROM dbo.GuestServiceRequests WHERE creator_user_id=? AND booking_id=? AND idempotency_key=?")){
                statement.setInt(1,actor.userId());statement.setInt(2,booking);statement.setString(3,key);try(var rows=statement.executeQuery()){if(rows.next()){if(!fingerprint.equals(rows.getString("request_hash")))throw new ApiProblem(409,"IDEMPOTENCY_MISMATCH","Mã thao tác đã dùng cho yêu cầu khác.");return Map.of("success",true,"request",requestRow(rows),"replayed",true);}}
            }
            if(!context.status().equals("CheckedIn"))throw new ApiProblem(409,"SERVICE_REQUEST_NOT_ALLOWED","Chỉ yêu cầu bổ sung khi đang lưu trú; trước khi đến hãy chọn dịch vụ trong báo giá.");
            if(context.start()==null||context.end()==null)throw new ApiProblem(409,"SERVICE_STAY_UNAVAILABLE","Booking cũ chưa đủ lịch ở; cần cơ sở xác minh trước khi gửi dịch vụ.");
            var line=line(connection,choice,context.property(),context.unit(),context.start(),context.end(),context.guests(),clock);
            if(((Number)line.get("policyRevision")).intValue()!=version||new BigDecimal(line.get("unitPrice").toString()).compareTo(BigDecimal.valueOf(price))!=0)throw new ApiProblem(409,"SERVICE_CHANGED","Giá hoặc điều kiện dịch vụ đã đổi. Tải lại danh mục và xác nhận lại.");
            try(var statement=connection.prepareStatement("SELECT COUNT(*) FROM dbo.GuestServiceRequests WHERE booking_id=? AND status IN ('Requested','Accepted')")){statement.setInt(1,booking);try(var rows=statement.executeQuery()){rows.next();if(rows.getInt(1)>=20)throw new ApiProblem(429,"SERVICE_REQUEST_LIMIT","Đang có 20 yêu cầu chưa hoàn thành. Liên hệ cơ sở trước khi gửi thêm.");}}
            int id=insert(connection,booking,actor.userId(),key,fingerprint,"Stay",line);return Map.of("success",true,"requestId",id,"replayed",false);
        },"Chưa ghi nhận được yêu cầu dịch vụ.");
    }
    public Map<String,Object> transition(AppUser actor,int booking,int id,Map<String,Object> body,boolean admin){
        if(admin)admin(actor);
        if(body==null||!body.keySet().equals(Set.of("status","expectedRevision","reason")))throw ApiErrors.invalid("Gửi trạng thái, phiên bản và lý do.");
        String next=Input.oneOf(Input.text(body,"status",12,true,null),admin?Set.of("Accepted","Fulfilled","Rejected","Cancelled","Voided"):Set.of("Cancelled"),"Trạng thái dịch vụ");int version=Input.integer(body,"expectedRevision",1,Integer.MAX_VALUE);String reason=Input.text(body,"reason",500,true,null);
        return RoomSchedule.transaction(connection->{
            var context=lockedContext(connection,Input.id(booking),actor,admin);Map<String,Object> line;String before;int revision;Integer charged;
            try(var statement=connection.prepareStatement("SELECT * FROM dbo.GuestServiceRequests WITH(UPDLOCK,HOLDLOCK) WHERE request_id=? AND booking_id=?")){
                statement.setInt(1,Input.id(id));statement.setInt(2,booking);try(var rows=statement.executeQuery()){if(!rows.next())throw BookingOwnership.missing();before=rows.getString("status");revision=rows.getInt("revision");line=GuestQuoteService.decode(rows.getString("line_snapshot"));charged=(Integer)rows.getObject("booking_service_id");}
            }
            if(next.equals(before))return Map.of("success",true,"status",before,"revision",revision,"replayed",true);
            if(revision!=version)throw new ApiProblem(409,"SERVICE_REQUEST_CHANGED","Yêu cầu đã đổi. Hãy tải lại.");
            boolean allowed=switch(before){case "Requested"->Set.of("Accepted","Rejected","Cancelled").contains(next);case "Accepted"->Set.of("Fulfilled","Cancelled").contains(next);case "Fulfilled"->next.equals("Voided");default->false;};
            if(!allowed||(!admin&&!next.equals("Cancelled")))throw new ApiProblem(409,"SERVICE_TRANSITION_NOT_ALLOWED","Không thể thay đổi dòng dịch vụ ở trạng thái hiện tại.");
            if(!Set.of("Cancelled","Rejected").contains(next)&&!Set.of("Confirmed","CheckedIn").contains(context.status()))throw new ApiProblem(409,"SERVICE_REQUEST_NOT_ALLOWED","Booking chưa được xác nhận, đã hết hạn hoặc kết thúc.");
            try(var statement=connection.prepareStatement("SELECT payment_id FROM dbo.Payments WHERE booking_id=?")){statement.setInt(1,booking);try(var rows=statement.executeQuery()){if(rows.next())throw new ApiProblem(409,"SERVICE_ALREADY_SETTLED","Booking đã có chứng từ; cần quy trình điều chỉnh tiền riêng.");}}
            if(next.equals("Fulfilled")){
                if(!context.status().equals("CheckedIn")||HourlyStay.now(clock).isBefore(HourlyStay.parse(line.get("serviceAt").toString())))throw ApiErrors.invalid("Chỉ ghi hoàn thành khi khách đang ở và đã tới giờ dùng dịch vụ.");
                var invoice=BookingInvoiceSnapshot.build(connection,booking,clock);BookingInvoiceSnapshot.money(new BigDecimal(invoice.get("grandTotal").toString()).add(new BigDecimal(line.get("total").toString())));
                try(var statement=connection.prepareStatement("INSERT dbo.Booking_Services(booking_id,service_id,quantity,total_price,service_name_snapshot,unit_price_snapshot) VALUES(?,?,?,?,?,?)",Statement.RETURN_GENERATED_KEYS)){
                    statement.setInt(1,booking);statement.setInt(2,((Number)line.get("serviceId")).intValue());statement.setInt(3,((Number)line.get("quantity")).intValue());statement.setBigDecimal(4,new BigDecimal(line.get("total").toString()));statement.setString(5,line.get("label").toString());statement.setBigDecimal(6,new BigDecimal(line.get("unitPrice").toString()));statement.executeUpdate();try(var rows=statement.getGeneratedKeys()){rows.next();charged=rows.getInt(1);}
                }
            }
            try(var statement=connection.prepareStatement("UPDATE dbo.GuestServiceRequests SET status=?,revision=revision+1,booking_service_id=? WHERE request_id=?")){statement.setString(1,next);statement.setObject(2,charged,Types.INTEGER);statement.setInt(3,id);statement.executeUpdate();}
            event(connection,id,actor.userId(),before,next,reason);return Map.of("success",true,"status",next,"revision",revision+1);
        },"Chưa cập nhật được yêu cầu dịch vụ.");
    }
}
