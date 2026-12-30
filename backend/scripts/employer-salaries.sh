#!/usr/bin/env bash
# An honest employer paying 10 salaries. It looks like a mule, so the rule flags it at the
# 8th salary: a false alarm, and the reason a release button is needed.
set -e
. "$(dirname "$0")/common.sh"
post /api/simulator/reset
pay 21 20 100000
for staff in $(seq 22 31); do
    pay 20 "$staff" 8000
done
