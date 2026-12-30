BASE=${BASE:-http://localhost:8080}

post() { curl -sf -X POST "$BASE$1" -H 'Content-Type: application/json' ${2:+-d "$2"}; echo; }
pay() { post /api/transfers "{\"from\":$1,\"to\":$2,\"amount\":$3,\"type\":\"TRANSFER\"}"; sleep "${DELAY:-1}"; }
withdraw() { post /api/transfers "{\"from\":$1,\"to\":null,\"amount\":$2,\"type\":\"WITHDRAWAL\"}"; sleep "${DELAY:-1}"; }
