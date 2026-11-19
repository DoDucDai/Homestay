package com.homestay.controller;

import com.homestay.api.Input;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Map;

import static com.homestay.controller.BookingWork.*;

@Service
public final class BookingNoShows {
    private final Clock clock;
    private final PaymentLedger ledger;
    private final PaymentRefunds refunds;

    public BookingNoShows(Clock clock, PaymentLedger ledger, PaymentRefunds refunds) {
        this.clock=clock;
        this.ledger=ledger;
        this.refunds=refunds;
    }

    public Map<String,Object> close(AppUser actor, int booking, Map<String,Object> body) {
        admin(actor);
        fields(body,"expectedRevision","reason");
        int revision=Input.integer(body,"expectedRevision",0,Integer.MAX_VALUE);
        String reason=Input.text(body,"reason",500,true,null);
        return transaction(c -> {
            var stay=lock(c,booking,actor,true);
            if(!"Confirmed".equals(stay.get("status")) || stay.get("actual_checkin_at")!=null
                    || number(stay,"stay_revision")!=revision) {
                conflict("BOOKING_CHANGED","Đơn đã thay đổi hoặc đã được xử lý. Hãy tải lại.");
            }
            Clock observed=Clock.fixed(clock.instant(),RoomSchedule.ZONE);
            var window=StayTiming.arrivalWindow(c,booking);
            if(!window.overdue(HourlyStay.now(observed))) {
                conflict("ARRIVAL_STILL_OPEN","Đơn vẫn trong thời gian nhận phòng.");
            }
            if(one(c,"SELECT payment_id FROM dbo.Payments WHERE booking_id=?",booking)!=null) {
                conflict("STATEMENT_ISSUED","Đơn đã phát hành bảng kê. Kiểm tra chứng từ trước khi xử lý.");
            }
            var terms=acceptedTerms(c,booking);
            var net=amount(ledger.summary(c,booking),"netReceived").max(BigDecimal.ZERO);
            var retained=BigDecimal.ZERO;
            if(BookingTerms.RETAIN_ROOM_CHARGE.equals(terms.get("noShowRule"))) {
                var invoice=BookingInvoiceSnapshot.build(c,booking,observed);
                retained=amount(invoice,"roomTotal").min(net);
            }
            var timestamp=utc(observed);
            update(c,"""
                INSERT dbo.BookingNoShows(booking_id,actor_user_id,reason,recorded_at_utc,arrival_deadline,
                    policy_version,retained_amount,posted_property_id) VALUES(?,?,?,?,?,?,?,?)
                """,booking,actor.userId(),reason,timestamp,Timestamp.valueOf(window.deadline()),
                    terms.get("version"),retained,PaymentLedger.postingProperty(c,booking));
            update(c,"UPDATE dbo.Bookings SET status='NoShow',stay_revision=stay_revision+1 WHERE booking_id=?",booking);
            update(c,"UPDATE dbo.PaymentIntents SET status='Cancelled',resolved_at_utc=? WHERE booking_id=? AND status='Pending'",timestamp,booking);
            update(c,"UPDATE dbo.BookingChangeRequests SET status='Rejected',revision=revision+1 WHERE booking_id=? AND status IN ('Requested','Quoted')",booking);
            update(c,"""
                INSERT dbo.GuestServiceRequestEvents(request_id,actor_user_id,previous_status,next_status,reason,created_at_utc)
                SELECT request_id,?,status,'Cancelled',?,? FROM dbo.GuestServiceRequests
                WHERE booking_id=? AND status IN ('Requested','Accepted')
                """,actor.userId(),"Đơn đã đóng vì khách không đến.",timestamp,booking);
            update(c,"UPDATE dbo.GuestServiceRequests SET status='Cancelled',revision=revision+1 WHERE booking_id=? AND status IN ('Requested','Accepted')",booking);
            RoomSchedule.refresh(c,number(stay,"room_id"),observed);
            BookingNotices.add(c,booking,"Đã đóng đặt phòng vì khách không đến. Vui lòng xem sổ thanh toán để theo dõi khoản giữ lại và khoản hoàn.",observed);
            refunds.queueClosure(c,actor,booking,"no-show-"+booking,net.subtract(retained),observed);
            return ledger.view(c,booking,true);
        });
    }

    private static Map<?,?> acceptedTerms(Connection c,int booking) throws SQLException {
        var reservation=one(c,"SELECT accepted_snapshot FROM dbo.GuestBookingReservations WHERE booking_id=?",booking);
        if(reservation==null) return Map.of();
        var snapshot=GuestQuoteService.decode((String)reservation.get("accepted_snapshot"));
        return snapshot.get("terms") instanceof Map<?,?> terms ? terms : Map.of();
    }

    static Map<String,Object> detail(Connection c,int booking,boolean operations) throws SQLException {
        var result=one(c,"""
            SELECT reason,recorded_at_utc AS recordedAt,arrival_deadline AS arrivalDeadline,
                   policy_version AS policyVersion,retained_amount AS retainedAmount
            """+(operations?",actor_user_id AS actorUserId":"")+" FROM dbo.BookingNoShows WHERE booking_id=?",booking);
        if(result!=null) {
            result.put("recordedAt",time(result,"recordedAt").atOffset(ZoneOffset.UTC).toString());
            result.put("arrivalDeadline",StayPolicy.iso(time(result,"arrivalDeadline")));
        }
        return result;
    }
}
