#!/usr/bin/env python3
"""Guest confirmation and expiring payment holds plus all earlier pricing, search and security regressions."""
from test_phase1 import ROOT, main

if __name__ == "__main__":
    raise SystemExit(main(extra_suites=(
        ("booking-ownership-http", "com.homestay.security.BookingOwnershipHttpSqlServerIT"),
        ("hourly-prices", "com.homestay.controller.HourlyPricingChecks"),
        ("nightly-prices", "com.homestay.controller.NightlyPricingChecks"),
        ("stay-timing-sql", "com.homestay.controller.StayTimingSqlServerIT"),
        ("public-room-search-http", "com.homestay.controller.GuestRoomSearchHttpSqlServerIT"),
        ("guest-quotes-http", "com.homestay.controller.GuestQuoteHttpSqlServerIT"),
        ("guest-confirmations-http", "com.homestay.controller.GuestConfirmationHttpSqlServerIT"),
    ), output_directory=ROOT / "backend/target/phase6"))
