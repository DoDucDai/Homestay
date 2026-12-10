package com.homestay.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Logs aggregate funnel counts without identifiers, room filters or questions. */
@Component
final class GuestSearchMetrics {
    private static final Logger LOG = LoggerFactory.getLogger(GuestSearchMetrics.class);
    private long searches, emptySearches, alternativeOffers, alternativeVisits, alternativeQuotes;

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
