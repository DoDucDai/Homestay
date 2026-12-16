package com.homestay.controller;

import java.sql.*;
import java.time.Clock;
import java.util.*;
import static com.homestay.controller.BookingWork.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Logs aggregate funnel counts without identifiers, room filters or questions. */
@Component
final class GuestSearchMetrics {
    @org.springframework.beans.factory.annotation.Value("${homestay.upgrade.enabled:true}")
    private boolean upgradeEnabled=true;
    private static final Logger LOG = LoggerFactory.getLogger(GuestSearchMetrics.class);
    private long searches, emptySearches, alternativeOffers, alternativeVisits, alternativeQuotes;

    private final Clock clock;
    GuestSearchMetrics(Clock clock){this.clock=clock;}

    // Keep only a digest of the operation key, never query text or account details.
    static void event(Connection c,Clock clock,String kind,String identity,Integer property,boolean simulated)throws SQLException {
        String digest=hash(kind+"/"+identity);
        update(c,"""
            INSERT dbo.GuestFunnelEvents(event_hash,kind,property_id,event_at_utc,simulated)
            SELECT ?,?,?,?,? WHERE NOT EXISTS
            (SELECT 1 FROM dbo.GuestFunnelEvents WITH(UPDLOCK,HOLDLOCK) WHERE event_hash=CAST(? AS char(64)))
            """,digest,kind,property,utc(clock),simulated,digest);
    }

    void track(String kind,String id,Integer property){
        try{ transaction(c->{event(c,clock,kind,id,property,false);return null;}); }
        catch(RuntimeException e){LOG.warn("Guest metric unavailable for {}",kind);}
    }

    void impressions(String id,Object result){
        if(!upgradeEnabled||!(result instanceof List<?> rooms)||rooms.isEmpty())return;
        var ids=new TreeSet<Integer>();
        for(var item:rooms)if(item instanceof Map<?,?> room && room.get("roomId") instanceof Number n)ids.add(n.intValue());
        if(ids.isEmpty())return;
        try{
            transaction(c->{
                String values=String.join(",",Collections.nCopies(ids.size(),"(?)"));
                List<Object> args=new ArrayList<>();
                args.add(hash("Search/"+id));args.add(utc(clock));args.addAll(ids);args.add(args.getFirst());
                update(c,"INSERT dbo.RoomSearchViews(event_hash,viewed_utc,room_id) SELECT ?,?,v.id FROM (VALUES "+values+
                    ") v(id) WHERE NOT EXISTS (SELECT 1 FROM dbo.RoomSearchViews WITH(UPDLOCK,HOLDLOCK) WHERE event_hash=CAST(? AS char(64)) AND room_id=v.id)",args.toArray());
                return null;
            });
        }catch(RuntimeException e){LOG.warn("Room impression counts unavailable");}
    }

    static void paid(Connection c,Clock clock,int booking,boolean simulated)throws SQLException{
        event(c,clock,"Paid",Integer.toString(booking),PaymentLedger.postingProperty(c,booking),simulated);
    }

    synchronized void search(boolean empty) {
        searches++;
        if (empty) emptySearches++;
    }

    synchronized void alternativeOffer() {
        alternativeOffers++;
    }

    synchronized void alternativeVisit() {
        alternativeVisits++;
    }

    synchronized void alternativeQuote() {
        alternativeQuotes++;
    }

    @Scheduled(fixedDelay = 300_000)
    @jakarta.annotation.PreDestroy
    synchronized void publish() {
        if (searches + alternativeOffers + alternativeVisits + alternativeQuotes == 0) return;
        LOG.info("guest_search_funnel searches={} empty={} alternative_offers={} alternative_visits={} alternative_quotes={}",
                searches, emptySearches, alternativeOffers, alternativeVisits, alternativeQuotes);
        searches = emptySearches = alternativeOffers = alternativeVisits = alternativeQuotes = 0;
    }
}
