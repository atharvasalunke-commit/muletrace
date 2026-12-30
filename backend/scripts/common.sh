BASE=${BASE:-http://localhost:8080}
# log in as staff, with the password from the local settings file unless given
LOCAL="$(dirname "${BASH_SOURCE[0]}")/../application-local.properties"
STAFF_PASSWORD=${STAFF_PASSWORD:-$(sed -n 's/^STAFF_PASSWORD=//p' "$LOCAL" 2>/dev/null)}

post() { curl -sf -u "staff:$STAFF_PASSWORD" -X POST "$BASE$1" -H 'Content-Type: application/json' ${2:+-d "$2"}; echo; }
pay() { post /api/transfers "{\"from\":$1,\"to\":$2,\"amount\":$3,\"type\":\"TRANSFER\"}"; sleep "${DELAY:-1}"; }
withdraw() { post /api/transfers "{\"from\":$1,\"to\":null,\"amount\":$2,\"type\":\"WITHDRAWAL\"}"; sleep "${DELAY:-1}"; }
