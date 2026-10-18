#!/usr/bin/env bash
# Smoke test del RAG de VIDEO (EP-09 / HU 4477, contrato bilateral v1.4.0).
#
# Complementa a scripts/e2e-ingesta-kafka.sh y scripts/e2e-rag-video.sh: en vez
# de repetir el camino general, se enfoca en lo específico de VIDEO:
#   - que la TRANSCRIPCIÓN se haya extraído de verdad (chunks con texto no
#     vacío, no un documento vacío);
#   - que el documento quede con source_type=VIDEO;
#   - las reglas de contrato que solo aplican a VIDEO (IMP-09): url fuera de
#     YouTube -> dead-letter; VIDEO sin url -> dead-letter; y el caso sin
#     traceparent.
#
# Publica COURSE_MATERIAL_PUBLISHED en courses.events como lo haría Cursos
# (Tema 02) y comprueba el efecto real en llm-service + su base.
#
# Uso (con el compose local arriba; broker `kafka-local`):
#   bash scripts/smoke-rag-video.sh
#
# Opcional:
#   E2E_VIDEO_URL=<url de YouTube>   (por defecto, un video con subtítulos)
#   E2E_VIDEO_KEYWORD=<palabra>      (opcional; el caso positivo exige que la
#                                     transcripción la contenga, sin distinguir
#                                     mayúsculas)
#   E2E_COHORT=<uuid de cohorte>     (por defecto, una cohorte nueva)
#   MGMT_URL=<base de management>    (por defecto, http://localhost:8087; con
#                                     vacío, se saltan las comprobaciones por métrica)
#   E2E_TIMEOUT_S=<segundos de espera> (por defecto, 300)
#   KAFKA_CONTAINER=<contenedor del broker>
#   PG_CONTAINER=<contenedor de Postgres>
#
# Notas:
#  - Requiere egress a youtube.com desde el contenedor de llm-service: la
#    transcripción se obtiene de los captions del propio video.
#  - No modifica configuración ni reinicia contenedores; no depende del tutor.
#  - Cada corrida usa ids nuevos, así que se puede repetir contra el mismo broker.
#  - Sale con código distinto de cero si algún caso falla.
set -u
export MSYS_NO_PATHCONV=1

KAFKA_CONTAINER="${KAFKA_CONTAINER:-$(docker ps --format '{{.Names}} {{.Image}}' | awk '$2 ~ /^apache\/kafka/ {print $1; exit}')}"
[ -n "$KAFKA_CONTAINER" ] || { echo "FALLO no encuentro un contenedor de Kafka (definir KAFKA_CONTAINER)"; exit 2; }
PG_CONTAINER="${PG_CONTAINER:-$(docker ps --format '{{.Names}} {{.Image}}' | awk '$2 ~ /postgres|pgvector/ {print $1; exit}')}"
[ -n "$PG_CONTAINER" ] || { echo "FALLO no encuentro un contenedor de Postgres (definir PG_CONTAINER)"; exit 2; }

BS=localhost:29092
TOPIC=courses.events
VIDEO_URL="${E2E_VIDEO_URL:-https://www.youtube.com/watch?v=dQw4w9WgXcQ}"
VIDEO_KEYWORD="${E2E_VIDEO_KEYWORD:-}"
MGMT_URL="${MGMT_URL:-http://localhost:8087}"
# El backoff de un fallo transitorio es 30 s + 2 min + 5 min; el timeout por
# defecto cubre la cadena completa de reintentos antes de un DEAD_LETTER.
E2E_TIMEOUT_S="${E2E_TIMEOUT_S:-600}"

fallos=0
ok()   { echo "OK    $1"; }
fail() { echo "FALLO $1"; fallos=$((fallos + 1)); }
aviso(){ echo "AVISO $1"; }
uid()  { (uuidgen 2>/dev/null || python3 -c 'import uuid; print(uuid.uuid4())' 2>/dev/null || python -c 'import uuid; print(uuid.uuid4())' 2>/dev/null || cat /proc/sys/kernel/random/uuid 2>/dev/null) | tr -d '\r' | tr 'A-Z' 'a-z'; }
kafka() { docker exec -i "$KAFKA_CONTAINER" /opt/kafka/bin/"$@"; }
psql_llm() { docker exec -i "$PG_CONTAINER" psql -U llm -d llm -tAc "$1"; }

# metric <patron>  -> valor de la(s) serie(s) que matchean el prefijo (0 si no hay)
metric() {
  [ -n "$MGMT_URL" ] || { echo ""; return; }
  curl -s --max-time 5 "$MGMT_URL/actuator/prometheus" 2>/dev/null \
    | awk -v pat="$1" 'index($0, pat) == 1 { s += $NF } END { printf "%d", s + 0 }'
}

COHORT="${E2E_COHORT:-$(uid)}"
MATERIAL=$(uid); BAD_URL_MATERIAL=$(uid); NO_URL_MATERIAL=$(uid); NO_TRACE_MATERIAL=$(uid)
UPLOADER=$(uid)
EV_OK=$(uid); EV_BAD_URL=$(uid); EV_NO_URL=$(uid); EV_NO_TRACE=$(uid)
TRACE_ID=$(uid | tr -d '-')
TRACEPARENT="00-$TRACE_ID-00f067aa0ba902b7-01"
REQUEST_ID="req-$MATERIAL"
HEADERS_OK="traceparent:$TRACEPARENT,X-Request-Id:$REQUEST_ID"
PRODUCER='"tema-02-courses-service"'
TIMESTAMP='"2026-10-17T12:00:00Z"'

# envelope <event_id> <payload>
envelope() {
  printf '{"event_id":"%s","event_type":"COURSE_MATERIAL_PUBLISHED","event_version":1,"timestamp":%s,"producer":%s,"payload":%s}' \
    "$1" "$TIMESTAMP" "$PRODUCER" "$2"
}

# payload_video <material_id> <url|->: descriptor VIDEO del contrato v1.4.0.
# Con `-` como url se omite el campo, para el caso "VIDEO sin url".
payload_video() {
  local url_field=""
  [ "$2" != "-" ] && url_field='"url":"'"$2"'",'
  echo '{"material_id":"'$1'","version":1,"source_type":"VIDEO",'$url_field'"course_cohort_id":"'$COHORT'","ownership":{"uploaded_by":"'$UPLOADER'","owner_service":"courses-service"},"published_at":"2026-10-17T12:00:00Z"}'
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

# esperar_dead_letter <material> <patron-reason> -> filas en event_dead_letter
esperar_dead_letter() {
  local n=""
  for _ in $(seq 1 12); do
    n=$(psql_llm "select count(*) from llm.event_dead_letter where source_topic = 'courses.events' and raw_value like '%$1%' and reason like '%$2%'")
    [ "${n:-0}" -ge 1 ] && break
    sleep 5
  done
  echo "${n:-0}"
}

# sin_job <material> -> 0 si no se encoló ningún trabajo
sin_job() { psql_llm "select count(*) from llm.rag_ingestion_jobs where content_id = '$1'"; }

echo "Smoke de RAG de VIDEO, broker en el contenedor $KAFKA_CONTAINER"
echo "cohorte $COHORT / material $MATERIAL"
echo "video   $VIDEO_URL"
[ -n "$VIDEO_KEYWORD" ] && echo "palabra clave esperada: $VIDEO_KEYWORD"
[ -n "$MGMT_URL" ] || aviso "sin MGMT_URL: se saltan las comprobaciones por métrica"
echo

# --- Caso positivo: VIDEO de YouTube con headers ------------------------------
echo "== Caso positivo: VIDEO de YouTube con headers de correlación =="
chunks_antes=$(metric 'llm_rag_ingestion_chunks_total{source_type="video"}')
pages_antes=$(metric 'llm_rag_ingestion_pages_total{route="text",source_type="video"}')

publicar "$EV_OK" "$(payload_video "$MATERIAL" "$VIDEO_URL")" "$HEADERS_OK"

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
  last_error=$(psql_llm "select coalesce(last_error, '') from llm.rag_ingestion_jobs where content_id = '$MATERIAL' order by created_at desc limit 1")
  fail "job de VIDEO no terminó SUCCEEDED (estado: ${estado:-inexistente}, last_error: ${last_error:-vacío})"
  if [ -n "$MGMT_URL" ]; then
    bloqueos=$(metric 'llm_rag_video_transcript_blocked_total')
    [ "${bloqueos:-0}" -gt 0 ] 2>/dev/null && aviso "YouTube bloqueó la extracción de captions (llm_rag_video_transcript_blocked_total=$bloqueos): bloqueo soft transitorio del proveedor, no del pipeline"
  fi
fi

src_type=$(psql_llm "select source_type from llm.rag_documents where content_id = '$MATERIAL' and active order by uploaded_at desc limit 1")
if [ "$src_type" = "VIDEO" ]; then
  ok "documento activo con source_type=VIDEO"
else
  fail "documento activo con source_type inesperado: ${src_type:-sin documento}"
fi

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
if [ "${chunks_reales:-0}" -gt 0 ] 2>/dev/null && [ "${sin_vector:-1}" -eq 0 ] 2>/dev/null; then
  ok "todos los chunks tienen embedding"
else
  fail "hay chunks sin embedding (o no hay chunks): $sin_vector"
fi

# Video-específico: la transcripción debe tener texto (no un documento vacío).
vacios=$(psql_llm "select count(*) from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id where d.content_id = '$MATERIAL' and d.active and length(btrim(coalesce(c.content, ''))) = 0")
if [ "${chunks_reales:-0}" -gt 0 ] 2>/dev/null && [ "${vacios:-1}" -eq 0 ] 2>/dev/null; then
  ok "ningún chunk con contenido vacío (la transcripción se extrajo)"
else
  fail "hay chunks con contenido vacío (o no hay chunks): $vacios"
fi

# Video-específico opcional: la transcripción contiene la palabra clave.
if [ -n "$VIDEO_KEYWORD" ]; then
  con_clave=$(psql_llm "select count(*) from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id where d.content_id = '$MATERIAL' and d.active and lower(c.content) like '%' || lower('$VIDEO_KEYWORD') || '%'")
  if [ "${con_clave:-0}" -ge 1 ] 2>/dev/null; then
    ok "la transcripción contiene la palabra clave '$VIDEO_KEYWORD'"
  else
    fail "la transcripción no contiene la palabra clave '$VIDEO_KEYWORD'"
  fi
fi

preview=$(psql_llm "select left(regexp_replace(coalesce(c.content, ''), '[[:space:]]+', ' ', 'g'), 240) from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id where d.content_id = '$MATERIAL' and d.active order by c.chunk_index limit 1")
[ -n "$preview" ] && echo "      preview: ${preview:0:240}"

indexado=$(psql_llm "select count(*) from llm.event_outbox where event_type = 'MATERIAL_INDEXED' and payload ->> 'material_id' = '$MATERIAL'")
if [ "${indexado:-0}" -ge 1 ] 2>/dev/null; then
  ok "MATERIAL_INDEXED en el outbox"
else
  fail "no se encontró MATERIAL_INDEXED en el outbox"
fi

if [ -n "$MGMT_URL" ]; then
  chunks_despues=$(metric 'llm_rag_ingestion_chunks_total{source_type="video"}')
  pages_despues=$(metric 'llm_rag_ingestion_pages_total{route="text",source_type="video"}')
  if [ "${chunks_despues:-0}" -gt "${chunks_antes:-0}" ] 2>/dev/null; then
    ok "métrica de chunks de video subió ($chunks_antes -> $chunks_despues)"
  else
    fail "métrica de chunks de video no subió ($chunks_antes -> $chunks_despues)"
  fi
  if [ "${pages_despues:-0}" -gt "${pages_antes:-0}" ] 2>/dev/null; then
    ok "métrica de páginas de video subió ($pages_antes -> $pages_despues)"
  else
    fail "métrica de páginas de video no subió ($pages_antes -> $pages_despues)"
  fi
fi
echo

# --- Caso negativo A: url de VIDEO fuera de YouTube (IMP-09) ------------------
echo "== Caso negativo A: url de VIDEO fuera de YouTube =="
rechazos_antes=$(metric 'llm_rag_ingestion_events_rejected_total{reason="invalid_published"}')
publicar "$EV_BAD_URL" "$(payload_video "$BAD_URL_MATERIAL" 'https://vimeo.com/12345')" "$HEADERS_OK"
rechazo=$(esperar_dead_letter "$BAD_URL_MATERIAL" 'fuera de YouTube')
if [ "${rechazo:-0}" -ge 1 ] 2>/dev/null; then
  ok "VIDEO fuera de YouTube quedó en event_dead_letter"
else
  fail "el VIDEO fuera de YouTube no apareció en event_dead_letter"
fi
if [ "$(sin_job "$BAD_URL_MATERIAL")" -eq 0 ] 2>/dev/null; then
  ok "no se encoló ningún job para el VIDEO fuera de YouTube"
else
  fail "se encoló un job para un VIDEO fuera de YouTube"
fi
if [ -n "$MGMT_URL" ]; then
  rechazos_despues=$(metric 'llm_rag_ingestion_events_rejected_total{reason="invalid_published"}')
  if [ "${rechazos_despues:-0}" -gt "${rechazos_antes:-0}" ] 2>/dev/null; then
    ok "métrica de rechazos invalid_published subió ($rechazos_antes -> $rechazos_despues)"
  else
    fail "métrica de rechazos invalid_published no subió ($rechazos_antes -> $rechazos_despues)"
  fi
fi
echo

# --- Caso negativo B: VIDEO sin url -----------------------------------------
echo "== Caso negativo B: VIDEO sin url =="
publicar "$EV_NO_URL" "$(payload_video "$NO_URL_MATERIAL" '-')" "$HEADERS_OK"
rechazo=$(esperar_dead_letter "$NO_URL_MATERIAL" 'sin url para un origen LINK o VIDEO')
if [ "${rechazo:-0}" -ge 1 ] 2>/dev/null; then
  ok "VIDEO sin url quedó en event_dead_letter"
else
  fail "el VIDEO sin url no apareció en event_dead_letter"
fi
if [ "$(sin_job "$NO_URL_MATERIAL")" -eq 0 ] 2>/dev/null; then
  ok "no se encoló ningún job para el VIDEO sin url"
else
  fail "se encoló un job para un VIDEO sin url"
fi
echo

# --- Caso negativo C: VIDEO sin traceparent ---------------------------------
echo "== Caso negativo C: VIDEO sin headers de correlación =="
publicar "$EV_NO_TRACE" "$(payload_video "$NO_TRACE_MATERIAL" "$VIDEO_URL")" "-"
rechazo=$(esperar_dead_letter "$NO_TRACE_MATERIAL" 'traceparent')
if [ "${rechazo:-0}" -ge 1 ] 2>/dev/null; then
  ok "VIDEO sin traceparent quedó en event_dead_letter"
else
  fail "el VIDEO sin traceparent no apareció en event_dead_letter"
fi
if [ "$(sin_job "$NO_TRACE_MATERIAL")" -eq 0 ] 2>/dev/null; then
  ok "no se encoló ningún job para el VIDEO sin traceparent"
else
  fail "se encoló un job para un VIDEO sin traceparent"
fi
echo

if [ "$fallos" -eq 0 ]; then
  echo "SMOKE OK"
  exit 0
fi
echo "SMOKE con $fallos fallo(s)"
exit 1
