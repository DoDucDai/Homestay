package com.homestay.controller;

import com.homestay.api.ApiErrors;
import com.homestay.api.ApiProblem;
import com.homestay.api.Input;
import com.homestay.booking.BookingOwnership;
import com.homestay.security.AppUser;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

import static com.homestay.controller.BookingWork.*;

final class DeskAccess {
    private DeskAccess() {}

    static boolean receptionist(AppUser actor) { return actor != null && "receptionist".equals(actor.role()); }

    static Integer scope(Connection connection, AppUser actor, Integer requested) throws SQLException {
        int owner = BookingOwnership.userId(actor);
        if ("admin".equals(actor.role())) return requested;
        if (!receptionist(actor)) throw forbidden();
        var assignment = one(connection,"SELECT property_id FROM dbo.DeskAssignments WITH (HOLDLOCK) WHERE user_id=?",owner);
        if (assignment == null) throw forbidden();
        int property = number(assignment,"property_id");
        if (requested != null && requested != property) throw forbidden();
        return property;
    }

    static void room(Connection connection, AppUser actor, int roomId) throws SQLException {
        if (actor == null || "admin".equals(actor.role())) return;
        var room = one(connection,"SELECT property_id FROM dbo.Rooms WHERE room_id=?",roomId);
        if (room == null) throw ApiErrors.notFound("Không tìm thấy phòng.");
        scope(connection,actor,number(room,"property_id"));
    }

    static Map<String,Object> lockStay(Connection connection, AppUser actor, int booking) throws SQLException {
        if (!receptionist(actor)) return lock(connection,booking,actor,true);
        Input.id(booking);
        var location = one(connection,"SELECT room_id FROM dbo.Bookings WHERE booking_id=?",booking);
        if (location == null) throw BookingOwnership.missing();
        int room = number(location,"room_id");
        RoomSchedule.lockRoom(connection,room);
        room(connection,actor,room);
        var stay = one(connection,"SELECT * FROM dbo.Bookings WITH (UPDLOCK,HOLDLOCK) WHERE booking_id=?",booking);
        if (stay == null || number(stay,"room_id")!=room) throw BookingOwnership.missing();
        return stay;
    }

    private static ApiProblem forbidden() {
        return new ApiProblem(403,"DESK_PROPERTY_FORBIDDEN","Bạn chỉ được thao tác tại cơ sở được phân công.");
    }
}
