#!/usr/bin/env python3
"""Payment ledger and receipt reconciliation plus all earlier pricing, search and security regressions."""
from test_phase1 import ROOT, main

if __name__ == "__main__":
    raise SystemExit(main(standalone_suites=(
        ("account-policy", "com.homestay.security.AccountPolicyChecks"),
        ("account-startup", "com.homestay.security.AccountStartupPolicyChecks"),
        ("database-readiness", "com.homestay.controller.DatabaseReadinessChecks"),
        ("alternatives", "com.homestay.controller.GuestRoomAlternativesChecks"),
        ("expansion", "com.homestay.controller.HomestayExpansionChecks"),
        ("hourly-prices", "com.homestay.controller.HourlyPricingChecks"),
        ("room-images", "com.homestay.controller.RoomImageChecks"),
        ("room-interactions", "com.homestay.controller.RoomInteractionChecks"),
        ("vouchers", "com.homestay.controller.VoucherChecks"),
        ("arrival-performance", "com.homestay.controller.ArrivalPerformanceChecks"),
        ("stay-upgrade", "com.homestay.controller.StayUpgradeChecks"),
        ("nightly-prices", "com.homestay.controller.NightlyPricingChecks"),
    ), extra_suites=(
        ("booking-ownership-http", "com.homestay.security.BookingOwnershipHttpSqlServerIT"),
        ("stay-timing-sql", "com.homestay.controller.StayTimingSqlServerIT"),
        ("public-room-search-http", "com.homestay.controller.GuestRoomSearchHttpSqlServerIT"),
        ("guest-quotes-http", "com.homestay.controller.GuestQuoteHttpSqlServerIT"),
        ("guest-confirmations-http", "com.homestay.controller.GuestConfirmationHttpSqlServerIT"),
        ("guest-services-http", "com.homestay.controller.GuestServicesHttpSqlServerIT"),
        ("payment-ledger-http", "com.homestay.controller.PaymentLedgerHttpSqlServerIT"),
        ("booking-lifecycle-http", "com.homestay.controller.BookingLifecycleHttpSqlServerIT"),
    ), output_directory=ROOT / "backend/target/phase13"))
