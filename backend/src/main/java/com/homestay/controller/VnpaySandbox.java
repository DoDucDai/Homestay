package com.homestay.controller;

import com.homestay.api.ApiErrors;
import com.homestay.api.Input;
import com.homestay.security.AccountSettings;
import com.homestay.security.AppUser;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static com.homestay.controller.BookingWork.*;
import static com.homestay.controller.PaymentLedger.VNPAY_SANDBOX;
import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@RequestMapping("/api")
final class VnpaySandbox {
    private static final String GATEWAY="https://sandbox.vnpayment.vn/paymentv2/vpcpay.html";
    private static final DateTimeFormatter VNPAY_TIME=DateTimeFormatter.ofPattern("uuuuMMddHHmmss");
    private static final Logger LOG=LoggerFactory.getLogger(VnpaySandbox.class);
    private final PaymentLedger ledger;
    private final Clock clock;
    private final String merchant;
    private final String secret;
    private final String site;

    VnpaySandbox(PaymentLedger ledger,Clock clock,AccountSettings accounts,
                 @Value("${homestay.payment.vnpay-merchant:}") String merchant,
                 @Value("${homestay.payment.vnpay-secret:}") String secret) {
        this.ledger=ledger;this.clock=clock;this.merchant=merchant;this.secret=secret;
        site=ledger.vnpayEnabled?accounts.publicUrl():"";
        if (ledger.vnpayEnabled && (!merchant.matches("[A-Za-z0-9]{8}") || secret.length()<16 || !site.startsWith("https://")))
            throw new IllegalStateException("VNPay Sandbox needs a merchant code, hash secret and HTTPS APP_PUBLIC_URL.");
    }

    @PostMapping("/guest/bookings/{booking}/vnpay")
    Map<String,Object> start(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,
                             @RequestBody Map<String,Object> body,
                             @RequestHeader(value="Idempotency-Key",required=false) String requestKey,
                             HttpServletRequest request) {
        enabled();
        fields(body,"expectedTotal");
        var created=ledger.createVnpay(actor,booking,Input.money(body,"expectedTotal",true),requestKey);
        String id=(String)created.get("intentId");
        return transaction(c->{
            var order=lock(c,booking,actor,false);
            if(!"PendingPayment".equals(order.get("status"))||!HourlyStay.now(clock).isBefore(time(order,"hold_expires_at")))
                conflict("PAYMENT_CLOSED","Lượt giữ chỗ đã hết hạn hoặc đơn đã được xác nhận.");
            var intent=PaymentLedger.load(c,booking,id);
            var expiry=time(intent,"expires_at_utc");
            if(!"Pending".equals(intent.get("status"))||!expiry.isAfter(utc(clock).toLocalDateTime()))
                conflict("INTENT_CLOSED","Yêu cầu thanh toán đã hết hiệu lực. Tải lại đặt phòng để tiếp tục.");
            var params=new TreeMap<String,String>();
            params.put("vnp_Version","2.1.0");params.put("vnp_Command","pay");params.put("vnp_TmnCode",merchant);
            params.put("vnp_TxnRef",id.replace("-",""));params.put("vnp_OrderInfo","Thanh toan don BK"+booking);
            params.put("vnp_Amount",Long.toString(amount(intent,"amount").longValueExact()*100));
            params.put("vnp_CurrCode","VND");params.put("vnp_OrderType","other");params.put("vnp_Locale","vn");
            params.put("vnp_ReturnUrl",site+"/api/vnpay/return");params.put("vnp_IpAddr",request.getRemoteAddr());
            params.put("vnp_CreateDate",formatTime(time(intent,"created_at_utc")));params.put("vnp_ExpireDate",formatTime(expiry));
            String query=canonical(params);
            return Map.of("success",true,"url",GATEWAY+"?"+query+"&vnp_SecureHash="+sign(query,secret));
        });
    }

    // Only the signed server-to-server notice may post a receipt.
    @GetMapping("/vnpay/ipn")
    ResponseEntity<Map<String,String>> ipn(@RequestParam MultiValueMap<String,String> request) {
        enabled();
        var fields=verified(request);
        if(fields==null)return reply("97","Invalid signature");
        if(!fields.getOrDefault("vnp_ResponseCode","").matches("[0-9]{2}")||!fields.getOrDefault("vnp_TransactionStatus","").matches("[0-9]{2}"))
            return reply("99","Invalid status");
        String id=intentId(fields.get("vnp_TxnRef"));
        if(id==null)return reply("01","Order not found");
        try {
            return transaction(c->{
                var order=find(c,id);
                if(order==null)return reply("01","Order not found");
                int booking=number(order,"booking_id");
                RoomSchedule.lockRoom(c,number(order,"room_id"));
                var locked=one(c,"SELECT room_id FROM dbo.Bookings WITH (UPDLOCK,HOLDLOCK) WHERE booking_id=?",booking);
                if(locked==null||number(locked,"room_id")!=number(order,"room_id"))return reply("99","Retry order");
                var intent=PaymentLedger.load(c,booking,id);
                String expected=Long.toString(amount(intent,"amount").longValueExact()*100);
                if(!expected.equals(fields.get("vnp_Amount")))return reply("04","Invalid amount");
                String status=(String)intent.get("status");
                if(Set.of("Succeeded","Review").contains(status))return reply("02","Order already confirmed");
                if(successful(fields)){
                    String reference=fields.getOrDefault("vnp_TransactionNo","");
                    if(!reference.matches("[1-9][0-9]{0,19}"))return reply("99","Invalid transaction number");
                    boolean closed=!"Pending".equals(status);
                    if(closed){
                        update(c,"UPDATE dbo.PaymentIntents SET status='Pending' WHERE intent_id=?",id);
                        intent.put("status","Pending");
                    }
                    ledger.receive(c,booking,intent,null,"VNPAY-"+reference,"Thông báo thanh toán VNPay Sandbox",closed);
                } else {
                    if(!"Pending".equals(status))return reply("02","Order already confirmed");
                    update(c,"UPDATE dbo.PaymentIntents SET status='Failed',resolved_at_utc=? WHERE intent_id=?",utc(clock),id);
                }
                return reply("00","Confirm success");
            });
        } catch(RuntimeException error) {
            LOG.warn("Could not process signed VNPay Sandbox notice ({})",error.getClass().getSimpleName());
            return reply("99","Retry order");
        }
    }

    @GetMapping("/vnpay/return")
    ResponseEntity<Void> browserReturn(@RequestParam MultiValueMap<String,String> request) {
        enabled();
        var fields=verified(request);
        String path="/pages/guest-bookings.html";
        if(fields!=null){
            String id=intentId(fields.get("vnp_TxnRef"));
            var order=id==null?null:transaction(c->find(c,id));
            if(order!=null)path+="?booking="+number(order,"booking_id")+"&view=payment&gateway=vnpay";
        }
        return ResponseEntity.status(303).location(Objects.requireNonNull(URI.create(path))).cacheControl(CacheControl.noStore()).build();
    }

    private static Map<String,Object> find(java.sql.Connection connection,String id)throws java.sql.SQLException {
        return one(connection,"""
                SELECT b.booking_id,b.room_id FROM dbo.PaymentIntents i JOIN dbo.Bookings b ON b.booking_id=i.booking_id
                WHERE i.intent_id=? AND i.method=?
                """,id,VNPAY_SANDBOX);
    }

    private Map<String,String> verified(MultiValueMap<String,String> request) {
        if(request.size()>32)return null;
        var fields=new TreeMap<String,String>();
        for(var entry:request.entrySet()){
            if(!entry.getKey().matches("vnp_[A-Za-z0-9_]{1,32}")||entry.getValue().size()!=1)return null;
            String value=entry.getValue().getFirst();
            if(value==null||value.length()>512)return null;
            if(!value.isEmpty())fields.put(entry.getKey(),value);
        }
        String signature=fields.remove("vnp_SecureHash");
        fields.remove("vnp_SecureHashType");
        if(signature==null||!signature.matches("[a-fA-F0-9]{128}")||!merchant.equals(fields.get("vnp_TmnCode")))return null;
        return MessageDigest.isEqual(HexFormat.of().parseHex(signature),HexFormat.of().parseHex(sign(canonical(fields),secret)))?fields:null;
    }

    static boolean successful(Map<String,String> fields) {
        return "00".equals(fields.get("vnp_ResponseCode"))&&"00".equals(fields.get("vnp_TransactionStatus"));
    }

    static String intentId(String value) {
        return value==null||!value.matches("[a-f0-9]{32}")?null:value.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})","$1-$2-$3-$4-$5");
    }

    static String canonical(Map<String,String> values) {
        return values.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry->URLEncoder.encode(entry.getKey(),UTF_8)+"="+URLEncoder.encode(entry.getValue(),UTF_8))
                .collect(Collectors.joining("&"));
    }

    static String sign(String payload,String secret) {
        try {
            var mac=Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8),"HmacSHA512"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(UTF_8)));
        } catch(GeneralSecurityException error) { throw new IllegalStateException("VNPay signature unavailable",error); }
    }

    private static String formatTime(LocalDateTime utc) { return VNPAY_TIME.format(utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(RoomSchedule.ZONE)); }
    private void enabled() { if(!ledger.vnpayEnabled)throw ApiErrors.notFound("VNPay Sandbox chưa được bật."); }
    private static ResponseEntity<Map<String,String>> reply(String code,String message) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("RspCode",code,"Message",message));
    }
}
