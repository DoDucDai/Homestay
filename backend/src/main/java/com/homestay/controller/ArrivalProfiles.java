package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.time.Clock;
import java.util.Map;
import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api/bookings/{booking}/arrival")
public final class ArrivalProfiles {
    private final Clock clock;
    private final PaymentLedger ledger;
    public ArrivalProfiles(Clock clock, PaymentLedger ledger) {
        this.clock = clock;
        this.ledger = ledger;
    }

    static Map<String,Object> profile(Connection c, int booking) throws SQLException {
        return one(c, """
            SELECT TOP(1) a.customer_id AS customerId,a.guests,a.verified_by AS verifiedBy,CONVERT(char(10),a.birth_date,23) AS birthDate,
              u.full_name AS verifierName,a.verified_at_utc AS verifiedAt,a.guest_count_reason AS guestCountReason
            FROM dbo.Bookings b JOIN dbo.BookingArrivalProfiles a
              ON a.booking_id=b.booking_id AND a.customer_id=b.customer_id
              AND (a.revision=b.stay_revision OR (b.status IN ('CheckedIn','CheckedOut') AND a.revision<b.stay_revision))
            JOIN dbo.Users u ON u.user_id=a.verified_by
            WHERE b.booking_id=? ORDER BY a.revision DESC
            """, booking);
    }
    static void requireVerified(Connection c, int booking) throws SQLException {
        if (profile(c,booking)==null)
            conflict("PROFILE_REQUIRED","Cần kiểm tra và xác nhận hồ sơ người ở tại trang Vận hành trước khi giao phòng.");
    }

    @GetMapping
    public Map<String,Object> read(@AuthenticationPrincipal AppUser actor,@PathVariable int booking) {
        return transaction(c -> {
            var stay=DeskAccess.lockStay(c,actor,booking);
            var result=one(c,"""
                SELECT b.customer_id AS customerId,b.booker_user_id AS bookerId,b.room_id AS roomId,c.full_name AS customerName,
                  CONVERT(char(10),c.birth_date,23) AS customerBirthDate,
                  COALESCE(JSON_VALUE(g.contact_snapshot,'$.fullName'),u.full_name) AS bookerName,
                  COALESCE(s.guests,TRY_CONVERT(int,JSON_VALUE(g.accepted_snapshot,'$.guests'))) AS guests,
                  CASE WHEN g.booking_id IS NULL THEN 0 ELSE 1 END AS prepaid,
                  COALESCE(h.status,'Unknown') AS housekeeping,r.room_code AS roomCode,
                  b.scheduled_start_at AS scheduledStart,b.scheduled_end_at AS scheduledEnd
                FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id
                LEFT JOIN dbo.Users u ON u.user_id=b.booker_user_id
                LEFT JOIN dbo.Customers c ON c.customer_id=b.customer_id
                LEFT JOIN dbo.RoomHousekeeping h ON h.room_id=b.room_id
                LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id
                LEFT JOIN dbo.BookingGuestState s ON s.booking_id=b.booking_id WHERE b.booking_id=?
                """,booking);
            result.put("scheduledStart",StayPolicy.iso(time(stay,"scheduled_start_at")));
            result.put("scheduledEnd",StayPolicy.iso(time(stay,"scheduled_end_at")));
            result.put("observedAt",clock.instant().toString());
            result.put("revision",stay.get("stay_revision"));
            result.put("status",stay.get("status"));
            var verification=profile(c,booking);
            result.put("verified",verification!=null);
            if(verification!=null) {
                verification.put("verifiedAt",time(verification,"verifiedAt").toInstant(java.time.ZoneOffset.UTC).toString());
                result.put("verification",verification);
            }
            result.put("balance",ledger.summary(c,booking).get("balanceDue"));
            return result;
        });
    }

    @PostMapping
    public Map<String,Object> confirm(@AuthenticationPrincipal AppUser actor,@PathVariable int booking,@RequestBody Map<String,Object> body) {
        fields(body,"customerId","guests","expectedRevision","verified","guestCountReason","birthDate","fullName","documentType","documentNumber","phone");
        boolean staff=DeskAccess.receptionist(actor);
        Integer selected=staff&&body.get("customerId")==null?null:Input.integer(body,"customerId",1,Integer.MAX_VALUE);
        int guests=Input.integer(body,"guests",1,20);
        int revision=Input.integer(body,"expectedRevision",0,Integer.MAX_VALUE);
        var requestedBirth=CustomerController.birthDate(body,clock);
        if (!Boolean.TRUE.equals(body.get("verified"))) throw ApiErrors.invalid("Cần xác nhận đã đối chiếu hồ sơ người ở.");
        return transaction(c -> {
            var stay=DeskAccess.lockStay(c,actor,booking);
            if (!"Confirmed".equals(stay.get("status")) || number(stay,"stay_revision")!=revision)
                conflict("STAY_CHANGED","Đơn đã thay đổi. Tải lại trước khi xác nhận hồ sơ.");
            if (staff && !java.util.Objects.equals(stay.get("customer_id"),selected))
                throw new ApiProblem(403,"DESK_GUEST_CHANGE","Nhờ quản lý thay đổi hồ sơ người ở của đơn này.");
            int customer=selected==null?BookingController.deskCustomer(c,body):selected;
            var profile=one(c,"SELECT birth_date FROM dbo.Customers WHERE customer_id=?",customer);
            if (profile==null)
                throw ApiErrors.invalid("Không tìm thấy hồ sơ người ở.");
            var occupancy=one(c,"""
                SELECT COALESCE(s.guests,TRY_CONVERT(int,JSON_VALUE(g.accepted_snapshot,'$.guests'))) AS agreed,
                  CASE WHEN r.guest_details_source='confirmed' THEN TRY_CONVERT(int,JSON_VALUE(r.guest_details,'$.maxGuests')) END AS capacity
                FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id
                LEFT JOIN dbo.BookingGuestState s ON s.booking_id=b.booking_id
                LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id WHERE b.booking_id=?
                """,booking);
            String reason=null;
            if (occupancy.get("agreed")!=null && number(occupancy,"agreed")!=guests) {
                if(stay.get("booker_user_id")!=null)
                    conflict("GUEST_COUNT_CHANGED","Số người khác thỏa thuận. Cần đổi đặt phòng trước.");
                reason=Input.text(body,"guestCountReason",500,true,null);
                if(occupancy.get("capacity")==null)
                    conflict("CAPACITY_UNKNOWN","Cần xác minh sức chứa phòng trước khi sửa số người.");
            }
            if (occupancy.get("capacity")!=null && guests>number(occupancy,"capacity"))
                conflict("CAPACITY_EXCEEDED","Số người vượt sức chứa phòng.");
            Object birth=profile.get("birth_date");
            if(requestedBirth!=null && !requestedBirth.equals(birth)) {
                update(c,"UPDATE dbo.Customers SET birth_date=? WHERE customer_id=?",requestedBirth,customer);
                birth=requestedBirth;
            }
            update(c,"UPDATE dbo.Bookings SET customer_id=?,stay_revision=stay_revision+1 WHERE booking_id=?",customer,booking);
            update(c,"INSERT dbo.BookingArrivalProfiles(booking_id,revision,customer_id,guests,verified_by,verified_at_utc,guest_count_reason,birth_date) VALUES(?,?,?,?,?,?,?,?)",booking,revision+1,customer,guests,actor.userId(),utc(clock),reason,birth);
            if (reason!=null) update(c,"UPDATE dbo.BookingGuestState SET guests=? WHERE booking_id=?",guests,booking);
            if (one(c,"SELECT guests FROM dbo.BookingGuestState WHERE booking_id=?",booking)==null)
                update(c,"INSERT dbo.BookingGuestState(booking_id,guests) VALUES(?,?)",booking,guests);
            return Map.of("success",true,"revision",revision+1);
        });
    }
}
