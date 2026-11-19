package com.homestay.booking;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import java.sql.*;
import java.util.Map;

/** Ownership comes from an authenticated account, never an unverified guest field. */
public final class BookingOwnership {
    private BookingOwnership() {}

    public static int userId(AppUser actor) {
        if(actor==null || actor.userId()<=0 || !actor.isEnabled())
            throw new ApiProblem(401,"UNAUTHENTICATED","Vui lòng đăng nhập lại!");
        return actor.userId();
    }

    // Only the admin creation API consumes this field. Walk-ins may have no account.
    public static Integer requestedBooker(Connection connection,Map<String,Object> body) throws SQLException {
        if(body.get("bookerUserId")==null) return null;
        int id=Input.integer(body,"bookerUserId",1,Integer.MAX_VALUE);
        try(var statement=connection.prepareStatement("SELECT user_id FROM dbo.Users WHERE user_id=? AND role IN ('admin','customer')")) {
            statement.setInt(1,id);
            try(var rows=statement.executeQuery()) {
                if(!rows.next()) throw ApiErrors.invalid("Tài khoản người đặt không tồn tại hoặc không còn hoạt động!");
            }
        }
        return id;
    }

    public static ApiProblem missing() {
        return ApiErrors.notFound("Không tìm thấy đặt phòng hoặc chứng từ!");
    }
}
