#!/usr/bin/env python3
"""Phase 3 timing, billing and earlier security regressions in disposable databases."""
from test_phase1 import ROOT, main


if __name__ == "__main__":
    raise SystemExit(main(
        extra_suites=(
            ("booking-ownership-http", "com.homestay.security.BookingOwnershipHttpSqlServerIT"),
            ("hourly-prices", "com.homestay.controller.HourlyPricingChecks"),
            ("nightly-prices", "com.homestay.controller.NightlyPricingChecks"),
            ("stay-timing-sql", "com.homestay.controller.StayTimingSqlServerIT"),
        ), output_directory=ROOT / "backend/target/phase3",
    ))
