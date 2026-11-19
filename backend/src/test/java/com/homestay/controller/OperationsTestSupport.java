package com.homestay.controller;
import com.homestay.db.DBConnection;
/** Disposable fixtures begin with physically inspected rooms; real rooms are never auto-certified. */
public final class OperationsTestSupport {
    public static void readyAll()throws Exception{try(var c=DBConnection.getConnection();var s=c.createStatement()){s.executeUpdate("INSERT dbo.RoomHousekeeping(room_id,status,revision,updated_at_utc) SELECT room_id,'Ready',1,SYSUTCDATETIME() FROM dbo.Rooms r WHERE NOT EXISTS(SELECT 1 FROM dbo.RoomHousekeeping h WHERE h.room_id=r.room_id)");}}
    public static java.util.Map<String,Object> checkinRevision(int booking)throws Exception {
        try(var c=DBConnection.getConnection()){
            var row=BookingWork.one(c,"SELECT stay_revision FROM dbo.Bookings WHERE booking_id=?",booking);
            return java.util.Map.of("expectedRevision",row.get("stay_revision"));
        }
    }
    public static void inspectedGuest(int booking)throws Exception {
        try(var c=DBConnection.getConnection()){
            var row=BookingWork.one(c,"SELECT b.customer_id,b.stay_revision,COALESCE(s.guests,TRY_CONVERT(int,JSON_VALUE(g.accepted_snapshot,'$.guests')),CASE WHEN TRY_CONVERT(int,JSON_VALUE(r.guest_details,'$.maxGuests'))=1 THEN 1 ELSE 2 END) AS guests FROM dbo.Bookings b JOIN dbo.Rooms r ON b.room_id=r.room_id LEFT JOIN dbo.BookingGuestState s ON s.booking_id=b.booking_id LEFT JOIN dbo.GuestBookingReservations g ON g.booking_id=b.booking_id WHERE b.booking_id=?",booking);
            var user=BookingWork.one(c,"SELECT TOP(1) user_id FROM dbo.Users WHERE role='admin' ORDER BY user_id");
            var actor=new com.homestay.security.AppUser(BookingWork.number(user,"user_id"),"fixture","","Fixture","admin",1);
            var clock=RoomSchedule.CLOCK;
            new ArrivalProfiles(clock,new PaymentLedger(clock,true)).confirm(actor,booking,java.util.Map.of(
                "customerId",row.get("customer_id"),"expectedRevision",row.get("stay_revision"),"guests",row.get("guests"),"verified",true));
        }
    }
    public static void cleaned(int room)throws Exception{try(var c=DBConnection.getConnection();var s=c.prepareStatement("UPDATE dbo.RoomHousekeeping SET status='Ready',revision=revision+1 WHERE room_id=?")){s.setInt(1,room);s.executeUpdate();}}
}
