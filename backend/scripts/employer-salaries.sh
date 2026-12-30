#!/usr/bin/env bash
# An honest employer paying 10 salaries. It looks like a mule, so the rule flags it at the
# 8th salary: a false alarm, and the reason a release button is needed.
set -e
. "$(dirname "$0")/common.sh"
post /api/simulator/reset
# with --verified, a security officer trusts the employer first, so nothing is flagged
if [ "$1" = "--verified" ]; then
    SECURITY_PASSWORD=${SECURITY_PASSWORD:-$(sed -n 's/^SECURITY_PASSWORD=//p' "$LOCAL")}
    curl -sf -u "security:$SECURITY_PASSWORD" -H 'Content-Type: application/json' \
        -d '{"accountId":20,"reason":"Registered employer"}' "$BASE/api/allowlist"; echo
fi
pay 21 20 100000
for staff in $(seq 22 31); do
    pay 20 "$staff" 8000
done
