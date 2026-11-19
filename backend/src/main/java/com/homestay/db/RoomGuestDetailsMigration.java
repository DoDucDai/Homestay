package com.homestay.db;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.*;

/** Import reviewed illustration observations once, preserving every later admin edit. */
public final class RoomGuestDetailsMigration {
    private static final String KEY="illustration-details-20261115-v1";
    private RoomGuestDetailsMigration() {}
    public static void migrate(Connection connection) throws Exception {
        AccountRegistrationMigration.runScript(connection,"/db/012_room_guest_details.sql");
        boolean auto=connection.getAutoCommit();connection.setAutoCommit(false);
        try(var statement=connection.createStatement();var source=RoomGuestDetailsMigration.class.getResourceAsStream("/room-guest-details.json")) {
            if(source==null)throw new IllegalStateException("Missing reviewed room details");
            try(var lock=statement.executeQuery("SELECT COUNT(*) FROM dbo.Rooms WITH(TABLOCKX,HOLDLOCK)")){lock.next();}
            try(var check=connection.prepareStatement("SELECT 1 FROM dbo.RoomGuestDetailsImports WHERE import_key=?")) {
                check.setString(1,KEY);try(var rows=check.executeQuery()){if(rows.next()){connection.commit();return;}}
            }
            var json=new ObjectMapper();var entries=json.readTree(source).get("rooms");
            try(var update=connection.prepareStatement("UPDATE dbo.Rooms SET guest_details=?,guest_details_source='image',guest_details_revision=guest_details_revision+1 WHERE room_code IN (?,?,?) AND guest_details IS NULL")) {
                for(var entry:entries) {
                    String number=entry.get("number").asText();
                    if(!number.matches("[0-9]{3}"))throw new IllegalStateException("Invalid reviewed room number");
                    update.setString(1,json.writeValueAsString(entry.get("facts")));
                    update.setString(2,"Room "+number);update.setString(3,"P"+number);update.setString(4,"DEMO-P"+number);update.executeUpdate();
                }
            }
            try(var marker=connection.prepareStatement("INSERT dbo.RoomGuestDetailsImports(import_key) VALUES(?)")) {marker.setString(1,KEY);marker.executeUpdate();}
            connection.commit();
        } catch(Exception error) {connection.rollback();throw error;}
        finally {connection.setAutoCommit(auto);}
    }
    public static void main(String[] args) throws Exception {
        try(var connection=DBConnection.getConnection()){migrate(connection);}
        System.out.println("Guest room details ready; photo suggestions are labelled and admin edits preserved.");
    }
}
