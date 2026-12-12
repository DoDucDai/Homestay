package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

/** Receipts are append-only. Payments remains the unique, immutable final stay statement. */
@Service
public final class PaymentLedger {
    static final String VNPAY_SANDBOX="VnpaySandbox";
    private final Clock clock;
    final boolean simulatorEnabled;
    final boolean vnpayEnabled;
    public PaymentLedger(Clock clock,boolean simulatorEnabled){this(clock,simulatorEnabled,false);}
    @org.springframework.beans.factory.annotation.Autowired
    PaymentLedger(Clock clock,@Value("${homestay.payment.simulator-enabled:false}") boolean simulatorEnabled,
                  @Value("${homestay.payment.vnpay-enabled:false}") boolean vnpayEnabled){
        this.clock=clock;this.simulatorEnabled=simulatorEnabled;this.vnpayEnabled=vnpayEnabled;
    }

    public Map<String,Object> read(AppUser actor,int booking,boolean operations){return transaction(c->{lock(c,booking,actor,operations);return view(c,booking,operations);});}
    Map<String,Object> view(Connection c,int booking,boolean operations)throws SQLException{
        var result=summary(c,booking);
        result.put("success",true);result.put("simulatorEnabled",simulatorEnabled);result.put("vnpayEnabled",vnpayEnabled);
        if("NoShow".equals(result.get("bookingStatus"))) result.put("noShow",BookingNoShows.detail(c,booking,operations));
        if("Cancelled".equals(result.get("bookingStatus"))) result.put("cancellation",one(c,
            "SELECT agreed_fee AS fee FROM dbo.BookingCancellationTerms WHERE booking_id=?",booking));
        result.put("intents",rows(c,"SELECT TOP (50) intent_id AS intentId,method,purpose,amount,currency,status,created_at_utc AS createdAt,expires_at_utc AS expiresAt FROM dbo.PaymentIntents WHERE booking_id=? ORDER BY created_at_utc DESC,intent_id",booking));
        var entries=rows(c,"SELECT TOP (100) e.entry_id AS entryId,e.kind,e.amount,e.method,e.created_at_utc AS createdAt,e.document_snapshot AS snapshot,i.status AS intentStatus"
            +(operations?",e.actor_user_id AS collectorUserId,e.external_reference AS externalReference,e.reason":"")
            +" FROM dbo.PaymentEntries e LEFT JOIN dbo.PaymentIntents i ON i.intent_id=e.intent_id WHERE e.booking_id=? ORDER BY e.entry_id DESC",booking);
        for(var entry:entries){String snapshot=(String)entry.remove("snapshot");entry.put("document",GuestQuoteService.decode(snapshot));}
        result.put("entries",entries);
        result.put("refunds",rows(c,"SELECT TOP(50) refund_id AS refundId,amount,status,reason,resolution_note AS resolutionNote,entry_id AS entryId FROM dbo.PaymentRefundRequests WHERE booking_id=? ORDER BY refund_id DESC",booking));return result;
    }
    Map<String,Object> summary(Connection c,int booking)throws SQLException{
        var state=one(c,"SELECT status,hold_expires_at FROM dbo.Bookings WHERE booking_id=?",booking);
        if(state==null)throw ApiErrors.notFound("Không tìm thấy đặt phòng.");
        String status=(String)state.get("status");
        if("PendingPayment".equals(status)&&!HourlyStay.now(clock).isBefore(time(state,"hold_expires_at")))status="Expired";
        var invoice=BookingInvoiceSnapshot.build(c,booking,clock);
        BigDecimal total=amount(invoice,"grandTotal");
        // An accepted pre-order is reserved money until supplied or explicitly cancelled.
        var outstanding=one(c,"SELECT COALESCE(SUM(TRY_CONVERT(decimal(15,0),JSON_VALUE(line_snapshot,'$.total'))),0) AS amount FROM dbo.GuestServiceRequests WHERE booking_id=? AND status IN ('Requested','Accepted')",booking);
        var pendingServiceTotal=amount(outstanding,"amount");
        total=BookingInvoiceSnapshot.money(total.add(pendingServiceTotal));
        if(Set.of("Cancelled","Expired").contains(status)){var cancelled=one(c,"SELECT agreed_fee FROM dbo.BookingCancellationTerms WHERE booking_id=?",booking);total=cancelled==null?BigDecimal.ZERO:amount(cancelled,"agreed_fee");}
        if("NoShow".equals(status)) total=amount(one(c,"SELECT retained_amount FROM dbo.BookingNoShows WHERE booking_id=?",booking),"retained_amount");
        var finalInvoice=one(c,"SELECT grand_total FROM dbo.Payments WHERE booking_id=?",booking);
        if(finalInvoice!=null)total=amount(finalInvoice,"grand_total");
        var funds=one(c,"""
                SELECT COALESCE(SUM(CASE WHEN kind='Receipt' THEN amount ELSE 0 END),0) AS received,
                    COALESCE(SUM(CASE WHEN kind='Refund' THEN amount ELSE 0 END),0) AS refunded,COUNT(*) AS count,
                    COALESCE(MAX(CASE WHEN method='Simulator' THEN 1 ELSE 0 END),0) AS localSimulation,
                    COALESCE(MAX(CASE WHEN method='VnpaySandbox' THEN 1 ELSE 0 END),0) AS sandbox
                FROM dbo.PaymentEntries WHERE booking_id=?
                """,booking);
        BigDecimal received=amount(funds,"received"),refunded=amount(funds,"refunded");
        boolean legacy=number(funds,"count")==0&&finalInvoice!=null;
        if(legacy)received=total;
        BigDecimal net=received.subtract(refunded),balance=total.subtract(net).max(BigDecimal.ZERO),credit=net.subtract(total).max(BigDecimal.ZERO);
        boolean sandbox=number(funds,"sandbox")>0;
        var result=new LinkedHashMap<String,Object>();result.put("bookingId",booking);result.put("bookingStatus",status);result.put("currency","VND");result.put("total",total);result.put("received",received);result.put("refunded",refunded);result.put("netReceived",net);result.put("balanceDue",balance);result.put("credit",credit);result.put("legacyInvoice",legacy);result.put("simulated",number(funds,"localSimulation")>0||sandbox);result.put("vnpaySandbox",sandbox);result.put("stayRevision",invoice.get("stayRevision"));
        if(!Set.of("Expired","Cancelled","NoShow").contains(status))Vouchers.copy(invoice,result);
        result.put("pendingServiceTotal",pendingServiceTotal);
        result.put("paymentStatus",credit.signum()>0?"RefundDue":balance.signum()==0?"Paid":net.signum()>0?"PartiallyPaid":"Unpaid");return result;
    }
    public Map<String,Object> create(AppUser actor,int booking,Map<String,Object> body,String key,boolean operations){
        return create(actor,booking,body,key,operations,false);
    }
    Map<String,Object> createVnpay(AppUser actor,int booking,long expectedTotal,String key){
        if(!vnpayEnabled)throw ApiErrors.notFound("VNPay Sandbox chưa được bật.");
        return create(actor,booking,Map.of("method",VNPAY_SANDBOX,"purpose","Balance","expectedTotal",expectedTotal),key,false,true);
    }
    private Map<String,Object> create(AppUser actor,int booking,Map<String,Object> body,String key,boolean operations,boolean gateway){
        fields(body,"method","purpose","amount","expectedTotal");key(key);
        String method=Input.oneOf(Input.text(body,"method",20,true,null),gateway?Set.of(VNPAY_SANDBOX):Set.of("Cash","ManualTransfer","Simulator"),"Phương thức"),purpose=Input.oneOf(Input.text(body,"purpose",10,true,null),Set.of("Deposit","Balance"),"Mục đích thu");
        if(!operations&&(!"Balance".equals(purpose)||"Cash".equals(method)))throw new ApiProblem(403,"FORBIDDEN","Khách chỉ tạo yêu cầu thanh toán số còn lại.");
        if("Simulator".equals(method)&&!simulatorEnabled)throw new ApiProblem(404,"NOT_FOUND","Cổng giả lập chưa được bật.");
        long expected=Input.money(body,"expectedTotal",false);Long portion="Deposit".equals(purpose)?Input.money(body,"amount",true):null;
        if(portion==null&&body.containsKey("amount"))throw ApiErrors.invalid("Server tự tính số còn lại; không gửi amount.");
        String hash=hash(method+"|"+purpose+"|"+portion+"|"+expected);
        return transaction(c->{var bookingRow=lock(c,booking,actor,operations);
            var old=one(c,"SELECT * FROM dbo.PaymentIntents WHERE creator_user_id=? AND booking_id=? AND idempotency_key=?",actor.userId(),booking,key);
            if(old!=null){if(!hash.equals(old.get("request_hash")))conflict("IDEMPOTENCY_MISMATCH","Mã thao tác đã dùng cho yêu cầu khác.");return intentResult(old,true);}
            if(number(one(c,"SELECT COUNT(*) AS n FROM dbo.PaymentIntents WHERE creator_user_id=? AND created_at_utc>=?",actor.userId(),Timestamp.valueOf(utc(clock).toLocalDateTime().minusMinutes(10))),"n")>=30)throw new ApiProblem(429,"PAYMENT_RATE_LIMIT","Đã tạo nhiều yêu cầu thu. Chờ ít phút rồi thử lại.");
            var incompatible=simulated(method)
                    ?one(c,"SELECT TOP (1) intent_id FROM dbo.PaymentIntents WHERE booking_id=? AND method<>?",booking,method)
                    :one(c,"SELECT TOP (1) intent_id FROM dbo.PaymentIntents WHERE booking_id=? AND method IN ('Simulator','VnpaySandbox')",booking);
            if(incompatible!=null)conflict("PAYMENT_MODE_CONFLICT","Đơn đã sử dụng phương thức thanh toán thuộc môi trường khác.");
            var totals=summary(c,booking);String status=(String)totals.get("bookingStatus");
            if(gateway&&!"PendingPayment".equals(status))conflict("PAYMENT_CLOSED","Giữ chỗ đã kết thúc hoặc đã được xác nhận.");
            if(!Set.of("Confirmed","CheckedIn","PendingPayment").contains(status))conflict("PAYMENT_CLOSED","Đặt phòng không còn nhận thanh toán mới.");
            if(expected!=amount(totals,"total").longValueExact())conflict("QUOTE_CHANGED","Số tiền đã thay đổi. Tải lại sổ thanh toán.");
            BigDecimal due=amount(totals,"balanceDue"),amount=portion==null?due:BigDecimal.valueOf(portion);
            if(amount.signum()<=0||amount.compareTo(due)>0)throw ApiErrors.invalid("Số thu phải lớn hơn 0 và không vượt số còn lại.");
            if(gateway){
                var pending=one(c,"SELECT TOP (1) * FROM dbo.PaymentIntents WHERE booking_id=? AND method=? AND status='Pending' AND expires_at_utc>?",booking,method,utc(clock));
                if(pending!=null){
                    if(amount(pending,"amount").compareTo(amount)!=0||amount(pending,"expected_total").longValueExact()!=expected)
                        conflict("QUOTE_CHANGED","Số tiền đã đổi. Hủy yêu cầu thanh toán cũ rồi thử lại.");
                    return intentResult(pending,true);
                }
            }
            var active=one(c,"SELECT COUNT(*) AS n FROM dbo.PaymentIntents WHERE booking_id=? AND status='Pending' AND expires_at_utc>?",booking,utc(clock));
            if(number(active,"n")>=10)throw new ApiProblem(429,"INTENT_LIMIT","Có quá nhiều yêu cầu thu chưa xử lý. Hủy yêu cầu cũ rồi thử lại.");
            String id=UUID.randomUUID().toString();LocalDateTime expiry=utc(clock).toLocalDateTime().plusMinutes(15);
            if("PendingPayment".equals(status)){var hold=time(bookingRow,"hold_expires_at").atZone(RoomSchedule.ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();if(hold.isBefore(expiry))expiry=hold;}
            update(c,"INSERT dbo.PaymentIntents(intent_id,booking_id,creator_user_id,idempotency_key,request_hash,method,purpose,amount,status,expected_total,created_at_utc,expires_at_utc) VALUES(?,?,?,?,?,?,?,?,'Pending',?,?,?)",id,booking,actor.userId(),key,hash,method,purpose,amount,expected,utc(clock),Timestamp.valueOf(expiry));
            return intentResult(one(c,"SELECT * FROM dbo.PaymentIntents WHERE intent_id=?",id),false);
        });
    }
    static Map<String,Object> intentResult(Map<String,Object> row,boolean replay){return Map.of("success",true,"intentId",row.get("intent_id"),"bookingId",row.get("booking_id"),"amount",row.get("amount"),"currency","VND","method",row.get("method"),"purpose",row.get("purpose"),"status",row.get("status"),"replayed",replay);}
    public Map<String,Object> confirm(AppUser actor,int booking,String id,Map<String,Object> body){
        admin(actor);fields(body,"reason","externalReference","receivedAmount");String reason=Input.text(body,"reason",500,true,null),reference=Input.text(body,"externalReference",100,false,"");long received=Input.money(body,"receivedAmount",true);
        if(!reference.isEmpty()&&!reference.matches("[A-Za-z0-9_./:-]{3,100}"))throw ApiErrors.invalid("Mã đối soát phải gồm 3–100 ký tự chữ, số hoặc _ . / : -.");
        return transaction(c->{lock(c,booking,actor,true);var intent=load(c,booking,id);
            if(simulated((String)intent.get("method")))throw ApiErrors.invalid("Giao dịch mô phỏng phải được xử lý qua cổng thanh toán tương ứng.");
            if(received!=amount(intent,"amount").longValueExact())throw ApiErrors.invalid("Số thực thu phải khớp yêu cầu thu. Tạo yêu cầu mới nếu khách chuyển thiếu.");
            if("ManualTransfer".equals(intent.get("method"))&&reference.isEmpty())throw ApiErrors.invalid("Cần mã giao dịch ngân hàng đã đối soát.");
            return receive(c,booking,intent,actor.userId(),reference.isEmpty()?null:reference,reason);
        });
    }
    static int postingProperty(Connection c,int booking)throws SQLException {
        return number(one(c,"SELECT r.property_id FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id WHERE b.booking_id=?",booking),"property_id");
    }
    Map<String,Object> receive(Connection c,int booking,Map<String,Object> intent,Integer actor,String reference,String reason)throws SQLException{
        return receive(c,booking,intent,actor,reference,reason,false);
    }
    Map<String,Object> receive(Connection c,int booking,Map<String,Object> intent,Integer actor,String reference,String reason,boolean forceReview)throws SQLException{
        String id=(String)intent.get("intent_id"),method=(String)intent.get("method");
        var old=one(c,"SELECT entry_id,external_reference FROM dbo.PaymentEntries WHERE intent_id=? AND kind='Receipt'",id);
        if(old!=null){if(!Objects.equals(old.get("external_reference"),reference))conflict("REFERENCE_MISMATCH","Yêu cầu đã ghi nhận với mã đối soát khác.");return Map.of("success",true,"entryId",old.get("entry_id"),"status",intent.get("status"),"replayed",true);}
        if(!"Pending".equals(intent.get("status")))conflict("INTENT_CLOSED","Yêu cầu thu đã kết thúc. Không ghi nhận thêm.");
        if(reference!=null&&one(c,"SELECT entry_id FROM dbo.PaymentEntries WITH(UPDLOCK,HOLDLOCK) WHERE method=? AND external_reference=?",method,reference)!=null)conflict("REFERENCE_USED","Mã giao dịch này đã được ghi nhận.");
        var before=summary(c,booking);String state=(String)before.get("bookingStatus");BigDecimal paid=amount(intent,"amount");
        boolean review=forceReview||!Set.of("Confirmed","CheckedIn","PendingPayment").contains(state)||!utc(clock).toLocalDateTime().isBefore(time(intent,"expires_at_utc"))||paid.compareTo(amount(before,"balanceDue"))>0||amount(intent,"expected_total").compareTo(amount(before,"total"))!=0;
        boolean fullHold="PendingPayment".equals(state)&&amount(before,"balanceDue").compareTo(paid)==0;
        if(fullHold&&!review&&!Vouchers.consume(c,booking,before,clock))review=true;
        var document=new LinkedHashMap<String,Object>();
        Vouchers.copy(before,document);
        document.put("documentNumber","PT-"+UUID.randomUUID());document.put("kind","Receipt");document.put("propertyId",PaymentLedger.postingProperty(c,booking));document.put("bookingId",booking);document.put("amount",paid);document.put("currency","VND");document.put("method",method);document.put("simulated",simulated(method));document.put("createdAt",clock.instant().toString());document.put("collectorUserId",actor);document.put("reviewRequired",review);
        int entry=insert(c,"INSERT dbo.PaymentEntries(booking_id,intent_id,kind,amount,method,external_reference,actor_user_id,reason,created_at_utc,document_snapshot,posted_property_id) VALUES(?,?,'Receipt',?,?,?,?,?,?,?,?)",booking,id,paid,method,reference,actor,reason,utc(clock),GuestQuoteService.encode(document),document.get("propertyId"));
        update(c,"UPDATE dbo.PaymentIntents SET status=?,resolved_at_utc=? WHERE intent_id=?",review?"Review":"Succeeded",utc(clock),id);
        if(fullHold&&!review){
            GuestSearchMetrics.paid(c,clock,booking,simulated(method));
            // Hold is still effective while we own the room lock; no oversell is possible.
            update(c,"UPDATE dbo.Bookings SET status='Confirmed',stay_revision=stay_revision+1 WHERE booking_id=? AND status='PendingPayment'",booking);
        }else if("Expired".equals(state)){
            update(c,"UPDATE dbo.Bookings SET status='Expired' WHERE booking_id=? AND status='PendingPayment'",booking);
            Vouchers.release(c,booking,clock);
        }
        BookingNotices.add(c,booking,review?"Đã nhận thông báo tiền thu, cần cơ sở đối soát trước khi xác nhận đặt phòng.":"Đã ghi nhận thu "+paid.toPlainString()+" VNĐ. Kiểm tra sổ thanh toán để xem số còn lại.",clock);
        return Map.of("success",true,"entryId",entry,"status",review?"Review":"Succeeded","replayed",false);
    }
    public Map<String,Object> cancel(AppUser actor,int booking,String id,boolean operations){return transaction(c->{lock(c,booking,actor,operations);var intent=load(c,booking,id);if("Cancelled".equals(intent.get("status")))return intentResult(intent,true);if(!"Pending".equals(intent.get("status")))conflict("INTENT_CLOSED","Yêu cầu thu đã kết thúc.");update(c,"UPDATE dbo.PaymentIntents SET status='Cancelled',resolved_at_utc=? WHERE intent_id=?",utc(clock),id);return intentResult(load(c,booking,id),false);});}
    static Map<String,Object> load(Connection c,int booking,String id)throws SQLException{if(id==null||!id.matches("[a-f0-9-]{36}"))throw ApiErrors.invalid("Mã yêu cầu thu không hợp lệ.");var row=one(c,"SELECT * FROM dbo.PaymentIntents WHERE intent_id=? AND booking_id=?",id,booking);if(row==null)throw ApiErrors.notFound("Không tìm thấy yêu cầu thu.");return row;}
    public Map<String,Object> reconcile(AppUser actor,int booking,Map<String,Object> body){admin(actor);fields(body,"reason");String reason=Input.text(body,"reason",500,true,null);return transaction(c->{lock(c,booking,actor,true);var summary=summary(c,booking);if(amount(summary,"credit").signum()>0)conflict("REFUND_DUE","Còn số dư cần hoàn. Hoàn tiền hoặc xử lý điều kiện trước khi kết thúc đối soát.");
        requirePaymentEnvironment(summary);
        int count=update(c,"UPDATE dbo.PaymentIntents SET status='Succeeded' WHERE booking_id=? AND status='Review'",booking);
        boolean confirm="PendingPayment".equals(summary.get("bookingStatus"))&&amount(summary,"balanceDue").signum()==0&&amount(summary,"netReceived").signum()>0;
        if(confirm&&!Vouchers.consume(c,booking,summary,clock))conflict("HOLD_EXPIRED","Lượt giữ mã đã hết hạn. Vui lòng đối soát lại.");
        if(confirm)GuestSearchMetrics.paid(c,clock,booking,Boolean.TRUE.equals(summary.get("simulated")));
        if(confirm)update(c,"UPDATE dbo.Bookings SET status='Confirmed',stay_revision=stay_revision+1 WHERE booking_id=? AND status='PendingPayment'",booking);
        if(count>0||confirm){update(c,"INSERT dbo.PaymentReconciliations(booking_id,actor_user_id,reason,reviewed_count,created_at_utc) VALUES(?,?,?,?,?)",booking,actor.userId(),reason,count,utc(clock));BookingNotices.add(c,booking,"Cơ sở đã hoàn tất đối soát sổ tiền. Trạng thái đặt phòng được cập nhật theo thời hạn giữ chỗ.",clock);}return view(c,booking,true);
    });}
    void requireSettled(Connection c,int booking,Map<String,Object> invoice)throws SQLException{
        var totals=summary(c,booking);
        requirePaymentEnvironment(totals);
        if(amount(totals,"netReceived").compareTo(amount(invoice,"grandTotal"))<0)conflict("BALANCE_DUE","Chưa thu đủ tiền. Ghi nhận hoặc đối soát thanh toán trước khi trả phòng.");
        invoice.put("received",totals.get("received"));invoice.put("refunded",totals.get("refunded"));invoice.put("netReceived",totals.get("netReceived"));invoice.put("balanceDue",BigDecimal.ZERO);invoice.put("credit",totals.get("credit"));invoice.put("simulated",totals.get("simulated"));
    }
    void requirePaymentEnvironment(Map<String,Object> totals) {
        boolean enabled=Boolean.TRUE.equals(totals.get("vnpaySandbox"))?vnpayEnabled:simulatorEnabled;
        if(Boolean.TRUE.equals(totals.get("simulated"))&&!enabled)conflict("SIMULATION_ONLY","Đơn mô phỏng chỉ xử lý trong môi trường thanh toán tương ứng.");
    }
    private static boolean simulated(String method) { return "Simulator".equals(method)||VNPAY_SANDBOX.equals(method); }
}
