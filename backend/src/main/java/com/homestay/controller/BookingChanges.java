package com.homestay.controller;
import com.homestay.api.*;
import com.homestay.booking.BookingOwnership;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@Service
public final class BookingChanges {
    private final Clock clock;private final GuestQuoteService quotes;private final PaymentLedger ledger;private final PaymentRefunds refunds;
    public BookingChanges(Clock clock,GuestQuoteService quotes,PaymentLedger ledger,PaymentRefunds refunds){this.clock=clock;this.quotes=quotes;this.ledger=ledger;this.refunds=refunds;}
    public Map<String,Object> list(AppUser actor,int booking,boolean operations){return transaction(c->{lock(c,booking,actor,operations);var list=rows(c,"SELECT TOP(50) * FROM dbo.BookingChangeRequests WHERE booking_id=? ORDER BY request_id DESC",booking);var result=new ArrayList<Map<String,Object>>();for(var row:list)result.add(dto(row));return Map.of("success",true,"requests",result);});}
    static Map<String,Object> dto(Map<String,Object> row)throws SQLException{
        var result=new LinkedHashMap<String,Object>();for(String field:List.of("kind","status","revision","reason"))result.put(field,row.get(field));result.put("requestId",row.get("request_id"));result.put("bookingId",row.get("booking_id"));result.put("selection",GuestQuoteService.decode((String)row.get("request_json")));result.put("proposal",row.get("proposal_snapshot")==null?null:GuestQuoteService.decode((String)row.get("proposal_snapshot")));result.put("expiresAt",row.get("expires_at_utc")==null?null:time(row,"expires_at_utc").atOffset(ZoneOffset.UTC).toString());return result;
    }
    private Map<String,Object> lockTarget(Connection c,int booking,AppUser actor,boolean operations,int target)throws SQLException{
        var old=one(c,"SELECT room_id,booker_user_id FROM dbo.Bookings WHERE booking_id=?",Input.id(booking));if(old==null||!operations&&!Objects.equals(old.get("booker_user_id"),BookingOwnership.userId(actor)))throw BookingOwnership.missing();if(operations)admin(actor);
        int room=number(old,"room_id");RoomSchedule.lockRoom(c,Math.min(room,target));if(room!=target)RoomSchedule.lockRoom(c,Math.max(room,target));var current=one(c,"SELECT * FROM dbo.Bookings WITH(UPDLOCK,HOLDLOCK) WHERE booking_id=?",booking);if(current==null||!operations&&!Objects.equals(current.get("booker_user_id"),actor.userId()))throw BookingOwnership.missing();if(number(current,"room_id")!=room&&number(current,"room_id")!=target)conflict("BOOKING_CHANGED","Đặt phòng vừa thay đổi. Tải lại để tiếp tục.");return current;
    }
    private static void noServices(Connection c,int booking)throws SQLException{
        if(one(c,"SELECT TOP(1) request_id FROM dbo.GuestServiceRequests WHERE booking_id=? AND status IN ('Requested','Accepted','Fulfilled')",booking)!=null||one(c,"SELECT TOP(1) s.id FROM dbo.Booking_Services s WHERE booking_id=? AND NOT EXISTS(SELECT 1 FROM dbo.GuestServiceRequests q WHERE q.booking_service_id=s.id AND q.status='Voided')",booking)!=null)conflict("SERVICES_NEED_REVIEW","Cần xử lý các dịch vụ đã đặt/cung cấp trước khi đổi hoặc hủy lịch ở.");
    }
    @SuppressWarnings("unchecked") public Map<String,Object> create(AppUser actor,int booking,Map<String,Object> body,String key){
        BookingOwnership.userId(actor);fields(body,"kind","reason","selection");key(key);String kind=Input.oneOf(Input.text(body,"kind",10,true,null),Set.of("Change","Cancel"),"Yêu cầu"),reason=Input.text(body,"reason",500,true,null);Map<String,Object> selection=Map.of();
        if("Change".equals(kind)){if(!(body.get("selection") instanceof Map<?,?>))throw ApiErrors.invalid("Cần lựa chọn mới.");selection=GuestQuoteService.request((Map<String,Object>)body.get("selection"));if(selection.containsKey("voucherCode"))throw ApiErrors.invalid("Đổi lịch chỉ giữ ưu đãi của đơn ban đầu.");if(!((List<?>)selection.get("services")).isEmpty()||"Now".equals(selection.get("startMode")))throw ApiErrors.invalid("Đổi lịch dùng giờ cụ thể; dịch vụ cần xử lý riêng.");}else if(body.containsKey("selection"))throw ApiErrors.invalid("Yêu cầu hủy không kèm lịch mới.");
        Map<String,Object> choice=selection;String hash;try{hash=hash(GuestQuoteService.encode(Map.of("kind",kind,"reason",reason,"selection",selection)));}catch(SQLException e){throw ApiErrors.databaseFailure(e);}
        return transaction(c->{var current="Change".equals(kind)?lockTarget(c,booking,actor,false,number(choice,"roomId")):lock(c,booking,actor,false);
            var replay=one(c,"SELECT * FROM dbo.BookingChangeRequests WHERE creator_user_id=? AND booking_id=? AND idempotency_key=?",actor.userId(),booking,key);if(replay!=null){if(!hash.equals(replay.get("request_hash")))conflict("IDEMPOTENCY_MISMATCH","Mã yêu cầu đã được sử dụng với nội dung khác.");return dto(replay);}
            if(number(one(c,"SELECT COUNT(*) AS n FROM dbo.BookingChangeRequests WHERE creator_user_id=? AND created_at_utc>=?",actor.userId(),Timestamp.valueOf(utc(clock).toLocalDateTime().minusMinutes(10))),"n")>=30)throw new ApiProblem(429,"CHANGE_RATE_LIMIT","Đã gửi nhiều yêu cầu. Chờ ít phút rồi thử lại.");
            if(!"Confirmed".equals(current.get("status")))conflict("CHANGE_NOT_ALLOWED","Chỉ gửi yêu cầu đổi/hủy trước khi nhận phòng cho đặt phòng đã xác nhận.");
            if(one(c,"SELECT request_id FROM dbo.BookingChangeRequests WHERE booking_id=? AND status IN ('Requested','Quoted')",booking)!=null)conflict("REQUEST_OPEN","Còn yêu cầu chưa xử lý. Rút yêu cầu cũ trước khi tạo mới.");
            Map<String,Object> proposal=null;if("Change".equals(kind)){noServices(c,booking);proposal=quotes.calculate(c,choice,clock,booking);proposal.put("previousTotal",ledger.summary(c,booking).get("total"));}
            int id=insert(c,"INSERT dbo.BookingChangeRequests(booking_id,creator_user_id,idempotency_key,request_hash,kind,status,stay_revision,reason,request_json,before_snapshot,proposal_snapshot,expires_at_utc,created_at_utc) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",booking,actor.userId(),key,hash,kind,proposal==null?"Requested":"Quoted",current.get("stay_revision"),reason,GuestQuoteService.encode(choice),GuestQuoteService.encode(current),proposal==null?null:GuestQuoteService.encode(proposal),proposal==null?null:Timestamp.valueOf(utc(clock).toLocalDateTime().plusMinutes(10)),utc(clock));
            BookingNotices.add(c,booking,"Change".equals(kind)?"Báo giá đổi lịch đã sẵn sàng. Lịch cũ được giữ đến khi bạn chấp thuận.":"Đã gửi yêu cầu hủy. Đặt phòng vẫn có hiệu lực đến khi điều kiện hủy được xác nhận.",clock);return dto(one(c,"SELECT * FROM dbo.BookingChangeRequests WHERE request_id=?",id));
        });
    }
    public Map<String,Object> proposeCancel(AppUser actor,int booking,int id,Map<String,Object> body){
        admin(actor);fields(body,"expectedRevision","fee","reason");int version=Input.integer(body,"expectedRevision",1,Integer.MAX_VALUE);long fee=Input.money(body,"fee",false);String reason=Input.text(body,"reason",500,true,null);
        return transaction(c->{var current=lock(c,booking,actor,true);var request=load(c,booking,id);if(!"Cancel".equals(request.get("kind"))||!Set.of("Requested","Quoted").contains(request.get("status"))||number(request,"revision")!=version)conflict("REQUEST_CHANGED","Yêu cầu đã thay đổi. Tải lại.");if(!"Confirmed".equals(current.get("status")))conflict("CHANGE_NOT_ALLOWED","Đặt phòng không còn ở trạng thái có thể hủy.");
            var funds=ledger.summary(c,booking);if(fee>amount(funds,"netReceived").longValueExact()||fee>amount(funds,"total").longValueExact())throw ApiErrors.invalid("Phí thỏa thuận không được vượt tiền đã thu và tổng đặt phòng; không tự tạo khoản nợ hủy mới.");
            var proposal=Map.of("fee",fee,"netReceived",funds.get("netReceived"),"refundAmount",amount(funds,"netReceived").subtract(java.math.BigDecimal.valueOf(fee)),"reason",reason,"notice","Đây là điều kiện cơ sở đề xuất cho yêu cầu này. Chỉ áp dụng sau khi người đặt đồng ý; hoàn tiền xử lý riêng.");
            update(c,"UPDATE dbo.BookingChangeRequests SET status='Quoted',revision=revision+1,stay_revision=?,proposal_snapshot=?,proposed_by=?,expires_at_utc=? WHERE request_id=?",current.get("stay_revision"),GuestQuoteService.encode(proposal),actor.userId(),Timestamp.valueOf(utc(clock).toLocalDateTime().plusMinutes(30)),id);BookingNotices.add(c,booking,"Cơ sở đã gửi điều kiện hủy và số tiền dự kiến hoàn. Hãy xem và chấp thuận nếu phù hợp.",clock);return dto(load(c,booking,id));
        });
    }
    @SuppressWarnings("unchecked") public Map<String,Object> accept(AppUser actor,int booking,int id,Map<String,Object> body){
        fields(body,"expectedRevision","accepted");int version=Input.integer(body,"expectedRevision",1,Integer.MAX_VALUE);if(!Boolean.TRUE.equals(body.get("accepted")))throw ApiErrors.invalid("Cần chấp thuận báo giá/điều kiện mới.");
        return transaction(c->{var initial=load(c,booking,id);Map<String,Object> choice=GuestQuoteService.decode((String)initial.get("request_json"));var current="Change".equals(initial.get("kind"))?lockTarget(c,booking,actor,false,number(choice,"roomId")):lock(c,booking,actor,false);var request=load(c,booking,id);
            if("Accepted".equals(request.get("status")))return dto(request);if(!"Quoted".equals(request.get("status"))||number(request,"revision")!=version||number(current,"stay_revision")!=number(request,"stay_revision")||!"Confirmed".equals(current.get("status")))conflict("REQUEST_CHANGED","Đặt phòng hoặc đề xuất đã thay đổi. Hãy lấy đề xuất mới.");if(!utc(clock).toLocalDateTime().isBefore(time(request,"expires_at_utc")))conflict("REQUEST_EXPIRED","Đề xuất đã hết hạn. Hãy rút yêu cầu và tạo lại.");
            noServices(c,booking);var proposal=GuestQuoteService.decode((String)request.get("proposal_snapshot"));
            if("Change".equals(request.get("kind"))){var currentQuote=quotes.calculate(c,choice,clock,booking);var expected=new LinkedHashMap<>(proposal);expected.remove("previousTotal");if(!GuestQuoteService.same(expected,currentQuote))conflict("QUOTE_CHANGED","Giá hoặc điều kiện mới đã thay đổi. Rút yêu cầu và lấy báo giá mới.");
                var selection=(Map<String,Object>)proposal.get("selection");var pricing=(Map<String,Object>)proposal.get("capturedPricing");boolean hourly="Hour".equals(selection.get("billingUnit"));LocalDateTime start=HourlyStay.parse(selection.get("scheduledStartAt").toString()),end=HourlyStay.parse(selection.get("scheduledEndAt").toString());LocalDate checkout=end.toLocalDate().isAfter(start.toLocalDate())?end.toLocalDate():start.toLocalDate().plusDays(1);int room=number(choice,"roomId");
                update(c,"UPDATE dbo.Bookings SET room_id=?,billing_unit=?,checkin_date=?,checkout_date=?,checkin_at=?,checkout_at=?,price_per_night=?,price_per_hour=?,hourly_packages_snapshot=?,nightly_pricing_snapshot=?,scheduled_start_at=?,scheduled_end_at=?,pricing_policy_snapshot=?,extension_total=0,stay_revision=stay_revision+1 WHERE booking_id=?",room,selection.get("billingUnit"),java.sql.Date.valueOf(start.toLocalDate()),java.sql.Date.valueOf(checkout),hourly?Timestamp.valueOf(start):null,hourly?Timestamp.valueOf(end):null,hourly?0:pricing.get("price"),hourly?pricing.get("hourlyPrice"):null,hourly?GuestQuoteService.encode(pricing.get("hourlyPackages")):null,hourly?null:GuestQuoteService.encode(pricing.get("nightlyPricing")),Timestamp.valueOf(start),Timestamp.valueOf(end),GuestQuoteService.encode(proposal.get("stayPolicy")),booking);
                update(c,"UPDATE dbo.BookingGuestState SET guests=?,latest_change_id=? WHERE booking_id=?",proposal.get("guests"),id,booking);if(one(c,"SELECT booking_id FROM dbo.BookingGuestState WHERE booking_id=?",booking)==null)update(c,"INSERT dbo.BookingGuestState(booking_id,guests,latest_change_id) VALUES(?,?,?)",booking,proposal.get("guests"),id);
                RoomSchedule.refresh(c,number(current,"room_id"),clock);RoomSchedule.refresh(c,room,clock);BookingNotices.add(c,booking,"Đã áp dụng lịch/phòng mới theo báo giá bạn chấp thuận. Kiểm tra sổ thanh toán để thu thêm hoặc yêu cầu hoàn phần dư.",clock);
            }else{
                var funds=ledger.summary(c,booking);if(amount(funds,"netReceived").compareTo(amount(proposal,"netReceived"))!=0)conflict("PAYMENT_CHANGED","Số tiền đã thu thay đổi. Cần cơ sở gửi lại điều kiện hủy.");
                cancelAndRequestRefund(c,actor,booking,id,number(current,"room_id"),amount(proposal,"fee"),amount(proposal,"refundAmount"));
            }
            update(c,"UPDATE dbo.PaymentIntents SET status='Cancelled',resolved_at_utc=? WHERE booking_id=? AND status='Pending'",utc(clock),booking);update(c,"UPDATE dbo.BookingChangeRequests SET status='Accepted',revision=revision+1,accepted_at_utc=? WHERE request_id=?",utc(clock),id);return dto(load(c,booking,id));
        });
    }
    private void cancelAndRequestRefund(Connection c,AppUser actor,int booking,int id,int room,
            java.math.BigDecimal fee,java.math.BigDecimal refundAmount)throws SQLException {
                update(c,"INSERT dbo.BookingCancellationTerms(booking_id,request_id,agreed_fee,accepted_at_utc,posted_property_id) VALUES(?,?,?,?,?)",booking,id,fee,utc(clock),PaymentLedger.postingProperty(c,booking));update(c,"UPDATE dbo.Bookings SET status='Cancelled',stay_revision=stay_revision+1 WHERE booking_id=?",booking);RoomSchedule.refresh(c,room,clock);BookingNotices.add(c,booking,"Đã chấp thuận hủy đặt phòng. Xem khoản phí và tình trạng hoàn trong sổ thanh toán.",clock);
                if(refundAmount.signum()>0)refunds.request(c,actor,booking,"cancel-request-"+id,"Hoàn theo điều kiện hủy được khách chấp thuận.");
    }

    public Map<String,Object> cancelAtDesk(AppUser actor,int booking,String key,Map<String,Object> body) {
        admin(actor);key(key);
        fields(body,"expectedRevision","expectedReceived","fee","reason","accepted");
        int revision=Input.integer(body,"expectedRevision",0,Integer.MAX_VALUE);
        long expected=Input.money(body,"expectedReceived",false),fee=Input.money(body,"fee",false);
        String reason=Input.text(body,"reason",500,true,null);
        if(!Boolean.TRUE.equals(body.get("accepted")))throw ApiErrors.invalid("Cần ghi nhận khách đồng ý điều kiện hủy.");
        return transaction(c->{
            var stay=lock(c,booking,actor,true);
            String fingerprint=hash(GuestQuoteService.encode(List.of(revision,expected,fee,reason)));
            var prior=one(c,"SELECT * FROM dbo.BookingChangeRequests WHERE creator_user_id=? AND booking_id=? AND idempotency_key=?",actor.userId(),booking,key);
            if(prior!=null){
                if(!fingerprint.equals(prior.get("request_hash")))conflict("IDEMPOTENCY_MISMATCH","Mã thao tác đã dùng.");
                return dto(prior);
            }
            if(stay.get("booker_user_id")!=null || !"Confirmed".equals(stay.get("status"))
                    || number(stay,"stay_revision")!=revision)
                conflict("DESK_CANCEL_UNAVAILABLE","Chỉ xử lý đơn tại quầy chưa nhận phòng và chưa đổi thông tin.");
            noServices(c,booking);
            var funds=ledger.summary(c,booking);
            long net=amount(funds,"netReceived").longValueExact();
            if(net!=expected)conflict("PAYMENT_CHANGED","Số đã thu thay đổi. Kiểm tra lại sổ tiền.");
            if(fee>net || fee>amount(funds,"total").longValueExact())throw ApiErrors.invalid("Phí hủy vượt khoản đã thu hoặc giá trị đơn.");
            if(one(c,"SELECT refund_id FROM dbo.PaymentRefundRequests WHERE booking_id=? AND status='Pending'",booking)!=null)
                conflict("REFUND_PENDING","Cần xử lý yêu cầu hoàn tiền đang chờ trước khi hủy.");
            var proposal=Map.of("fee",fee,"netReceived",net,"refundAmount",net-fee,"reason",reason,
                    "notice","Lễ tân đã ghi nhận khách tại quầy chấp thuận điều kiện hủy.");
            var timestamp=utc(clock);
            int request=insert(c,"""
                INSERT dbo.BookingChangeRequests(booking_id,creator_user_id,idempotency_key,request_hash,kind,status,
                    stay_revision,reason,request_json,before_snapshot,proposal_snapshot,proposed_by,created_at_utc,accepted_at_utc)
                VALUES(?,?,?,?,'Cancel','Accepted',?,?,N'{}',?,?,?,?,?)
                """,booking,actor.userId(),key,fingerprint,revision,reason,GuestQuoteService.encode(stay),
                    GuestQuoteService.encode(proposal),actor.userId(),timestamp,timestamp);
            cancelAndRequestRefund(c,actor,booking,request,number(stay,"room_id"),
                    java.math.BigDecimal.valueOf(fee),java.math.BigDecimal.valueOf(net-fee));
            update(c,"UPDATE dbo.PaymentIntents SET status='Cancelled',resolved_at_utc=? WHERE booking_id=? AND status='Pending'",timestamp,booking);
            return dto(load(c,booking,request));
        });
    }

    public Map<String,Object> withdraw(AppUser actor,int booking,int id){return transaction(c->{lock(c,booking,actor,false);var request=load(c,booking,id);if("Withdrawn".equals(request.get("status")))return dto(request);if(!Set.of("Requested","Quoted").contains(request.get("status")))conflict("REQUEST_CLOSED","Yêu cầu đã kết thúc.");update(c,"UPDATE dbo.BookingChangeRequests SET status='Withdrawn',revision=revision+1 WHERE request_id=?",id);return dto(load(c,booking,id));});}
    static Map<String,Object> load(Connection c,int booking,int id)throws SQLException{Input.id(id);var row=one(c,"SELECT * FROM dbo.BookingChangeRequests WHERE request_id=? AND booking_id=?",id,booking);if(row==null)throw BookingOwnership.missing();return row;}
}
