package com.homestay.controller;

import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import static com.homestay.controller.GuestRoomSearchHttpSqlServerIT.*;

/** Uses the existing isolated lifecycle fixture, never the shared application database. */
final class StayUpgradeAcceptance {
    private static String key(){return UUID.randomUUID().toString();}
    private static final String INVENTORY="/api/admin/plus/inventory";
    private static final String DESK="/api/desk/plus/messages";
    private static final String WALLET="/api/guest/plus/wallet";
    private static final String POLICY="/api/admin/plus/rewards";
    private static final String EXCHANGE="/api/guest/plus/exchange";
    private static HttpResponse<String> upload(Client client,String path,byte[] photo)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","image/png")
            .header("X-CSRF-TOKEN",client.token).POST(HttpRequest.BodyPublishers.ofByteArray(photo)).build();
        return client.http.send(request,HttpResponse.BodyHandlers.ofString());
    }
    static String beforeCancel(Client guest,int booking)throws Exception{
        String path="/api/guest/plus/stays/"+booking+"/messages";
        var message=guest.writeKey(path,Map.of("kind","Request","body","Đến muộn"),key());
        status(message,200);
        status(guest.writeKey(path,Map.of("kind","Issue","body","Chưa nhận phòng"),key()),409);
        return DESK+"/"+data(message).get("id");
    }
    static void afterCancel(Client guest,Client admin,int booking,String record)throws Exception{
        var messages=guest.get("/api/guest/plus/stays/"+booking+"/messages");
        status(messages,200);
        require("Closed".equals(JSON.readTree(messages.body()).at("/0/state").asText()),"Request left open after cancellation");
        status(admin.write("PUT",record,Map.of("revision",1,"state","Accepted","reply","Đã nhận")),409);
        pass("cancellation closes outstanding requests even for a stale desk session");
    }
    private static Client receptionist(Client admin,String username,int property)throws Exception{
        sql("INSERT dbo.Users(username,password,password_scheme,full_name,role) SELECT '"+username+
            "',password,password_scheme,N'Fixture','customer' FROM dbo.Users WHERE username='alice'");
        status(admin.write("PUT","/api/desk/assignments",Map.of("username",username,"propertyId",property)),200);
        Client staff=new Client();
        staff.login(username);
        return staff;
    }
    static void duringStay(Client admin,Client alice,Client bob,int booking)throws Exception{
        String path="/api/guest/plus/stays/"+booking+"/messages";
        var request=Map.of("kind","Request","body","Thêm khăn");
        String key=key();
        status(bob.writeKey(path,request,key),404);
        var first=alice.writeKey(path,request,key);status(first,200);
        require(data(first).equals(data(alice.writeKey(path,request,key))),"Request replay");
        status(alice.writeKey(path,Map.of("kind","Request","body","Khác"),key),409);
        var issue=alice.writeKey(path,Map.of("kind","Issue","body","Điều hòa"),key());status(issue,200);
        require(JSON.readTree(bob.get(path).body()).size()==0,"Guest isolation");
        status(alice.get(DESK),403);
        String record=DESK+"/"+data(first).get("id");
        var reply=Map.of("revision",1,"state","Accepted","reply","Đã nhận","note","internal-only");
        Client north=receptionist(admin,"frontnorth",42),south=receptionist(admin,"frontsouth",43);
        String report=DESK+"/"+data(issue).get("id");
        String photo="/api/guest/plus/issues/"+data(issue).get("id")+"/photo";
        var sample=RoomImageChecks.sample("png");
        status(upload(bob,photo,sample),404);
        status(upload(alice,photo,sample),200);
        status(upload(alice,photo,sample),200);
        status(north.get(report+"/photo"),403);
        status(south.get(report+"/photo"),200);
        status(south.get(report+"/impact"),200);
        var working=Map.of("revision",1,"state","Working","reply","Đang kiểm tra");
        status(north.write("PUT",report,working),403);
        status(south.write("PUT",report,working),200);
        status(south.write("PUT",report,Map.of("revision",2,"state","Resolved","reply","Đã sửa")),200);
        require("CheckedIn".equals(value("SELECT status FROM dbo.Bookings WHERE booking_id="+booking)),"Issue changed stay");
        var onsite=south.writeKey(DESK,Map.of("roomId",6,"body","Kiểm tra khóa cửa"),key());status(onsite,200);
        status(admin.write("PUT","/api/desk/assignments",Map.of("username","frontsouth","propertyId",42)),200);
        south=new Client();south.login("frontsouth");
        status(upload(south,DESK+"/"+data(onsite).get("id")+"/photo",sample),403);
        status(admin.write("PUT","/api/desk/assignments",Map.of("username","frontsouth","propertyId",43)),200);
        south=new Client();south.login("frontsouth");
        var records=north.get(DESK);status(records,200);
        require(!records.body().contains("Thêm khăn"),"Wrong desk can see a request");
        status(north.get(DESK+"?propertyId=43"),403);
        status(north.get(record+"/impact"),403);
        status(north.write("PUT",record,reply),403);
        require(south.get(DESK).body().contains("Thêm khăn"),"Assigned desk cannot see a request");
        status(south.write("PUT",record,reply),200);
        status(admin.write("PUT",record,reply),409);
        var guest=alice.get(path);status(guest,200);
        require(guest.body().contains("Accepted")&&!guest.body().contains("internal-only"),"Internal note exposed");
        var policy=data(admin.get(POLICY));policy.put("enabled",true);
        status(alice.write("PUT",POLICY,policy),403);
        status(admin.write("PUT",POLICY,policy),200);
        require("0".equals(data(alice.write("POST",WALLET,Map.of())).get("balance").toString()),"Points granted before checkout");
        pass("stay requests, guest isolation, policy access and stale revisions");
    }
    static void completed(Client admin,Client alice,Client bob,int booking)throws Exception{
        var wallet=alice.write("POST",WALLET,Map.of());status(wallet,200);
        var info=data(wallet);
        int points=((Number)info.get("balance")).intValue();
        require(points>0&&data(alice.write("POST",WALLET,Map.of())).get("balance").equals(points),"Wallet replay");
        TIME.at("2031-01-17T12:01");
        var policy=data(admin.get(POLICY));
        policy.put("unitAmount",5000);policy.put("cost",points);
        var changed=admin.write("PUT",POLICY,policy);status(changed,200);
        status(alice.writeKey(EXCHANGE,Map.of("revision",info.get("revision"),"balance",points),key()),409);
        var exchange=Map.of("revision",data(changed).get("revision"),"balance",points);
        Client otherSession=new Client();otherSession.login("alice");
        String first=key(),second=key(),winner;
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->alice.writeKey(EXCHANGE,exchange,first));
            var b=pool.submit(()->otherSession.writeKey(EXCHANGE,exchange,second));
            require(List.of(a.get().statusCode(),b.get().statusCode()).stream().sorted().toList().equals(List.of(200,409)),
                "Two sessions spent the same points");
            winner=a.get().statusCode()==200?first:second;
        }
        var replay=alice.writeKey(EXCHANGE,exchange,winner);status(replay,200);
        var drained=data(alice.write("POST",WALLET,Map.of()));
        require("0".equals(drained.get("balance").toString()) && ((List<?>)drained.get("history")).size()==2,"Voucher issued twice");
        var choice=Map.of("roomId",6,"billingUnit","Night","guests",2,"checkinDate","2031-02-02","checkoutDate","2031-02-03",
            "voucherCode",data(replay).get("code"));
        var denied=bob.write("POST","/api/guest/quotes",choice);status(denied,409);
        require("VOUCHER_ACCOUNT".equals(data(denied).get("code")),"Private voucher accepted for another guest");
        status(alice.write("POST","/api/guest/quotes",choice),200);
        require("0".equals(data(bob.write("POST",WALLET,Map.of())).get("balance").toString()),"Wallet isolation");
        String review="/api/guest/bookings/"+booking+"/review";
        status(alice.write("POST",review,Map.of("rating",5,"comment","Phòng sạch")),200);
        reviewPhotos(admin,alice,bob,booking);
        status(alice.get(INVENTORY),403);
        var put=Map.of("operation","In","site",42,"item","Pillow","reason","Test","qty",1);
        String input=key();
        var firstEntry=admin.writeKey(INVENTORY,put,input);status(firstEntry,200);
        var retry=admin.writeKey(INVENTORY,new TreeMap<>(put),input);status(retry,200);
        require(data(firstEntry).equals(data(retry)),"Inventory retry changed the journal result");
        var changedQty=new HashMap<String,Object>(put);changedQty.put("qty",2);
        status(admin.writeKey(INVENTORY,changedQty,input),409);
        require("1".equals(value("SELECT quantity FROM dbo.SupplyStock WHERE property_id=42 AND sku='Pillow'")),"Inventory retry affected stock");
        var move=Map.of("operation","Transfer","site",42,"destination",43,"item","Pillow","reason","Move","qty",1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Integer> transfer=()->admin.writeKey(INVENTORY,move,key()).statusCode();
            var a=pool.submit(transfer);var b=pool.submit(transfer);
            require(List.of(a.get(),b.get()).stream().sorted().toList().equals(List.of(200,409)),"Transfer concurrency");
        }
        require("1".equals(value("SELECT quantity FROM dbo.SupplyStock WHERE property_id=43 AND sku='Pillow'")),"Destination");
        var reverse=Map.of("operation","Transfer","site",43,"destination",42,"item","Pillow","reason","Return","qty",1);
        status(admin.writeKey(INVENTORY,reverse,key()),200);
        var stale=Map.of("operation","Count","site",42,"item","Pillow","reason","Stale count","qty",9,"expected",0);
        status(admin.writeKey(INVENTORY,stale,key()),409);
        var out=Map.of("operation","Out","site",42,"item","Pillow","reason","Last unit","qty",1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Integer> issue=()->admin.writeKey(INVENTORY,out,key()).statusCode();
            var a=pool.submit(issue);var b=pool.submit(issue);
            require(List.of(a.get(),b.get()).stream().sorted().toList().equals(List.of(200,409)),"Last unit issued twice");
        }
        require("0".equals(value("SELECT SUM(quantity) FROM dbo.SupplyStock WHERE sku='Pillow'")),"Stock reconciliation");
        status(admin.get(INVENTORY),200);
        status(admin.get("/api/admin/plus/insights?propertyId=43&days=7"),200);
        status(bob.get("/api/admin/plus/insights?propertyId=43&days=7"),403);
        var prices=admin.get("/api/admin/plus/prices?roomId=6&date=2031-01-19");status(prices,200);
        require(Boolean.FALSE.equals(data(prices).get("canApply")),"Sparse pricing data");
        pass("wallet idempotency, review metadata, inventory race, analytics and sparse pricing");
    }
    private static void reviewPhotos(Client admin,Client owner,Client other,int booking)throws Exception{
        String photos="/api/guest/plus/reviews/"+booking+"/photos";
        var sample=RoomImageChecks.sample("png");
        status(upload(other,photos,sample),404);
        status(upload(owner,photos,new byte[]{0,1,2}),400);
        status(upload(owner,photos,sample),200);
        require("1".equals(data(upload(owner,photos,sample)).get("count").toString()),"Retry duplicated an image");
        for(int size=10;size<=12;size++){
            var out=new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(size,size,java.awt.image.BufferedImage.TYPE_INT_RGB),"png",out);
            status(upload(owner,photos,out.toByteArray()),size==12?400:200);
        }
        require("3".equals(data(owner.get("/api/guest/bookings/"+booking+"/review")).get("photoCount").toString()),"Wrong owner photo count");
        var review=JSON.readTree(admin.get("/api/admin/reviews").body()).get(0);
        int image=review.at("/images/0/id").asInt();
        require(image>0,"Missing photo for moderation");
        String moderate="/api/admin/plus/review-images/"+image,publicImage="/api/public/review-images/"+image;
        Client anonymous=new Client();
        String list="/api/public/rooms/6/reviews",insights="/api/public/rooms/6/insights";
        status(anonymous.get(publicImage),404);
        var pending = anonymous.get(list);
        status(pending, 200);
        var publicReview = JSON.readTree(pending.body()).path(0);
        require(publicReview.path("reviewId").equals(review.get("reviewId")), "Missing public review");
        require(!publicReview.has("images"), "Pending image metadata visible");
        require(data(anonymous.get(insights)).equals(Map.of("samples",1)),"Sparse review trends exposed");
        var approval=Map.of("revision",1,"approved",true);
        status(other.write("PUT",moderate,approval),403);
        status(admin.write("PUT",moderate,approval),200);
        status(admin.write("PUT",moderate,approval),409);
        status(anonymous.get(publicImage),200);
        var published = anonymous.get(list);
        status(published, 200);
        var approvedImages = JSON.readTree(published.body()).at("/0/images");
        require(approvedImages.isArray() && approvedImages.size() == 1, "Unapproved images published");
        require(approvedImages.get(0).size() == 2 && approvedImages.at("/0/id").asInt() == image
                && approvedImages.at("/0/reviewId").equals(review.get("reviewId")), "Unexpected public image metadata");
        status(admin.write("PUT",moderate,Map.of("revision",2,"approved",false)),200);
        status(anonymous.get(publicImage),404);
        status(admin.write("PUT",moderate,Map.of("revision",3,"approved",true)),200);
        status(admin.write("PUT","/api/admin/reviews/"+review.get("reviewId").asInt()+"/visibility",
            Map.of("revision",1,"visible",false,"reason","Kiểm tra ẩn nhận xét")),200);
        status(anonymous.get(publicImage),404);
        require(data(anonymous.get(insights)).equals(Map.of("samples",0)),"Hidden review still counted");
        pass("review ownership, three-image limit, approval, private image withdrawal and public aggregate refresh");
    }
    static void afterRefund(Client alice,int booking)throws Exception{
        for(int attempt=0;attempt<2;attempt++){
            var wallet=alice.write("POST",WALLET,Map.of());status(wallet,200);
            var info=data(wallet);
            require("-1".equals(info.get("balance").toString()),"Refund did not use checkout rate or was applied twice");
            var adjustment=JSON.readTree(wallet.body()).at("/history/0");
            require(adjustment.path("bookingId").asInt()==booking&&adjustment.path("delta").asInt()==-1,"Wrong reversal");
            status(alice.writeKey(EXCHANGE,Map.of("balance",-1,"revision",info.get("revision")),key()),409);
        }
        pass("partial refund after redemption keeps history, adjusts once at original rate and blocks new redemptions");
    }

    static void repeatMigration()throws Exception{
        String totals="""
            SELECT CONCAT(
                (SELECT COUNT(*) FROM dbo.Bookings),':',(SELECT SUM(grand_total) FROM dbo.Payments),':',
                (SELECT COUNT(*) FROM dbo.RewardPolicy),':',(SELECT COUNT(*) FROM dbo.RewardLedger),':',
                (SELECT SUM(delta) FROM dbo.RewardLedger),':',(SELECT COUNT(*) FROM dbo.StayMessages),':',
                (SELECT SUM(DATALENGTH(image_bytes)) FROM dbo.ReviewImages),':',(SELECT SUM(quantity) FROM dbo.SupplyStock),':',
                (SELECT COUNT(*) FROM dbo.InventoryJournal),':',(SELECT COUNT(*) FROM dbo.PriceDecisions))
            """;
        var baseline=value(totals);
        try(var connection=com.homestay.db.DBConnection.getConnection()){
            for(int i=1;i<=2;i++){
                com.homestay.db.BookingDeskMigration.migrate(connection);
                require(baseline.equals(value(totals)),"Guest operations data changed after migration pass "+i);
            }
        }
        pass("two desk migration reruns preserve booking, settlement, reward, message, photo, inventory and pricing totals");
    }

    static void pricing(Client admin,Client alice)throws Exception{
        TIME.at("2031-01-25T12:00");
        String insights="/api/admin/plus/insights?propertyId=43&days=30";
        var original=admin.get(insights);status(original,200);
        var people=child(data(original),"people");
        require(((Number)people.get("guests")).intValue()>0,"Missing customer on completed stay");
        try{
            sql("UPDATE dbo.Rooms SET property_id=42 WHERE room_id=6");
            require(people.equals(child(data(admin.get(insights)),"people")),"Room reassignment moved guest history");
        }finally{
            sql("UPDATE dbo.Rooms SET property_id=43 WHERE room_id=6");
        }
        facts(admin,3,4,"wifi");
        sql("""
            INSERT dbo.Bookings(room_id,customer_id,checkin_date,checkout_date,status,price_per_night,actual_checkout_at)
            SELECT 3,1,DATEADD(day,n,'20301201'),DATEADD(day,n,'20301202'),'CheckedOut',500000,DATEADD(day,n,'20301202')
            FROM (VALUES(0),(1),(2),(3),(4),(5),(6),(7),(8),(9)) AS days(n)
            """);
        String path="/api/admin/plus/prices?roomId=3&date=2031-02-01";
        var preview=admin.get(path);status(preview,200);
        var card=data(preview);
        require(Boolean.TRUE.equals(card.get("canApply")),"Missing proposal with sufficient history");
        var apply=Map.of("action","Apply","version",card.get("version"));
        var quote=GuestQuoteHttpSqlServerIT.create(alice,Map.of("roomId",3,"billingUnit","Night","guests",2,
            "checkinDate","2031-02-01","checkoutDate","2031-02-02"));
        var pending=admin.writeKey(path,apply,key());status(pending,409);
        require("QUOTE_ACTIVE".equals(data(pending).get("code")),"Unconsumed quote was not protected");
        var receipt=GuestConfirmationHttpSqlServerIT.hold(alice,quote);
        String token=key();
        status(admin.writeKey(path,apply,token),200);
        status(admin.writeKey(path,apply,token),200);
        status(admin.writeKey(path,apply,key()),409);
        var updated=data(admin.get(path));
        require(updated.get("base").equals(card.get("suggested")) && Boolean.TRUE.equals(updated.get("canUndo")),"Price not applied");
        String other=path.replace("02-01","02-02");
        require(Boolean.FALSE.equals(data(admin.get(other)).get("canUndo")),"Undo leaked to another night");
        status(admin.writeKey(other,apply,token),409);
        var reserved=data(alice.get("/api/guest/bookings/"+receipt.get("bookingId")));
        require(reserved.get("amountDue").equals(quote.get("grandTotal")),"Price decision changed an existing hold");
        status(admin.writeKey(path,Map.of("action","Undo","version",updated.get("version")),key()),200);
        require(data(admin.get(path)).get("base").equals(card.get("base")),"Original rate not restored");
        pass("open quote blocks pricing, consumed quote keeps its rate, only the intended night can be restored");
    }
}
