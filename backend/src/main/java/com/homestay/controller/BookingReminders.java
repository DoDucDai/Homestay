package com.homestay.controller;

import com.homestay.security.MailGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import static com.homestay.controller.BookingWork.*;

@Component
final class BookingReminders {
    private static final Logger LOG = LoggerFactory.getLogger(BookingReminders.class);
    private static final DateTimeFormatter VIETNAM_TIME = DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM/yyyy");
    private static final String BOOKING = "SELECT booking_id,booker_user_id,status,scheduled_start_at,scheduled_end_at FROM dbo.Bookings";
    private final Clock clock;
    private final MailGateway mail;
    private final int arrivalMinutes;
    private final int checkoutMinutes;
    private final boolean emailEnabled;

    private enum Kind {
        Arrival("Confirmed", "scheduled_start_at", "nhận phòng"),
        Checkout("CheckedIn", "scheduled_end_at", "trả phòng");

        final String status;
        final String field;
        final String label;

        Kind(String status, String field, String label) {
            this.status = status;
            this.field = field;
            this.label = label;
        }

        boolean matches(Map<String,Object> booking, LocalDateTime at) {
            return booking != null && booking.get("booker_user_id") != null && status.equals(booking.get("status"))
                    && at.equals(time(booking,field));
        }

        String message(int booking, LocalDateTime at) {
            return "Nhắc " + label + " cho đơn BK" + booking + " lúc " + at.format(VIETNAM_TIME) + " (giờ Việt Nam).";
        }
    }

    BookingReminders(Clock clock, MailGateway mail,
                     @Value("${homestay.reminder.arrival-minutes}") int arrivalMinutes,
                     @Value("${homestay.reminder.checkout-minutes}") int checkoutMinutes,
                     @Value("${homestay.reminder.email-enabled}") boolean emailEnabled) {
        if (arrivalMinutes < 1 || checkoutMinutes < 1 || arrivalMinutes > 1440 || checkoutMinutes > 1440) {
            throw new IllegalArgumentException("Booking reminder windows must be between 1 and 1440 minutes.");
        }
        this.clock = clock;
        this.mail = mail;
        this.arrivalMinutes = arrivalMinutes;
        this.checkoutMinutes = checkoutMinutes;
        this.emailEnabled = emailEnabled;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 45_000)
    void createDue() {
        createDue(Kind.Arrival,arrivalMinutes);
        createDue(Kind.Checkout,checkoutMinutes);
    }

    private void createDue(Kind kind, int minutes) {
        var now = HourlyStay.now(clock);
        var latest = now.plusMinutes(minutes);
        var due = transaction(connection -> rows(connection,"""
                SELECT TOP (25) b.booking_id, b.%1$s AS due_at FROM dbo.Bookings b
                WHERE b.status=? AND b.booker_user_id IS NOT NULL AND b.%1$s>? AND b.%1$s<=?
                    AND NOT EXISTS (SELECT 1 FROM dbo.BookingReminders r WHERE r.booking_id=b.booking_id AND r.kind=? AND r.scheduled_at=b.%1$s)
                ORDER BY b.%1$s,b.booking_id
                """.formatted(kind.field),kind.status,Timestamp.valueOf(now),Timestamp.valueOf(latest),kind.name()));
        for (var entry : due) {
            int id = number(entry,"booking_id");
            var target = time(entry,"due_at");
            transaction(connection -> {
                var booking = one(connection,BOOKING+" WITH (UPDLOCK, ROWLOCK) WHERE booking_id=?",id);
                if (!kind.matches(booking,target) || !target.isAfter(HourlyStay.now(clock))) return null;
                int inserted = update(connection,"""
                        INSERT dbo.BookingReminders(booking_id,kind,scheduled_at,created_at_utc,email_state)
                        SELECT ?,?,?,?,? WHERE NOT EXISTS (
                            SELECT 1 FROM dbo.BookingReminders WHERE booking_id=? AND kind=? AND scheduled_at=?)
                        """,id,kind.name(),Timestamp.valueOf(target),utc(clock),emailEnabled&&mail.configured()?"Pending":"Skipped",
                        id,kind.name(),Timestamp.valueOf(target));
                if (inserted == 1) BookingNotices.add(connection,id,kind.message(id,target),clock);
                return null;
            });
        }
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void sendEmail() {
        if (!emailEnabled || !mail.configured()) return;
        var pending = transaction(connection -> rows(connection,"""
                SELECT TOP (3) booking_id,kind,scheduled_at FROM dbo.BookingReminders
                WHERE email_state='Pending' ORDER BY created_at_utc,booking_id
                """));
        for (var entry : pending) {
            int id = number(entry,"booking_id");
            var kind = Kind.valueOf((String) entry.get("kind"));
            var target = time(entry,"scheduled_at");
            String email = transaction(connection -> {
                var booking = one(connection,BOOKING+" WITH (UPDLOCK, ROWLOCK) WHERE booking_id=?",id);
                Map<String,Object> user = null;
                if (kind.matches(booking,target) && target.isAfter(HourlyStay.now(clock))) {
                    user = one(connection,"SELECT email FROM dbo.Users WHERE user_id=? AND email_verified_at IS NOT NULL",booking.get("booker_user_id"));
                }
                String recipient = user == null ? null : (String) user.get("email");
                boolean send = recipient != null && !recipient.isBlank();
                int claimed = update(connection,"""
                        UPDATE dbo.BookingReminders SET email_state=?
                        WHERE booking_id=? AND kind=? AND scheduled_at=? AND email_state='Pending'
                        """,send?"Sending":"Skipped",id,kind.name(),Timestamp.valueOf(target));
                return claimed == 1 && send ? recipient : null;
            });
            if (email == null) continue;
            String result = "Sent";
            try { mail.send(email,"Homestay · Nhắc "+kind.label,kind.message(id,target)); }
            catch (RuntimeException error) {
                LOG.warn("Could not send booking reminder email for booking {} ({})",id,error.getClass().getSimpleName());
                result = "Failed";
            }
            String state = result;
            transaction(connection -> update(connection,"""
                    UPDATE dbo.BookingReminders SET email_state=?
                    WHERE booking_id=? AND kind=? AND scheduled_at=? AND email_state='Sending'
                    """,state,id,kind.name(),Timestamp.valueOf(target)));
        }
    }
}
