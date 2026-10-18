#!/usr/bin/env bash
# E2E de RAG de VIDEO (EP-09, HU 4477): de un link de YouTube a una consulta al
# TUTOR, pasando por el bus de eventos como lo haría Cursos (Tema 02).
#
# Extiende scripts/e2e-ingesta-kafka.sh: además de comprobar la ingesta, consulta
# `POST /api/llm/tutor/interactions` como un alumno delegado por practice-service
# y verifica que el tutor responda con el material indexado (sin modificar el
# tutor). La respuesta del tutor no expone fuentes[]; la recuperación se comprueba
# por la métrica `llm.rag.retrieval.chunks` (si se pasa MGMT_URL) y, si no, por el
# texto de la respuesta.
#
#   Caso positivo: VIDEO de YouTube con headers (traceparent, X-Request-Id) ->
#     job SUCCEEDED, documento activo con chunks con embedding, MATERIAL_INDEXED
#     en el outbox, y el tutor responde state=completed con recuperación.
#   Caso negativo: el mismo material sin headers -> event_dead_letter con motivo
#     de traceparent y ningún job encolado.
#
# Uso (con el compose local arriba, ver Notas):
#   bash scripts/e2e-rag-video.sh
#
# Opcional:
#   E2E_VIDEO_URL=<url de YouTube>   (por defecto, un video con subtítulos)
#   E2E_QUESTION=<pregunta>          (por defecto, una pregunta genérica sobre el video)
#   E2E_COHORT=<uuid de cohorte>     (por defecto, la cohorte del workbench 2222…)
#   E2E_BASE_URL=<base del servicio> (por defecto, http://localhost:8086)
#   E2E_TUTOR_URL=<endpoint del tutor> (por defecto, $E2E_BASE_URL/api/llm/tutor/interactions)
#   E2E_LEARNER=<uuid del alumno>    (por defecto, uno nuevo por corrida)
#   E2E_SERVICE_ID=<servicio>        (por defecto, practical-challenge-service; debe ser
#                                     el llm.tutor.trusted-service del entorno)
#   MGMT_URL=<base de management>    (por defecto vacío; si se pasa, se lee la métrica)
#   E2E_RUN_SMOKE=0                  (por defecto 1; encadena scripts/smoke-tutor-desplegado.sh)
#   KAFKA_CONTAINER=<contenedor del broker>  (por defecto, el primero con imagen apache/kafka)
#   PG_CONTAINER=<contenedor de Postgres>    (por defecto, el primero con imagen postgres/pgvector)
#   E2E_TIMEOUT_S=<segundos de espera del caso positivo> (por defecto, 300)
#
# Notas:
#  - Requiere egress a youtube.com desde el contenedor de llm-service: la transcripción
#    se obtiene de los captions del propio video (cliente innertube).
#  - El flag LLM_RAG_SOURCES_VIDEO_ENABLED tiene que estar en true (override de compose)
#    y LLM_RAG_VIDEO_ENABLED en true.
#  - El paso del tutor exige que llm-service resuelva al alumno delegado (X-Delegated-User
#    = learner_id) con el scope llm.tutor.interact, y que el puerto 8086 esté publicado
#    (compose.debug.yaml).
#  - Se publica y lee con los scripts de consola del broker; no necesita puertos en el host.
#  - Cada corrida usa ids nuevos para los eventos, así que se puede repetir.
#  - Sale con código distinto de cero si algún caso falla.
set -u
export MSYS_NO_PATHCONV=1

KAFKA_CONTAINER="${KAFKA_CONTAINER:-$(docker ps --format '{{.Names}} {{.Image}}' | awk '$2 ~ /^apache\/kafka/ {print $1; exit}')}"
[ -n "$KAFKA_CONTAINER" ] || { echo "FALLO no encuentro un contenedor de Kafka (definir KAFKA_CONTAINER)"; exit 2; }
PG_CONTAINER="${PG_CONTAINER:-$(docker ps --format '{{.Names}} {{.Image}}' | awk '$2 ~ /postgres|pgvector/ {print $1; exit}')}"
[ -n "$PG_CONTAINER" ] || { echo "FALLO no encuentro un contenedor de Postgres (definir PG_CONTAINER)"; exit 2; }

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
BS=localhost:29092
TOPIC=courses.events
VIDEO_URL="${E2E_VIDEO_URL:-https://www.youtube.com/watch?v=dQw4w9WgXcQ}"
QUESTION="${E2E_QUESTION:-What is this video about?}"
COHORT="${E2E_COHORT:-22222222-2222-2222-2222-222222222222}"
BASE_URL="${E2E_BASE_URL:-http://localhost:8086}"
TUTOR_URL="${E2E_TUTOR_URL:-$BASE_URL/api/llm/tutor/interactions}"
TUTOR_SERVICE="${E2E_SERVICE_ID:-practical-challenge-service}"
TUTOR_SCOPE="${E2E_SCOPE:-llm.tutor.interact}"
MGMT_URL="${MGMT_URL:-}"
RUN_SMOKE="${E2E_RUN_SMOKE:-1}"
E2E_TIMEOUT_S="${E2E_TIMEOUT_S:-300}"

fallos=0
ok()   { echo "OK    $1"; }
fail() { echo "FALLO $1"; fallos=$((fallos + 1)); }
aviso(){ echo "AVISO $1"; }
uid()  { (uuidgen 2>/dev/null || python3 -c 'import uuid; print(uuid.uuid4())' 2>/dev/null || python -c 'import uuid; print(uuid.uuid4())' 2>/dev/null || cat /proc/sys/kernel/random/uuid 2>/dev/null) | tr -d '\r' | tr 'A-Z' 'a-z'; }
kafka() { docker exec -i "$KAFKA_CONTAINER" /opt/kafka/bin/"$@"; }
psql_llm() { docker exec -i "$PG_CONTAINER" psql -U llm -d llm -tAc "$1"; }
json_field() { python3 -c 'import json,sys; print(json.load(sys.stdin).get(sys.argv[1],""))' "$1" 2>/dev/null; }
# retrieval_count -> fragmentos recuperados por el chat RAG (0 si no hay métrica)
retrieval_count() {
  [ -n "$MGMT_URL" ] || { echo ""; return; }
  curl -s --max-time 5 "$MGMT_URL/actuator/prometheus" 2>/dev/null \
    | awk '/^llm_rag_retrieval_chunks(_total)?(\{| )/ { s += $NF } END { printf "%d", s }'
}

LEARNER="${E2E_LEARNER:-$(uid)}"
MATERIAL=$(uid); BAD_MATERIAL=$(uid)
UPLOADER=$(uid)
EV_OK=$(uid); EV_SIN_HEADERS=$(uid)
TRACE_ID=$(uid | tr -d '-')
TRACEPARENT="00-$TRACE_ID-00f067aa0ba902b7-01"
REQUEST_ID="req-$MATERIAL"
HEADERS_OK="traceparent:$TRACEPARENT,X-Request-Id:$REQUEST_ID"
PRODUCER='"tema-02-courses-service"'
TIMESTAMP='"2026-10-17T12:00:00Z"'

# envelope <event_id> <payload>
envelope() {
  echo '{"event_id":"'$1'","event_type":"COURSE_MATERIAL_PUBLISHED","event_version":1,"timestamp":'$TIMESTAMP',"producer":'$PRODUCER',"payload":$2}'
}

# payload_video <material_id>: descriptor LINK/VIDEO del contrato bilateral v1.4.0.
payload_video() {
  echo '{"material_id":"'$1'","version":1,"source_type":"VIDEO","url":"'$VIDEO_URL'","course_cohort_id":"'$COHORT'","ownership":{"uploaded_by":"'$UPLOADER'","owner_service":"courses-service"},"published_at":"2026-10-17T12:00:00Z"}'
}

# publicar <event_id> <payload> <headers|->
publicar() {
  local msg
  msg=$(envelope "$1" "$2")
  if [ "$3" = "-" ]; then
    echo "$msg" | kafka kafka-console-producer.sh --bootstrap-server $BS --topic $TOPIC >/dev/null 2>&1
  else
    printf '%s\t%s\n' "$3" "$msg" \
      | kafka kafka-console-producer.sh --bootstrap-server $BS --topic $TOPIC \
          --property parse.headers=true >/dev/null 2>&1
  fi
}

echo "E2E de RAG de VIDEO, broker en el contenedor $KAFKA_CONTAINER"
echo "cohorte $COHORT / material $MATERIAL / alumno $LEARNER"
echo "video   $VIDEO_URL"
echo "tutor   $TUTOR_URL (servicio $TUTOR_SERVICE)"
echo

# --- Caso positivo: VIDEO de YouTube con headers ------------------------------
echo "== Caso positivo: VIDEO con headers de correlación =="
publicar "$EV_OK" "$(payload_video "$MATERIAL")" "$HEADERS_OK"

estado=""
esperados=$((E2E_TIMEOUT_S / 5))
[ "$esperados" -ge 1 ] || esperados=1
for _ in $(seq 1 "$esperados"); do
  estado=$(psql_llm "select state from llm.rag_ingestion_jobs where content_id = '$MATERIAL' order by created_at desc limit 1")
  [ "$estado" = "SUCCEEDED" ] && break
  [ "$estado" = "DEAD_LETTER" ] || [ "$estado" = "FAILED" ] && break
  sleep 5
done
if [ "$estado" = "SUCCEEDED" ]; then
  ok "job de VIDEO en estado SUCCEEDED"
else
  fail "job de VIDEO no terminó SUCCEEDED (estado: ${estado:-inexistente})"
fi

document_id=$(psql_llm "select id from llm.rag_documents where content_id = '$MATERIAL' and active order by uploaded_at desc limit 1")
chunk_count=$(psql_llm "select coalesce(chunk_count, 0) from llm.rag_documents where content_id = '$MATERIAL' and active order by uploaded_at desc limit 1")
if [ "${chunk_count:-0}" -gt 0 ] 2>/dev/null; then
  ok "documento activo con chunk_count=$chunk_count"
else
  fail "documento activo sin chunks (chunk_count: ${chunk_count:-vacío})"
fi

chunks_reales=$(psql_llm "select count(*) from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id where d.content_id = '$MATERIAL' and d.active")
if [ "${chunks_reales:-0}" -gt 0 ] 2>/dev/null; then
  ok "rag_chunks con filas: $chunks_reales"
else
  fail "rag_chunks sin filas para el material"
fi

sin_vector=$(psql_llm "select count(*) from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id where d.content_id = '$MATERIAL' and c.embedding is null")
if [ "${sin_vector:-1}" -eq 0 ] 2>/dev/null; then
  ok "todos los chunks tienen embedding"
else
  fail "hay chunks sin embedding: $sin_vector"
fi

indexado=$(psql_llm "select count(*) from llm.event_outbox where event_type = 'MATERIAL_INDEXED' and payload ->> 'material_id' = '$MATERIAL'")
if [ "${indexado:-0}" -ge 1 ] 2>/dev/null; then
  ok "MATERIAL_INDEXED en el outbox"
else
  fail "no se encontró MATERIAL_INDEXED en el outbox"
fi
echo

# --- Consulta al TUTOR (alumno delegado) -------------------------------------
echo "== Consulta al tutor (alumno delegado por $TUTOR_SERVICE) =="
if [ -z "${document_id:-}" ]; then
  fail "sin document_id activo no se puede consultar el tutor"
else
  tutor_payload='{"attempt_id":"'$(uid)'","challenge_id":"'$(uid)'","course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","message":"'$QUESTION'","risk_level":"medium"}'
  antes=$(retrieval_count)
  tutor_response=$(curl -s -w '\n%{http_code}' -X POST "$TUTOR_URL" \
    -H 'Content-Type: application/json' \
    -H "Idempotency-Key: $(uid)" \
    -H 'X-Principal-Type: service' \
    -H "X-Service-Id: $TUTOR_SERVICE" \
    -H "X-Service-Scopes: $TUTOR_SCOPE" \
    -H "X-Delegated-User: $LEARNER" \
    -H "X-Request-Id: $REQUEST_ID" \
    -H "traceparent: $TRACEPARENT" \
    -d "$tutor_payload" 2>/dev/null)
  http_code=$(printf '%s' "$tutor_response" | tail -n1)
  tutor_body=$(printf '%s' "$tutor_response" | sed '$d')
  despues=$(retrieval_count)

  if [ "$http_code" = "200" ]; then
    ok "el tutor respondió 200"
  else
    fail "el tutor no respondió 200 (HTTP ${http_code:-?}) -> ${tutor_body:0:200}"
  fi

  tutor_estado=$(printf '%s' "$tutor_body" | json_field state)
  if [ "$tutor_estado" = "completed" ]; then
    ok "state=completed (el tutor respondió con el modelo)"
  else
    fail "state inesperado del tutor: ${tutor_estado:-sin respuesta} -> ${tutor_body:0:200}"
  fi

  if [ -n "$MGMT_URL" ]; then
    if [ "${despues:-0}" -gt "${antes:-0}" ] 2>/dev/null; then
      ok "el tutor recuperó material (llm.rag.retrieval.chunks $antes -> $despues)"
    else
      fail "el tutor no incrementó la recuperación (retrieval.chunks $antes -> $despues)"
    fi
  elif [ -n "$(printf '%s' "$tutor_body" | json_field message)" ]; then
    aviso "sin MGMT_URL: el tutor devolvió mensaje; la recuperación no se pudo comprobar por métrica"
  else
    fail "el tutor devolvió un mensaje vacío: ${tutor_body:0:200}"
  fi
fi
echo

# --- Smoke del tutor ---------------------------------------------------------
if [ "$RUN_SMOKE" = "1" ] && [ -f "$SCRIPT_DIR/smoke-tutor-desplegado.sh" ]; then
  echo "== Smoke del tutor desplegado =="
  if BASE_URL="$BASE_URL" SERVICE_ID="$TUTOR_SERVICE" COHORT="$COHORT" MGMT_URL="$MGMT_URL" \
      bash "$SCRIPT_DIR/smoke-tutor-desplegado.sh"; then
    ok "smoke del tutor sin fallos"
  else
    fail "smoke del tutor con fallos"
  fi
  echo
fi

# --- Caso negativo: VIDEO sin headers ----------------------------------------
echo "== Caso negativo: VIDEO sin headers de correlación =="
publicar "$EV_SIN_HEADERS" "$(payload_video "$BAD_MATERIAL")" "-"

rechazo=""
for _ in $(seq 1 12); do
  rechazo=$(psql_llm "select count(*) from llm.event_dead_letter where raw_value like '%$BAD_MATERIAL%' and reason like '%traceparent%'")
  [ "${rechazo:-0}" -ge 1 ] && break
  sleep 5
done
if [ "${rechazo:-0}" -ge 1 ] 2>/dev/null; then
  ok "evento sin traceparent quedó en event_dead_letter"
else
  fail "el evento sin traceparent no apareció en event_dead_letter"
fi

jobs_negativos=$(psql_llm "select count(*) from llm.rag_ingestion_jobs where content_id = '$BAD_MATERIAL'")
if [ "${jobs_negativos:-1}" -eq 0 ] 2>/dev/null; then
  ok "no se encoló ningún job para el evento rechazado"
else
  fail "se encoló un job para un evento que debía rechazarse"
fi
echo

if [ "$fallos" -eq 0 ]; then
  echo "E2E OK"
  exit 0
fi
echo "E2E con $fallos fallo(s)"
exit 1
