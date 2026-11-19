package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

/** Local fake provider. No real bank API, card details or merchant credentials are used. */
@Service
public final class PaymentSimulator {
    private final PaymentLedger ledger;private final Clock clock;private final String secret;
    public PaymentSimulator(PaymentLedger ledger,Clock clock,Environment env,@Value("${homestay.payment.simulator-secret:}") String secret){
        this.ledger=ledger;this.clock=clock;this.secret=secret;
        if(ledger.simulatorEnabled&&(!env.acceptsProfiles(Profiles.of("dev","test"))||env.acceptsProfiles(Profiles.of("prod"))||secret.length()<32))throw new IllegalStateException("Payment simulation requires dev/test profile and a private simulator secret of at least 32 characters; prod is forbidden.");
    }
    private void enabled(){if(!ledger.simulatorEnabled)throw new ApiProblem(404,"NOT_FOUND","Cổng giả lập chưa được bật.");}
    static String canonical(Map<String,Object> body){fields(body,"eventId","intentId","outcome","amount","currency","timestamp");
        String event=Input.text(body,"eventId",80,true,null),intent=Input.text(body,"intentId",36,true,null),outcome=Input.oneOf(Input.text(body,"outcome",12,true,null),Set.of("Succeeded","Failed","Cancelled"),"Kết quả giả lập");
        if(!event.matches("[A-Za-z0-9_-]{16,80}")||!intent.matches("[a-f0-9-]{36}")||!"VND".equals(body.get("currency")))throw ApiErrors.invalid("Thông báo thanh toán không hợp lệ.");
        long amount=Input.money(body,"amount",true),timestamp=Input.money(body,"timestamp",true);
        return event+"|"+intent+"|"+outcome+"|"+amount+"|VND|"+timestamp;
    }
    static String sign(String payload,String secret){try{Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    public Map<String,Object> callback(Map<String,Object> body,String signature){
        enabled();String canonical=canonical(body),expected=sign(canonical,secret);
        if(signature==null||!signature.matches("[a-f0-9]{64}")||!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),signature.getBytes(StandardCharsets.US_ASCII)))throw new ApiProblem(403,"SIGNATURE_INVALID","Chữ ký thông báo không hợp lệ.");
        if(Math.abs(clock.instant().getEpochSecond()-Input.money(body,"timestamp",true))>300)throw new ApiProblem(400,"EVENT_EXPIRED","Thông báo quá hạn xác minh.");
        String id=(String)body.get("intentId"),event=(String)body.get("eventId"),outcome=(String)body.get("outcome"),hash=hash(canonical);
        return transaction(c->{var locate=one(c,"SELECT booking_id FROM dbo.PaymentIntents WHERE intent_id=? AND method='Simulator'",id);if(locate==null)throw ApiErrors.notFound("Không tìm thấy giao dịch giả lập.");int booking=number(locate,"booking_id");
            // Provider identity is established by HMAC, not by an HTTP account/session.
            var bookingRow=one(c,"SELECT room_id FROM dbo.Bookings WHERE booking_id=?",booking);RoomSchedule.lockRoom(c,number(bookingRow,"room_id"));one(c,"SELECT booking_id FROM dbo.Bookings WITH(UPDLOCK,HOLDLOCK) WHERE booking_id=?",booking);
            var old=one(c,"SELECT payload_hash FROM dbo.PaymentSimulatorEvents WITH(UPDLOCK,HOLDLOCK) WHERE event_id=?",event);
            if(old!=null){if(!hash.equals(old.get("payload_hash")))conflict("EVENT_MISMATCH","Mã thông báo đã dùng với nội dung khác.");return Map.of("success",true,"replayed",true);}
            var intent=PaymentLedger.load(c,booking,id);if(Input.money(body,"amount",true)!=amount(intent,"amount").longValueExact())throw new ApiProblem(400,"AMOUNT_MISMATCH","Số tiền không khớp giao dịch.");
            Map<String,Object> result=Map.of("success",true,"ignored",true);
            if("Succeeded".equals(outcome)){
                boolean closed=!"Pending".equals(intent.get("status"));
                if(Set.of("Failed","Cancelled").contains(intent.get("status"))){update(c,"UPDATE dbo.PaymentIntents SET status='Pending' WHERE intent_id=?",id);intent.put("status","Pending");}
                result=ledger.receive(c,booking,intent,null,"SIM-"+id,"Thông báo từ cổng giả lập",closed);
            }else if("Pending".equals(intent.get("status"))){update(c,"UPDATE dbo.PaymentIntents SET status=?,resolved_at_utc=? WHERE intent_id=?",outcome,utc(clock),id);result=Map.of("success",true,"status",outcome);}
            update(c,"INSERT dbo.PaymentSimulatorEvents(event_id,intent_id,payload_hash,outcome,received_at_utc) VALUES(?,?,?,?,?)",event,id,hash,outcome,utc(clock));return result;
        });
    }
    public Map<String,Object> simulate(AppUser actor,int booking,String id,Map<String,Object> body){
        enabled();fields(body,"outcome");String outcome=Input.oneOf(Input.text(body,"outcome",12,true,null),Set.of("Succeeded","Failed","Cancelled"),"Kết quả giả lập");
        var event=transaction(c->{lock(c,booking,actor,"admin".equals(actor.role()));var intent=PaymentLedger.load(c,booking,id);if(!"Simulator".equals(intent.get("method")))throw ApiErrors.invalid("Yêu cầu này không thuộc cổng giả lập.");return Map.<String,Object>of("eventId",UUID.randomUUID().toString(),"intentId",id,"outcome",outcome,"amount",intent.get("amount"),"currency","VND","timestamp",clock.instant().getEpochSecond());});
        callback(event,sign(canonical(event),secret));return ledger.read(actor,booking,"admin".equals(actor.role()));
    }
}
