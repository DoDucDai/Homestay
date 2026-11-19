package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.booking.BookingOwnership;
import com.homestay.db.DBConnection;
import com.homestay.security.AppUser;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** JDBC work keeps the existing room -> booking lock order across payment and stay operations. */
final class BookingWork {
    private BookingWork() {}
    @FunctionalInterface interface Work<T>{T run(Connection c)throws SQLException;}
    static <T>T transaction(Work<T> work){
        try(var c=DBConnection.getConnection()){
            c.setAutoCommit(false);
            try{T result=work.run(c);c.commit();return result;}
            catch(SQLException|RuntimeException e){c.rollback();throw e;}
        }catch(SQLException e){throw ApiErrors.databaseFailure(e);}
    }
    static void admin(AppUser actor){BookingOwnership.userId(actor);if(!"admin".equals(actor.role()))throw new ApiProblem(403,"FORBIDDEN","Thao tác này dành cho quản trị viên.");}
    static Map<String,Object> lock(Connection c,int booking,AppUser actor,boolean admin)throws SQLException{
        Input.id(booking);if(admin)admin(actor);else BookingOwnership.userId(actor);
        var locate=one(c,"SELECT room_id,booker_user_id FROM dbo.Bookings WHERE booking_id=?",booking);
        if(locate==null||!admin&&!Objects.equals(locate.get("booker_user_id"),actor.userId()))throw BookingOwnership.missing();
        int room=number(locate,"room_id");RoomSchedule.lockRoom(c,room);
        var row=one(c,"SELECT * FROM dbo.Bookings WITH(UPDLOCK,HOLDLOCK) WHERE booking_id=?",booking);
        if(row==null||!admin&&!Objects.equals(row.get("booker_user_id"),actor.userId()))throw BookingOwnership.missing();
        if(number(row,"room_id")!=room)throw new RoomSchedule.Conflict("Phòng vừa thay đổi. Hãy tải lại.");
        return row;
    }
    static List<Map<String,Object>> rows(Connection c,String sql,Object...args)throws SQLException{
        try(var s=c.prepareStatement(sql)){bind(s,args);try(var r=s.executeQuery()){
            var result=new ArrayList<Map<String,Object>>();var m=r.getMetaData();
            while(r.next()){Map<String,Object> row=new LinkedHashMap<>();for(int i=1;i<=m.getColumnCount();i++)row.put(m.getColumnLabel(i),r.getObject(i));result.add(row);}return result;
        }}
    }
    static Map<String,Object> one(Connection c,String sql,Object...args)throws SQLException{var rows=rows(c,sql,args);return rows.isEmpty()?null:rows.getFirst();}
    static int update(Connection c,String sql,Object...args)throws SQLException{try(var s=c.prepareStatement(sql)){bind(s,args);return s.executeUpdate();}}
    static int insert(Connection c,String sql,Object...args)throws SQLException{try(var s=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS)){bind(s,args);s.executeUpdate();try(var r=s.getGeneratedKeys()){if(!r.next())throw new SQLException("Missing generated key");return r.getInt(1);}}}
    private static void bind(PreparedStatement s,Object[] args)throws SQLException{for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);}
    static int number(Map<String,Object> row,String key){return ((Number)row.get(key)).intValue();}
    static BigDecimal amount(Map<String,Object> row,String key){return new BigDecimal(row.get(key).toString());}
    static LocalDateTime time(Map<String,Object> row,String key){return row.get(key)==null?null:((Timestamp)row.get(key)).toLocalDateTime();}
    static Timestamp utc(Clock clock){return Timestamp.valueOf(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC).withNano(0));}
    static String key(String key){if(key==null||!key.matches("[A-Za-z0-9_-]{16,80}"))throw ApiErrors.invalid("Cần Idempotency-Key gồm 16–80 ký tự chữ, số, gạch ngang hoặc gạch dưới.");return key;}
    static String hash(String text){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    static void fields(Map<String,Object> body,String...names){if(body==null||!Set.of(names).containsAll(body.keySet()))throw ApiErrors.invalid("Yêu cầu có trường không được hỗ trợ.");}
    static void conflict(String code,String message){throw new ApiProblem(409,code,message);}
}
