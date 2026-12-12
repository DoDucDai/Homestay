package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.booking.BookingOwnership;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api/guest/favorites")
public class FavoriteRoomController {
    @GetMapping
    public List<Map<String,Object>> list(@AuthenticationPrincipal AppUser actor) {
        int owner=BookingOwnership.userId(actor);
        return transaction(c->rows(c,"""
            SELECT f.room_id AS roomId,r.room_code AS roomCode,r.room_name AS roomName,p.property_name AS propertyName,
                   CAST(CASE WHEN p.accepting_bookings=1 AND r.status<>N'Bảo trì' THEN 1 ELSE 0 END AS BIT) AS bookable
            FROM dbo.FavoriteRooms f JOIN dbo.Rooms r ON f.room_id=r.room_id
            JOIN dbo.Properties p ON p.property_id=r.property_id
            WHERE f.user_id=? ORDER BY f.saved_at_utc DESC,f.room_id DESC
            """,owner));
    }

    @PutMapping("/{roomId}")
    public Map<String,Object> save(@AuthenticationPrincipal AppUser actor,@PathVariable int roomId) {
        int owner=BookingOwnership.userId(actor);
        Input.id(roomId);
        return transaction(c->{
            var room=one(c,"""
                SELECT r.room_id FROM dbo.Rooms r WITH(HOLDLOCK) JOIN dbo.Properties p WITH(HOLDLOCK)
                ON p.property_id=r.property_id WHERE r.room_id=? AND p.accepting_bookings=1 AND r.status<>N'Bảo trì'
                """,roomId);
            if(room==null)throw ApiErrors.notFound("Phòng đang ngừng nhận khách hoặc không còn trong danh mục.");
            update(c,"""
                INSERT dbo.FavoriteRooms(user_id,room_id)
                SELECT ?,? WHERE NOT EXISTS (SELECT 1 FROM dbo.FavoriteRooms WITH(UPDLOCK,HOLDLOCK)
                                             WHERE user_id=? AND room_id=?)
                """,owner,roomId,owner,roomId);
            return Map.of("success",true,"saved",true);
        });
    }

    @DeleteMapping("/{roomId}")
    public Map<String,Object> remove(@AuthenticationPrincipal AppUser actor,@PathVariable int roomId) {
        int owner=BookingOwnership.userId(actor);
        return transaction(c->{
            update(c,"DELETE FROM dbo.FavoriteRooms WHERE user_id=? AND room_id=?",owner,Input.id(roomId));
            return Map.of("success",true,"saved",false);
        });
    }
}
