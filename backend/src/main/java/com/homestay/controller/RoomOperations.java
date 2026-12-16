package com.homestay.controller;
import com.homestay.api.*;
import com.homestay.db.DBConnection;
import com.homestay.security.AppUser;
import org.springframework.stereotype.Service;
import java.sql.*;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import static com.homestay.controller.BookingWork.*;
@Service
public final class RoomOperations {
    private final Clock clock;
    private record BoardFilter(Integer property,int offset,int bookingOffset,String status,LocalDate date,
                               String view,String group,String search) {}
    private final ConcurrentReads<BoardFilter,Map<String,Object>> adminBoards=new ConcurrentReads<>();
    public RoomOperations(Clock clock){this.clock=clock;}
    static void requireReady(Connection c,int room,Clock clock)throws SQLException{var state=one(c,"SELECT status,ready_after_at FROM dbo.RoomHousekeeping WHERE room_id=?",room);if(state==null||!"Ready".equals(state.get("status")))conflict("ROOM_NOT_READY","Phòng chưa được xác nhận sạch và sẵn sàng. Kiểm tra tại màn hình vận hành.");if(time(state,"ready_after_at")!=null&&HourlyStay.now(clock).isBefore(time(state,"ready_after_at")))conflict("ROOM_CLEANING_BUFFER","Phòng chưa qua thời gian dọn sau chuyển phòng.");}
    static void record(Connection c,int room,Integer booking,Integer actor,String next,String reason,Clock clock)throws SQLException{
        var previous=one(c,"SELECT status,revision FROM dbo.RoomHousekeeping WHERE room_id=?",room);String before=previous==null?"Unknown":(String)previous.get("status");
        if(previous==null)update(c,"INSERT dbo.RoomHousekeeping(room_id,status,revision,updated_by,updated_at_utc) VALUES(?,?,1,?,?)",room,next,actor,utc(clock));else update(c,"UPDATE dbo.RoomHousekeeping SET status=?,revision=revision+1,updated_by=?,updated_at_utc=? WHERE room_id=?",next,actor,utc(clock),room);
        update(c,"INSERT dbo.RoomHousekeepingEvents(room_id,booking_id,actor_user_id,previous_status,next_status,reason,created_at_utc) VALUES(?,?,?,?,?,?,?)",room,booking,actor,before,next,reason,utc(clock));
    }
    public Map<String,Object> change(AppUser actor,int room,Map<String,Object> body){Input.id(room);fields(body,"status","expectedRevision","reason");String state=Input.oneOf(Input.text(body,"status",12,true,null),Set.of("Ready","Dirty","Cleaning"),"Tình trạng vệ sinh"),reason=Input.text(body,"reason",500,true,null);int expected=Input.integer(body,"expectedRevision",0,Integer.MAX_VALUE);
        return transaction(c->{RoomSchedule.lockRoom(c,room);DeskAccess.scope(c,actor,number(one(c,"SELECT property_id FROM dbo.Rooms WHERE room_id=?",room),"property_id"));var previous=one(c,"SELECT status,revision FROM dbo.RoomHousekeeping WHERE room_id=?",room);int revision=previous==null?0:number(previous,"revision");String before=previous==null?"Unknown":(String)previous.get("status");if(revision!=expected)conflict("ROOM_CHANGED","Phòng vừa được người khác cập nhật. Tải lại trước khi tiếp tục.");
            if(one(c,"SELECT booking_id FROM dbo.Bookings WHERE room_id=? AND status='CheckedIn'",room)!=null)conflict("ROOM_OCCUPIED","Phòng đang có khách; chỉ xử lý dọn bàn giao sau khi trả phòng.");
            boolean allowed=switch(before){case "Unknown"->Set.of("Ready","Dirty").contains(state);case "Ready"->"Dirty".equals(state);case "Dirty"->"Cleaning".equals(state);case "Cleaning"->Set.of("Ready","Dirty").contains(state);default->false;};if(!allowed)conflict("HOUSEKEEPING_TRANSITION","Cần bắt đầu dọn trước khi xác nhận đã dọn và kiểm tra xong.");record(c,room,null,actor.userId(),state,reason,clock);return Map.of("success",true,"status",state,"revision",revision+1);
        });
    }
    private static final Set<String> STATUSES=Set.of("Confirmed","CheckedIn","PendingPayment","CheckedOut","Cancelled","Expired","NoShow");

    public Map<String,Object> board(AppUser actor,Integer property,int offset,int bookingOffset,String status,
            LocalDate date,String view,String group,String search) {
        if(property!=null) Input.id(property);
        if(offset<0 || bookingOffset<0) throw ApiErrors.invalid("Trang không hợp lệ.");
        Input.oneOf(view,Set.of("work","history"),"Danh sách");
        Input.oneOf(group,Set.of("","arrivals","departures","overdue","finance"),"Nhóm công việc");
        if(status!=null && !status.isBlank()) Input.oneOf(status,STATUSES,"Trạng thái");
        if(search.length()>100) throw ApiErrors.invalid("Tìm theo mã đơn hoặc tên khách (tối đa 100 ký tự).");
        // Receptionists always need a fresh assignment check, even during a concurrent admin read.
        if (actor != null && "admin".equals(actor.role())) {
            admin(actor);
            return adminBoards.read(new BoardFilter(property,offset,bookingOffset,status,date,view,group,search),
                () -> loadBoard(actor,property,offset,bookingOffset,status,date,view,group,search));
        }
        return loadBoard(actor,property,offset,bookingOffset,status,date,view,group,search);
    }

    private Map<String,Object> loadBoard(AppUser actor,Integer property,int offset,int bookingOffset,String status,
            LocalDate date,String view,String group,String search) {
        try (var c=DBConnection.getConnection()) {
            property=DeskAccess.scope(c,actor,property);
            String scope=property==null?"":" AND r.property_id=?";
            var roomArgs=new ArrayList<Object>();
            if(property!=null) roomArgs.add(property);
            roomArgs.add(offset);
            var rooms=rows(c,"""
                SELECT r.room_id AS roomId,r.room_code AS roomCode,r.room_name AS roomName,r.property_id AS propertyId,
                    p.accepting_bookings AS acceptingBookings,r.status AS inventoryStatus,COALESCE(h.status,'Unknown') AS housekeepingStatus,
                    COALESCE(h.revision,0) AS revision,h.updated_by AS updatedBy,
                    (SELECT TOP (1) room_ready_at FROM dbo.Bookings b WHERE b.room_id=r.room_id
                        AND b.status='CheckedOut' AND b.room_ready_at IS NOT NULL ORDER BY b.room_ready_at DESC) AS checkoutReadyAfter,
                    h.ready_after_at AS moveReadyAfter,
                    (SELECT TOP(1) booking_id FROM dbo.Bookings b WHERE b.room_id=r.room_id AND b.status='CheckedIn') AS occupiedBooking
                FROM dbo.Rooms r JOIN dbo.Properties p ON p.property_id=r.property_id LEFT JOIN dbo.RoomHousekeeping h ON h.room_id=r.room_id WHERE 1=1
                """+scope+" ORDER BY r.room_id OFFSET ? ROWS FETCH NEXT 16 ROWS ONLY",roomArgs.toArray());
            boolean more=rooms.size()>15;
            if(more) rooms.removeLast();

            Clock observed=Clock.fixed(clock.instant(),RoomSchedule.ZONE);
            LocalDateTime now=HourlyStay.now(observed);
            for(var room:rooms) {
                room.put("cleaningUntil",RoomSchedule.cleaningUntil(now,time(room,"checkoutReadyAfter"),time(room,"moveReadyAfter")));
            }
            var bookings=bookingPage(c,property,bookingOffset,status,date,view,group,search.strip(),now);
            boolean bookingHasMore=bookings.size()>15;
            if(bookingHasMore) bookings.removeLast();
            for(var booking:bookings) {
                for(String key:List.of("scheduledStartAt","scheduledEndAt","actualCheckinAt")) {
                    booking.put(key,StayPolicy.iso(time(booking,key)));
                }
            }
            return Map.of("success",true,"rooms",rooms,"bookings",bookings,"hasMore",more,"offset",offset,
                "bookingOffset",bookingOffset,"bookingHasMore",bookingHasMore,"observedAt",observed.instant().toString());
        } catch (SQLException error) {
            throw ApiErrors.databaseFailure(error);
        }
    }

    private List<Map<String,Object>> bookingPage(Connection c,Integer property,int offset,String status,LocalDate date,
            String view,String group,String search,LocalDateTime now)throws SQLException {
        var args=new ArrayList<Object>();
        args.add(Timestamp.valueOf(now));
        var scope=new StringBuilder();
        if(property!=null) {
            scope.append(" AND r.property_id=?");
            args.add(property);
        }
        // Closed stays without a ledger, pending refund or payment review cannot need desk work.
        // Narrow the input before joining historical statements and parsing guest snapshots.
        if ("work".equals(view)) {
            scope.append("""
                 AND b.booking_id IN (
                     SELECT booking_id FROM dbo.Bookings WHERE status IN ('Confirmed','CheckedIn','PendingPayment')
                     UNION ALL SELECT booking_id FROM dbo.PaymentRefundRequests WHERE status='Pending'
                     UNION ALL SELECT booking_id FROM dbo.PaymentIntents WHERE status='Review'
                     UNION ALL SELECT booking_id FROM dbo.PaymentEntries
                 )
                """);
        }
        var filter=new StringBuilder("history".equals(view)
            ? "needsFinance=0 AND status IN ('CheckedOut','Cancelled','Expired','NoShow')"
            : "(needsFinance=1 OR status IN ('Confirmed','CheckedIn','PendingPayment'))");
        if(status!=null && !status.isBlank()) {
            filter.append(" AND status=?");
            args.add(status);
        }
        switch(group) {
            case "arrivals" -> filter.append(" AND status='Confirmed' AND arrivalOverdue=0 AND CAST(scheduledStartAt AS date)=CAST(observedAt AS date)");
            case "departures" -> filter.append(" AND status='CheckedIn' AND CAST(scheduledEndAt AS date)=CAST(observedAt AS date)");
            case "overdue" -> filter.append(" AND arrivalOverdue=1");
            case "finance" -> filter.append(" AND needsFinance=1");
        }
        if(date!=null) {
            filter.append(" AND scheduledStartAt < DATEADD(day,1,CAST(? AS date)) AND scheduledEndAt>CAST(? AS date)");
            args.add(java.sql.Date.valueOf(date));
            args.add(java.sql.Date.valueOf(date));
        }
        if(!search.isEmpty()) {
            filter.append(" AND (CONVERT(varchar(12),bookingId)=? OR UPPER(reference)=UPPER(?) OR CHARINDEX(?,customerName COLLATE Latin1_General_100_CI_AI)>0)");
            args.add(search.replaceFirst("(?i)^BK[ -]?(?=[0-9])",""));
            args.add(search);
            args.add(search);
        }
        args.add(offset);
        String sort="history".equals(view)?"bookingId DESC":
            "CASE WHEN arrivalOverdue=1 OR overdue=1 THEN 0 WHEN needsFinance=1 THEN 1 ELSE 2 END,scheduledStartAt,bookingId";
        return rows(c,"""
            WITH observed AS (SELECT CAST(? AS datetime2) AS observedAt),
            pending_refunds AS (
                SELECT booking_id,COUNT(*) AS total FROM dbo.PaymentRefundRequests WHERE status='Pending' GROUP BY booking_id
            ), payment_reviews AS (
                SELECT booking_id,COUNT(*) AS total FROM dbo.PaymentIntents WHERE status='Review' GROUP BY booking_id
            ), balances AS (
                SELECT booking_id,SUM(CASE WHEN kind='Receipt' THEN amount ELSE -amount END) AS net
                FROM dbo.PaymentEntries GROUP BY booking_id
            ), work AS (
                SELECT b.booking_id AS bookingId,b.room_id AS roomId,r.property_id AS propertyId,
                    r.room_code AS roomCode,b.booker_user_id AS bookerId,b.stay_revision AS stayRevision,
                    g.reference,COALESCE(JSON_VALUE(g.contact_snapshot,'$.fullName'),p.full_name) AS customerName,
                    CASE WHEN b.status='PendingPayment' AND b.hold_expires_at<=o.observedAt THEN 'Expired' ELSE b.status END AS status,
                    o.observedAt,
            """+StayTiming.CHECKIN_START+" AS scheduledStartAt, "+StayTiming.END+"""
                    AS scheduledEndAt,b.actual_checkin_at AS actualCheckinAt,
                    COALESCE(pending_refunds.total,0) AS pendingRefunds,
                    COALESCE(payment_reviews.total,0) AS paymentsToReview,balances.net,
                    COALESCE(n.retained_amount,t.agreed_fee,f.grand_total,0) AS closureTotal
                FROM dbo.Bookings b JOIN dbo.Rooms r ON r.room_id=b.room_id
                LEFT JOIN dbo.Customers p ON p.customer_id=b.customer_id
                LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id
                LEFT JOIN dbo.BookingNoShows n ON n.booking_id=b.booking_id
                LEFT JOIN dbo.BookingCancellationTerms t ON t.booking_id=b.booking_id
                LEFT JOIN dbo.Payments f ON f.booking_id=b.booking_id
                LEFT JOIN pending_refunds ON pending_refunds.booking_id=b.booking_id
                LEFT JOIN payment_reviews ON payment_reviews.booking_id=b.booking_id
                LEFT JOIN balances ON balances.booking_id=b.booking_id
                CROSS JOIN observed o WHERE 1=1
            """+scope+"""
            ), classified AS (
                SELECT *,
                    CAST(CASE WHEN status='Confirmed' AND actualCheckinAt IS NULL AND scheduledEndAt<=observedAt THEN 1 ELSE 0 END AS bit) AS arrivalOverdue,
                    CAST(CASE WHEN status='CheckedIn' AND scheduledEndAt<=observedAt THEN 1 ELSE 0 END AS bit) AS overdue,
                    CAST(CASE WHEN pendingRefunds>0 OR paymentsToReview>0 OR
                        (status IN ('CheckedOut','Cancelled','Expired','NoShow') AND closureTotal<net)
                        THEN 1 ELSE 0 END AS bit) AS needsFinance
                FROM work
            ), booking_page AS (
                SELECT * FROM classified WHERE
            """+filter+" ORDER BY "+sort+" OFFSET ? ROWS FETCH NEXT 16 ROWS ONLY"+"""
            )
            SELECT bookingId,roomId,propertyId,roomCode,bookerId,stayRevision,reference,customerName,status,
                scheduledStartAt,scheduledEndAt,actualCheckinAt,
                (SELECT COUNT(*) FROM dbo.BookingChangeRequests q WHERE q.booking_id=booking_page.bookingId
                    AND q.status IN ('Requested','Quoted')) AS changeRequests,
                pendingRefunds,paymentsToReview,arrivalOverdue,overdue,needsFinance
            FROM booking_page ORDER BY
            """+sort,args.toArray());
    }
}
