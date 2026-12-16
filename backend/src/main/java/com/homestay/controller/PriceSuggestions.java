package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="homestay.upgrade.enabled",havingValue="true",matchIfMissing=true)
@RequestMapping("/api/admin/plus/prices")
public class PriceSuggestions {
    private final Clock clock;
    public PriceSuggestions(Clock clock){this.clock=clock;}
    record Preview(Map<String,Object> card,String original,String restore){}
    static boolean canUndo(Map<String,Object> last,LocalDate day,String original){
        return last!=null && "Apply".equals(last.get("action_name"))
            && java.sql.Date.valueOf(day).equals(last.get("stay_date"))
            && Objects.equals(original,last.get("applied_json"));
    }
    static long bounded(long base,int percent){
        return Math.clamp(Math.round(base*(100+percent)/100d),1L,999999999999L);
    }
    static int adjustment(RevenueInsights.Demand demand,int samples){
        if(samples<10||demand.capacity()<3)return 0;
        return demand.ratio()>=0.8?10:demand.ratio()<0.3?-5:0;
    }
    static String replace(String json,LocalDate target,long amount)throws SQLException{
        var ranges=new ArrayList<HolidayPricing.Rate>();
        for(var range:HolidayPricing.decode(json)){
            if(target.isBefore(range.start())||target.isAfter(range.end()))ranges.add(range);
            else{
                if(target.isAfter(range.start()))ranges.add(new HolidayPricing.Rate(range.start(),target.minusDays(1),range.price()));
                if(target.isBefore(range.end()))ranges.add(new HolidayPricing.Rate(target.plusDays(1),range.end(),range.price()));
            }
        }
        ranges.add(new HolidayPricing.Rate(target,target,amount));
        ranges.sort(Comparator.comparing(rate -> rate.start()));
        if(ranges.size()>30)throw ApiErrors.invalid("Đã đạt giới hạn 30 khoảng giá. Hãy gộp hoặc xóa các ngày cũ.");
        return HolidayPricing.encode(ranges);
    }
    private Preview preview(Connection c,int room,LocalDate day)throws SQLException{
        LocalDate today=HourlyStay.now(clock).toLocalDate();
        if(day.isBefore(today)||day.isAfter(today.plusDays(365)))throw ApiErrors.invalid("Chọn ngày trong 365 ngày tới.");
        String original,code;
        int site;
        long base;
        try(var s=c.prepareStatement("""
            SELECT r.*,p.accepting_bookings FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id=r.property_id
            WHERE r.room_id=? AND p.accepting_bookings=1 AND r.status<>N'Bảo trì'
            """)){
            s.setInt(1,Input.id(room));
            try(var rs=s.executeQuery()){
                if(!rs.next())throw ApiErrors.invalid("Phòng chưa mở bán.");
                site=rs.getInt("property_id");original=rs.getString("holiday_prices");code=rs.getString("room_code");
                base=NightlyPricing.quote(rs.getBigDecimal("price"),NightlyPricing.room(rs),day,day.plusDays(1)).total().longValueExact();
            }
        }
        var d=RevenueInsights.demand(c,site,day);
        int samples=number(one(c,"""
            SELECT COUNT(*) AS n
            """+RevenueInsights.STAYS+"""
            WHERE posting.site=? AND b.status='CheckedOut' AND b.billing_unit='Night'
              AND b.actual_checkout_at>=? AND b.actual_checkout_at<=?
            """+RevenueInsights.REAL,site,Timestamp.valueOf(today.minusDays(90).atStartOfDay()),Timestamp.valueOf(HourlyStay.now(clock))),"n");
        int change=adjustment(d,samples);
        var history=rows(c,"""
            SELECT TOP(20) decision_id AS id,action_name AS actionName,CONVERT(char(10),stay_date,23) AS stayDate,
                rate,CONVERT(char(16),DATEADD(hour,7,created_utc),126) AS decidedAt
            FROM dbo.PriceDecisions WHERE room_id=? ORDER BY decision_id DESC
            """,room);
        var last=one(c,"SELECT TOP(1) stay_date,action_name,previous_json,applied_json FROM dbo.PriceDecisions WHERE room_id=? AND action_name<>'Skip' ORDER BY decision_id DESC",room);
        var latest=one(c,"SELECT TOP(1) action_name FROM dbo.PriceDecisions WHERE room_id=? AND stay_date=? ORDER BY decision_id DESC",room,java.sql.Date.valueOf(day));
        boolean decided=latest!=null&&!"Undo".equals(latest.get("action_name"));
        boolean undo=canUndo(last,day,original);
        String version=hash(room+"|"+day+"|"+original+"|"+base+"|"+d+"|"+samples+"|"+(history.isEmpty()?0:history.getFirst().get("id")));
        var card=new LinkedHashMap<String,Object>();
        card.put("code",code);card.put("version",version);card.put("base",base);card.put("suggested",bounded(base,change));
        card.put("floor",bounded(base,-10));card.put("ceiling",bounded(base,10));card.put("sold",d.sold());card.put("capacity",d.capacity());
        card.put("samples",samples);card.put("history",history);card.put("canUndo",undo);card.put("canApply",!decided&&change!=0);
        card.put("reason",decided?"Ngày này đã được xử lý":samples<10||d.capacity()<3?"Cần 10 lượt trả phòng qua đêm trong 90 ngày và 3 phòng mở bán":
            change>0?"Công suất từ 80% · đề xuất tăng 10%":change<0?"Công suất dưới 30% · đề xuất giảm 5%":"Công suất ổn định · giữ giá");
        return new Preview(card,original,undo?(String)last.get("previous_json"):null);
    }
    @GetMapping
    public Object read(@RequestParam int roomId,@RequestParam LocalDate date){
        return transaction(c->preview(c,roomId,date).card());
    }
    @PostMapping
    public Object decide(@AuthenticationPrincipal AppUser actor,@RequestParam int roomId,@RequestParam LocalDate date,
                         @RequestHeader(value="Idempotency-Key",required=false) String token,@RequestBody Map<String,Object> body){
        key(token);
        admin(actor);fields(body,"action","version");
        String action=Input.oneOf(Input.text(body,"action",10,true,null),Set.of("Apply","Skip","Undo"),"Thao tác");
        return transaction(c->{
            RoomSchedule.lockRoom(c,Input.id(roomId));
            var prior=one(c,"SELECT room_id,stay_date,action_name FROM dbo.PriceDecisions WITH(UPDLOCK,HOLDLOCK) WHERE actor=? AND request_key=?",actor.userId(),token);
            if(prior!=null){
                if(number(prior,"room_id")!=roomId||!java.sql.Date.valueOf(date).equals(prior.get("stay_date"))||!action.equals(prior.get("action_name")))
                    conflict("KEY_REUSED","Lần gửi trước áp dụng cho phòng, ngày hoặc thao tác khác.");
                return Map.of("success",true);
            }
            var proposal=preview(c,roomId,date);
            var card=proposal.card();
            if(!card.get("version").equals(body.get("version"))||!Boolean.TRUE.equals(card.get("Undo".equals(action)?"canUndo":"canApply")))
                conflict("PRICE_STALE","Chưa thể áp dụng. Xem lại giá và công suất hiện tại.");
            var previous=proposal.original();
            String next=previous;
            long price=(long)card.get("suggested");
            if(!"Skip".equals(action)){
                // Current quote comparisons include the entire pricing snapshot, so wait for all open quotes for this room.
                if(one(c,"""
                    SELECT TOP(1) q.quote_id FROM dbo.GuestQuotes q
                    WHERE q.expires_at_utc>? AND q.superseded_by IS NULL
                      AND TRY_CONVERT(int,JSON_VALUE(q.request_json,'$.roomId'))=?
                      AND NOT EXISTS (SELECT 1 FROM dbo.GuestBookingReservations g WHERE g.quote_id=q.quote_id)
                    """,utc(clock),roomId)!=null)conflict("QUOTE_ACTIVE","Phòng còn báo giá hiệu lực. Hãy thử lại sau khi báo giá hết hạn hoặc được sử dụng.");
                next="Undo".equals(action)?proposal.restore():replace(previous,date,price);
                update(c,"UPDATE dbo.Rooms SET holiday_prices=? WHERE room_id=?",next,roomId);
                if("Undo".equals(action))price=restoredRate(c,roomId,date);
            }
            update(c,"""
                INSERT dbo.PriceDecisions(room_id,stay_date,actor,action_name,previous_json,applied_json,rate,request_key)
                VALUES(?,?,?,?,?,?,?,?)
                """,roomId,java.sql.Date.valueOf(date),actor.userId(),action,previous,next,price,token);
            return Map.of("success",true);
        });
    }
    private static long restoredRate(Connection c,int room,LocalDate day)throws SQLException{
        try(var s=c.prepareStatement("SELECT * FROM dbo.Rooms WHERE room_id=?")){
            s.setInt(1,room);
            try(var rs=s.executeQuery()){
                if(!rs.next())throw ApiErrors.notFound("Không tìm thấy phòng.");
                return NightlyPricing.quote(rs.getBigDecimal("price"),NightlyPricing.room(rs),day,day.plusDays(1)).total().longValueExact();
            }
        }
    }
}
