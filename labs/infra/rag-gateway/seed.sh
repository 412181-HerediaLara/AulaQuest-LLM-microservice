#!/bin/sh
# Siembra la demo RAG (compose.rag-demo.yaml): si la cohorte no tiene material activo, sube el
# documento de muestra del propio servicio (POST /rag/documents/sample) por el gateway simulado.
#
# Cada corrida usa claves nuevas y solo siembra con la cohorte vacía: así un material retirado desde
# el tablero se vuelve a sembrar en el próximo `up`, sin duplicar si ya hay uno activo.
# Todas las llamadas llevan X-Request-Id y traceparent (W3C), como exige la plataforma.
set -eu

GATEWAY="${RAG_GATEWAY_URL:-http://rag-gateway:8080}"
COHORT="${RAG_DEMO_COHORT:-22222222-2222-2222-2222-222222222222}"

uuid() { cat /proc/sys/kernel/random/uuid; }
hex() { uuid | tr -d '-'; }
traceparent() { echo "00-$(hex)-$(hex | cut -c1-16)-01"; }

get_documents() {
  curl -sS --fail-with-body --retry 10 --retry-all-errors --retry-delay 3 \
    -H "X-Request-Id: $(uuid)" -H "traceparent: $(traceparent)" \
    "$GATEWAY/api/llm/rag/documents?course_cohort_id=$COHORT"
}

documents="$(get_documents)"
if echo "$documents" | grep -q '"active":true'; then
  echo "rag-demo-seed: la cohorte $COHORT ya tiene material activo; no se siembra."
  exit 0
fi

curl -sS --fail-with-body -X POST \
  -H "Idempotency-Key: $(uuid)" -H "X-Request-Id: $(uuid)" -H "traceparent: $(traceparent)" \
  "$GATEWAY/api/llm/rag/documents/sample?course_cohort_id=$COHORT"
echo
echo "rag-demo-seed: documento de muestra sembrado en la cohorte $COHORT."
