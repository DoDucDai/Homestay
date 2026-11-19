#!/usr/bin/env python3
"""Phase 1 regressions plus booking ownership HTTP/SQL checks in disposable databases."""
from test_phase1 import ROOT, main


if __name__ == "__main__":
    raise SystemExit(main(
        extra_suites=(("booking-ownership-http", "com.homestay.security.BookingOwnershipHttpSqlServerIT"),),
        output_directory=ROOT / "backend/target/phase2",
    ))
