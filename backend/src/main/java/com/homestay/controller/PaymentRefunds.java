package com.homestay.controller;
import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.time.Clock;
import java.math.BigDecimal;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@Service
public final class PaymentRefunds {
    private final Clock clock;private final PaymentLedger ledger;
    public PaymentRefunds(Clock clock,PaymentLedger ledger){this.clock=clock;this.ledger=ledger;}
    Map<String,Object> request(Connection c,AppUser actor,int booking,String key,String reason)throws SQLException{
        var replay=one(c,"SELECT refund_id AS refundId,status,amount FROM dbo.PaymentRefundRequests WHERE booking_id=? AND idempotency_key=?",booking,key);if(replay!=null)return replay;
        if(one(c,"SELECT refund_id FROM dbo.PaymentRefundRequests WHERE booking_id=? AND status='Pending'",booking)!=null)conflict("REFUND_PENDING","Đã có yêu cầu hoàn tiền đang xử lý.");
        var summary=ledger.summary(c,booking);BigDecimal credit=amount(summary,"credit");if(credit.signum()<=0)conflict("NO_REFUND_DUE","Chưa có số dư cần hoàn. Hãy xử lý điều kiện hủy hoặc bảng kê trước.");
        int id=insert(c,"INSERT dbo.PaymentRefundRequests(booking_id,idempotency_key,amount,status,reason,requested_by,created_at_utc) VALUES(?,?,?,'Pending',?,?,?)",booking,key,credit,reason,actor.userId(),utc(clock));BookingNotices.add(c,booking,"Đã tiếp nhận yêu cầu hoàn "+credit.toPlainString()+" VNĐ. Tiền chưa được hoàn.",clock);return Map.of("success",true,"refundId",id,"status","Pending","amount",credit);
    }
    public Map<String,Object> request(AppUser actor,int booking,Map<String,Object> body,String key,boolean operations){fields(body,"reason");key(key);String reason=Input.text(body,"reason",500,true,null);return transaction(c->{lock(c,booking,actor,operations);return request(c,actor,booking,key,reason);});}
    void queueClosure(Connection c,AppUser actor,int booking,String key,BigDecimal credit,Clock observed)throws SQLException {
        var pending=one(c,"SELECT refund_id,amount FROM dbo.PaymentRefundRequests WHERE booking_id=? AND status='Pending'",booking);
        if(pending==null) {
            if(credit.signum()>0) request(c,actor,booking,key,"Hoàn phần còn lại sau khi đóng đơn vì khách không đến.");
        } else if(credit.signum()==0) {
            update(c,"UPDATE dbo.PaymentRefundRequests SET status='Rejected',resolved_by=?,resolution_note=?,resolved_at_utc=? WHERE refund_id=?",
                actor.userId(),"Sổ tiền đã chốt, không còn khoản cần hoàn.",utc(observed),pending.get("refund_id"));
        } else if(credit.compareTo(amount(pending,"amount"))!=0) {
            update(c,"UPDATE dbo.PaymentRefundRequests SET amount=? WHERE refund_id=?",credit,pending.get("refund_id"));
            BookingNotices.add(c,booking,"Khoản hoàn đang chờ được cập nhật theo kết quả đóng đơn.",observed);
        }
    }
    public Map<String,Object> resolve(AppUser actor,int booking,int refund,Map<String,Object> body){
        admin(actor);Input.id(refund);fields(body,"status","reason","method","externalReference");String status=Input.oneOf(Input.text(body,"status",12,true,null),Set.of("Refunded","Rejected"),"Kết quả hoàn"),reason=Input.text(body,"reason",500,true,null);
        String method="Refunded".equals(status)?Input.oneOf(Input.text(body,"method",20,true,null),Set.of("Cash","ManualTransfer","Simulator"),"Phương thức hoàn"):null;
        String ref=Input.text(body,"externalReference",100,false,"");if(!ref.isEmpty()&&!ref.matches("[A-Za-z0-9_./:-]{3,100}"))throw ApiErrors.invalid("Mã đối soát không hợp lệ.");
        return transaction(c->{lock(c,booking,actor,true);var row=one(c,"SELECT * FROM dbo.PaymentRefundRequests WHERE refund_id=? AND booking_id=?",refund,booking);if(row==null)throw ApiErrors.notFound("Không tìm thấy yêu cầu hoàn.");if(status.equals(row.get("status")))return Map.of("success",true,"replayed",true);if(!"Pending".equals(row.get("status")))conflict("REFUND_CLOSED","Yêu cầu hoàn đã được xử lý.");
            Integer entry=null;BigDecimal amount=amount(row,"amount");
            if("Refunded".equals(status)){
                var totals=ledger.summary(c,booking);if(amount.compareTo(amount(totals,"credit"))>0)conflict("REFUND_CHANGED","Số dư đã thay đổi. Từ chối yêu cầu cũ và tạo lại để đối soát.");
                if(Boolean.TRUE.equals(totals.get("vnpaySandbox")))conflict("SANDBOX_REFUND_UNAVAILABLE","Bản thử nghiệm VNPay chưa hỗ trợ ghi nhận hoàn tiền.");
                boolean simulated=Boolean.TRUE.equals(totals.get("simulated"));if(simulated!="Simulator".equals(method)||simulated&&!ledger.simulatorEnabled)throw ApiErrors.invalid("Tiền giả lập chỉ được hoàn qua giả lập; không đổi thành tiền thật.");
                if("ManualTransfer".equals(method)&&ref.isEmpty())throw ApiErrors.invalid("Cần mã giao dịch đã hoàn thực tế.");String reference="Simulator".equals(method)?"SIM-REFUND-"+refund:ref.isEmpty()?null:ref;
                if(reference!=null&&one(c,"SELECT entry_id FROM dbo.PaymentEntries WITH(UPDLOCK,HOLDLOCK) WHERE method=? AND external_reference=?",method,reference)!=null)conflict("REFERENCE_USED","Mã giao dịch đã dùng.");
                var document=new LinkedHashMap<String,Object>();document.put("documentNumber","PH-"+UUID.randomUUID());document.put("kind","Refund");document.put("propertyId",PaymentLedger.postingProperty(c,booking));document.put("bookingId",booking);document.put("amount",amount);document.put("currency","VND");document.put("method",method);document.put("simulated",simulated);document.put("createdAt",clock.instant().toString());document.put("collectorUserId",actor.userId());
                entry=insert(c,"INSERT dbo.PaymentEntries(booking_id,kind,amount,method,external_reference,actor_user_id,reason,created_at_utc,document_snapshot,posted_property_id) VALUES(?,'Refund',?,?,?,?,?,?,?,?)",booking,amount,method,reference,actor.userId(),reason,utc(clock),GuestQuoteService.encode(document),document.get("propertyId"));
            }
            update(c,"UPDATE dbo.PaymentRefundRequests SET status=?,resolved_by=?,resolution_note=?,entry_id=?,resolved_at_utc=? WHERE refund_id=?",status,actor.userId(),reason,entry,utc(clock),refund);BookingNotices.add(c,booking,"Refunded".equals(status)?"Đã ghi nhận hoàn "+amount.toPlainString()+" VNĐ.":"Yêu cầu hoàn cần xem lại: "+reason,clock);return Map.of("success",true,"status",status,"refundId",refund);
        });
    }
}
