package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

/** The policy at checkout fixes the conversion rate, including later refund corrections. */
@RestController
@RequestMapping("/api")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="homestay.upgrade.enabled",havingValue="true",matchIfMissing=true)
public class Rewards {
    private final Clock clock;
    public Rewards(Clock clock){this.clock=clock;}
    private static final String POLICY="SELECT TOP(1) revision,unit_amount AS unitAmount,silver,gold,points_cost AS cost,voucher_value AS voucherValue,days_valid AS daysValid,enabled FROM dbo.RewardPolicy ";
    private static Map<String,Object> policy(Connection c)throws SQLException{
        return one(c,POLICY+"WITH(HOLDLOCK) ORDER BY revision DESC");
    }
    @GetMapping("/admin/plus/rewards")
    public Object rules(){return transaction(Rewards::policy);}

    @PutMapping("/admin/plus/rewards")
    public Object change(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body){
        admin(actor);
        fields(body,"revision","unitAmount","silver","gold","cost","voucherValue","daysValid","enabled");
        if(!(body.get("enabled") instanceof Boolean enabled))throw ApiErrors.invalid("Chọn trạng thái tích điểm.");
        int silver=Input.integer(body,"silver",1,999999999);
        return transaction(c->{
            var old=one(c,POLICY+"WITH(UPDLOCK,HOLDLOCK) ORDER BY revision DESC");
            if(number(old,"revision")!=Input.integer(body,"revision",1,Integer.MAX_VALUE))conflict("POLICY_CHANGED","Vui lòng tải lại chính sách mới.");
            update(c,"INSERT dbo.RewardPolicy(effective_at,unit_amount,silver,gold,points_cost,voucher_value,days_valid,enabled,actor) VALUES(?,?,?,?,?,?,?,?,?)",
                Timestamp.valueOf(HourlyStay.now(clock)),Input.integer(body,"unitAmount",1000,1000000000),silver,
                Input.integer(body,"gold",silver+1,1000000000),Input.integer(body,"cost",1,1000000000),
                Input.integer(body,"voucherValue",1,1000000000),Input.integer(body,"daysValid",1,365),enabled,actor.userId());
            return policy(c);
        });
    }

    static int earned(long room,long total,long received,int unit){
        // Deposit surplus is not eligible. Apply a loss to the room first, down to zero.
        return Math.toIntExact(Math.max(0,room-Math.max(0,total-received))/unit);
    }
    static String tier(long points,int silver,int gold){
        return points>=gold?"Vàng":points>=silver?"Bạc":"Thành viên";
    }
    // Materialize deltas on wallet refresh or exchange. The account update lock serializes both.
    private static Map<String,Object> sync(Connection c,AppUser actor)throws SQLException{
        GuestQuoteService.lockActor(c,actor);
        int user=actor.userId();
        var rules=policy(c);
        var stays=rows(c,"""
            SELECT b.booking_id,p.room_total,p.grand_total,rate.unit_amount,rate.revision,
                paid.balance,COALESCE(points.credited,0) AS credited
            FROM dbo.Bookings b JOIN dbo.Payments p ON p.booking_id=b.booking_id
            CROSS APPLY (SELECT TOP(1) * FROM dbo.RewardPolicy WHERE effective_at<=p.paid_at ORDER BY revision DESC) rate
            CROSS APPLY (SELECT SUM(CASE WHEN e.kind='Receipt' THEN e.amount ELSE -e.amount END) AS balance,
                MAX(CASE WHEN e.method IN ('Simulator','VnpaySandbox') THEN 1 ELSE 0 END) AS demo
                FROM dbo.PaymentEntries e WITH(HOLDLOCK) WHERE e.booking_id=b.booking_id) paid
            CROSS APPLY (SELECT SUM(delta) AS credited FROM dbo.RewardLedger l WHERE l.booking_id=b.booking_id AND l.user_id=b.booker_user_id) points
            WHERE b.booker_user_id=? AND b.status='CheckedOut' AND p.payment_status=N'Đã thanh toán'
              AND rate.enabled=1 AND paid.demo=0 AND COALESCE(JSON_VALUE(p.invoice_snapshot,'$.simulated'),'false')<>'true'
            """,user);
        for(var row:stays){
            int next=earned(amount(row,"room_total").longValueExact(),amount(row,"grand_total").longValueExact(),
                amount(row,"balance").longValueExact(),number(row,"unit_amount"));
            int delta=next-number(row,"credited");
            if(delta!=0)update(c,"INSERT dbo.RewardLedger(user_id,booking_id,delta,policy_id) VALUES(?,?,?,?)",
                user,row.get("booking_id"),delta,row.get("revision"));
        }
        var sums=one(c,"SELECT COALESCE(SUM(CAST(delta AS BIGINT)),0) AS balance,COALESCE(SUM(CASE WHEN booking_id IS NOT NULL THEN CAST(delta AS BIGINT) END),0) AS earned FROM dbo.RewardLedger WHERE user_id=?",user);
        rules.putAll(sums);
        rules.put("tier",tier(amount(sums,"earned").longValue(),number(rules,"silver"),number(rules,"gold")));
        return rules;
    }
    @PostMapping("/guest/plus/wallet")
    public Object wallet(@AuthenticationPrincipal AppUser actor){
        return transaction(c->{
            var info=sync(c,actor);
            info.put("history",rows(c,"""
                SELECT l.booking_id AS bookingId,l.delta,CONVERT(char(16),DATEADD(hour,7,l.created_utc),126) AS createdAt,
                       v.code,v.discount_value AS discount,CONVERT(char(16),v.ends_at,126) AS endsAt,
                       CASE WHEN v.enabled=0 OR v.ends_at<=? THEN 'Expired'
                            WHEN EXISTS(SELECT 1 FROM dbo.VoucherRedemptions d WHERE d.voucher_id=v.voucher_id AND d.state='Used') THEN 'Used'
                            WHEN EXISTS(SELECT 1 FROM dbo.VoucherRedemptions d WHERE d.voucher_id=v.voucher_id AND d.state='Held' AND d.hold_until>?) THEN 'Held'
                            ELSE 'Ready' END AS availability
                FROM dbo.RewardLedger l LEFT JOIN dbo.Vouchers v ON v.voucher_id=l.voucher_id WHERE l.user_id=? ORDER BY l.entry_id DESC
                """,Timestamp.valueOf(HourlyStay.now(clock)),Timestamp.valueOf(HourlyStay.now(clock)),actor.userId()));
            return info;
        });
    }
    @PostMapping("/guest/plus/exchange")
    public Object exchange(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body,
                           @RequestHeader(value="Idempotency-Key",required=false) String token){
        key(token);
        fields(body,"revision","balance");
        return transaction(c->{
            var rules=sync(c,actor);
            var prior=one(c,"SELECT v.code FROM dbo.RewardLedger l JOIN dbo.Vouchers v ON v.voucher_id=l.voucher_id WHERE l.user_id=? AND l.request_key=?",actor.userId(),token);
            if(prior!=null)return prior;
            int cost=number(rules,"cost");
            if(!Boolean.TRUE.equals(rules.get("enabled"))||number(rules,"revision")!=Input.integer(body,"revision",1,Integer.MAX_VALUE)
                ||!String.valueOf(rules.get("balance")).equals(String.valueOf(body.get("balance"))))
                conflict("REWARD_CHANGED","Điểm hoặc chính sách đã thay đổi. Hãy tải lại.");
            if(amount(rules,"balance").longValue()<cost)conflict("POINTS_LOW","Bạn chưa có đủ điểm.");
            String code="HSR-"+UUID.randomUUID().toString().replace("-","").substring(0,24).toUpperCase(Locale.ROOT);
            var start=HourlyStay.now(clock).withSecond(0);
            int voucher=insert(c,"""
                INSERT dbo.Vouchers(code,discount_type,discount_value,min_room_total,starts_at,ends_at,total_limit,account_limit)
                VALUES(?,'Fixed',?,?,?, ?,1,1)
                """,code,rules.get("voucherValue"),number(rules,"voucherValue")+1,Timestamp.valueOf(start),
                Timestamp.valueOf(start.plusDays(number(rules,"daysValid"))));
            update(c,"INSERT dbo.RewardLedger(user_id,voucher_id,delta,policy_id,request_key) VALUES(?,?,?,?,?)",
                actor.userId(),voucher,-cost,rules.get("revision"),token);
            return Map.of("code",code);
        });
    }
}
