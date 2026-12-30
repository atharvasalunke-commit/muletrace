#!/usr/bin/env bash
# Scam money passed along a chain: C -> M1 -> M2 -> M3, then C splits the rest.
# Expected: 45000 held, 5000 withdrawn.
set -e
. "$(dirname "$0")/common.sh"
post /api/simulator/reset
pay 1 2 50000
pay 2 3 20000
pay 3 4 18000
pay 4 5 15000
withdraw 5 5000
pay 2 6 5000
pay 2 7 5000
pay 2 8 5000   # fourth account paid by C: the alert
