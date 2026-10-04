#!/usr/bin/env bash
# Prueba el evaluador de llm-service con el bot (proveedor "fake"), por Kafka.
# Es la misma tanda de casos de la seccion 6 de
# docs/contracts/equipos/llm-service-contrato-para-desafios-practicos.md.
#
# Uso (con el compose de llm-service arriba; usa el broker local `kafka-local` de ese mismo compose):
#   bash scripts/probar-bot-evaluador.sh
#
# Opcional: KAFKA_CONTAINER=<contenedor del broker>  (por defecto, el primero con imagen apache/kafka)
#           PG_CONTAINER=<contenedor de Postgres>    (por defecto, el primero con imagen postgres/pgvector)
#
# Notas:
#  - Publica y lee con los scripts de consola del contenedor del broker; no necesita puertos en el host.
#  - Todo el dominio LLM va por un solo topic, llm.events (contratos-kafka): el ATTEMPT_CLOSED entra ahi y
#    los SCORE_* salen por ahi; se filtra por eventType.
#  - Los mensajes rechazados no se publican en llm.events.DLT: quedan en la tabla llm.event_dead_letter,
#    que se lee con psql dentro del contenedor de Postgres (PG_CONTAINER).
#  - Cada corrida usa ids nuevos, asi que se puede repetir contra el mismo broker sin contaminarse.
#  - Cada ATTEMPT_CLOSED lleva los headers obligatorios traceparent (W3C) y X-Request-Id; sin ellos, o con
#    producer/timestamp fuera de contrato, llm-service lo rechaza a event_dead_letter (casos del bloque 2).
#  - No prueba SCORE_DEFERRED (el bot no falla solo: hay que forzar el fallo del evaluador).
#  - Tarda un par de minutos: lee los topics con timeout y espera para comprobar que NO llegan mensajes.
#  - Sale con codigo distinto de cero si algun caso falla.
set -u
export MSYS_NO_PATHCONV=1

KAFKA_CONTAINER="${KAFKA_CONTAINER:-$(docker ps --format '{{.Names}} {{.Image}}' | awk '$2 ~ /^apache\/kafka/ {print $1; exit}')}"
[ -n "$KAFKA_CONTAINER" ] || { echo "FALLO no encuentro un contenedor de Kafka (definir KAFKA_CONTAINER)"; exit 2; }
BS=localhost:29092
PG_CONTAINER="${PG_CONTAINER:-$(docker ps --format '{{.Names}} {{.Image}}' | awk '$2 ~ /postgres|pgvector/ {print $1; exit}')}"
[ -n "$PG_CONTAINER" ] || { echo "FALLO no encuentro un contenedor de Postgres (definir PG_CONTAINER)"; exit 2; }

fallos=0
ok()   { echo "OK    $1"; }
fail() { echo "FALLO $1"; fallos=$((fallos + 1)); }
uid()  { (uuidgen 2>/dev/null || python -c 'import uuid; print(uuid.uuid4())' 2>/dev/null || cat /proc/sys/kernel/random/uuid 2>/dev/null || powershell.exe -NoProfile -Command '[guid]::NewGuid().ToString()' 2>/dev/null) | tr -d '\r' | tr 'A-Z' 'a-z'; }
kafka() { docker exec -i "$KAFKA_CONTAINER" /opt/kafka/bin/"$@"; }
psql_llm() { docker exec -i "$PG_CONTAINER" psql -U llm -d llm -tAc "$1"; }

# Ids nuevos por corrida
ATTEMPT=$(uid); COHORT=$(uid); LEARNER=$(uid)
EV_OK=$(uid); EV_OTRO=$(uid); EV_A=$(uid); EV_B=$(uid); EV_C=$(uid); EV_V=$(uid); EV_NUEVO=$(uid)
EV_SIN_TP=$(uid); EV_TP_MAL=$(uid); EV_SIN_RID=$(uid); EV_PROD=$(uid); EV_TS=$(uid)
TOPIC=llm.events

# Correlacion del intento: el SCORE_* tiene que volver con el mismo X-Request-Id y el mismo trace-id.
TRACE_ID=$(uid | tr -d '-')
TRACEPARENT="00-$TRACE_ID-00f067aa0ba902b7-01"
REQUEST_ID="req-$ATTEMPT"
HEADERS_OK="traceparent:$TRACEPARENT,X-Request-Id:$REQUEST_ID"
PRODUCER='"tema-05-practice-service"'
TIMESTAMP='"2026-09-20T15:00:00Z"'

# publicar <eventId> <eventType> <payload> [eventVersion] [headers] [producer] [timestamp]
#   eventVersion por defecto 1 ("-" lo omite); headers por defecto $HEADERS_OK, en formato
#   "clave:valor,clave:valor" ("-" no manda ninguno); producer y timestamp van como JSON crudo.
# El envelope se arma por concatenacion: el bash 3.2 de macOS rompe las comillas anidadas dentro de $(...).
publicar() {
  local version=${4:-1} headers=${5:-$HEADERS_OK} producer=${6:-$PRODUCER} timestamp=${7:-$TIMESTAMP}
  local campo_version=''
  [ "$version" != "-" ] && campo_version='"eventVersion":'$version','
  local msg='{"eventId":"'$1'","eventType":"'$2'",'$campo_version'"timestamp":'$timestamp',"producer":'$producer',"payload":'$3'}'
  if [ "$headers" = "-" ]; then
    echo "$msg" | kafka kafka-console-producer.sh --bootstrap-server $BS --topic $TOPIC >/dev/null 2>&1
  else
    # parse.headers: la linea es "<headers>TAB<valor>", con headers "clave:valor" separados por coma.
    printf '%s\t%s\n' "$headers" "$msg" \
      | kafka kafka-console-producer.sh --bootstrap-server $BS --topic $TOPIC \
          --property parse.headers=true >/dev/null 2>&1
  fi
}

# leer <topic>  (todo el topic, con headers y key)
leer() {
  kafka kafka-console-consumer.sh --bootstrap-server $BS --topic "$1" --from-beginning --timeout-ms 6000 \
    --property print.key=true --property print.headers=true 2>/dev/null
}

# scores de ESTE intento en llm.events (el topic tambien trae los ATTEMPT_CLOSED: se filtra por eventType)
scores() { leer $TOPIC | grep 'eventType:SCORE_CALCULATED' | grep '"attemptId":"'$ATTEMPT'"'; }

# esperar_scores <cantidad>: reintenta hasta 8 veces (~1 min) y deja el resultado en $encontrados / $n
esperar_scores() {
  local i
  for i in 1 2 3 4 5 6 7 8; do
    encontrados=$(scores); n=$(echo "$encontrados" | grep -c 'SCORE_CALCULATED')
    [ "$n" -ge "$1" ] && return 0
  done
  return 1
}

TRANSCRIPT='[{"role":"student","content":"No entiendo por que mi recursion no corta"},{"role":"tutor","content":"Que pasa con n en cada llamada?"}]'
P_OK='{"attemptId":"'$ATTEMPT'","courseCohortId":"'$COHORT'","learnerId":"'$LEARNER'","transcript":'$TRANSCRIPT'}'
P_SIN_ATTEMPT='{"courseCohortId":"'$COHORT'","learnerId":"'$LEARNER'","transcript":[]}'
P_NO_UUID='{"attemptId":"abc","courseCohortId":"'$COHORT'","learnerId":"'$LEARNER'","transcript":[]}'
P_NO_ARRAY='{"attemptId":"'$ATTEMPT'","courseCohortId":"'$COHORT'","learnerId":"'$LEARNER'","transcript":"hola"}'

echo "Evaluador con el bot, broker en el contenedor $KAFKA_CONTAINER"
echo "intento $ATTEMPT / cohorte $COHORT"
echo

echo "-- 1. ATTEMPT_CLOSED valido"
publicar "$EV_OK" ATTEMPT_CLOSED "$P_OK"
if esperar_scores 1; then
  ok "1  llego un SCORE_CALCULATED"
  linea=$(echo "$encontrados" | head -1)
  [[ "$linea" == *$'\t'"$ATTEMPT"$'\t'* ]] && ok "1  Message Key = attemptId" || fail "1  la key no es el intento: ${linea:0:200}"
  [[ "$linea" == *'"eventVersion":1'* ]] && ok "1  eventVersion = 1" || fail "1  falta eventVersion 1"
  [[ "$linea" == *'"producer":"tema-07-llm-service"'* ]] && ok "1  producer = tema-07-llm-service" || fail "1  producer inesperado"
  for h in eventId: eventType:SCORE_CALCULATED "X-Request-Id:$REQUEST_ID" "traceparent:00-$TRACE_ID-"; do
    [[ "$linea" == *"$h"* ]] && ok "1  header $h" || fail "1  falta el header $h"
  done
  [[ "$linea" == *"$TRACEPARENT"* ]] && fail "1  el traceparent no es hijo: repite el parent-id del intento" || ok "1  traceparent hijo (mismo trace-id, parent-id nuevo)"
  [[ "$linea" == *'"provider":"fake"'* && "$linea" == *'"model":"fake-evaluator-v1"'* ]] && ok "1  evaluator = fake / fake-evaluator-v1" || fail "1  evaluator inesperado"
  for d in autonomy clarity progression compliance efficiency; do
    [[ "$linea" == *'"'$d'":'* ]] || fail "1  falta la dimension $d"
  done
else
  fail "1  no llego ningun SCORE_CALCULATED en ~1 min"
fi

echo "-- 2. casos que NO deben producir score"
publicar "$EV_OK" ATTEMPT_CLOSED "$P_OK"           # mismo eventId repetido
publicar "$EV_OTRO" SOMETHING_ELSE "$P_OK"         # otro eventType
publicar "$EV_A" ATTEMPT_CLOSED "$P_SIN_ATTEMPT"   # sin attemptId
publicar "$EV_B" ATTEMPT_CLOSED "$P_NO_UUID"       # attemptId que no es UUID
publicar "$EV_C" ATTEMPT_CLOSED "$P_NO_ARRAY"      # transcript que no es array
publicar "$EV_V" ATTEMPT_CLOSED "$P_OK" -           # sin eventVersion
publicar "$EV_SIN_TP" ATTEMPT_CLOSED "$P_OK" 1 "X-Request-Id:$REQUEST_ID"                     # sin traceparent
publicar "$EV_TP_MAL" ATTEMPT_CLOSED "$P_OK" 1 "traceparent:$TRACE_ID,X-Request-Id:$REQUEST_ID" # traceparent no W3C
publicar "$EV_SIN_RID" ATTEMPT_CLOSED "$P_OK" 1 "traceparent:$TRACEPARENT"                    # sin X-Request-Id
publicar "$EV_PROD" ATTEMPT_CLOSED "$P_OK" 1 "$HEADERS_OK" '"practice-service"'              # producer fuera de formato
publicar "$EV_TS" ATTEMPT_CLOSED "$P_OK" 1 "$HEADERS_OK" "$PRODUCER" 1790541463              # timestamp numerico
sleep 15
n=$(scores | grep -c 'SCORE_CALCULATED')
[ "$n" -eq 1 ] && ok "2  sigue habiendo un solo score (eventId repetido, otro eventType e invalidos no lo duplican)" || fail "2  hay $n scores y se esperaba 1"

dlt=$(psql_llm "select raw_value || ' | ' || reason from llm.event_dead_letter where raw_value like '%$COHORT%'")
for par in "$EV_A:sin attemptId" "$EV_B:attemptId no UUID" "$EV_C:transcript no es array" "$EV_V:sin eventVersion" \
           "$EV_SIN_TP:sin traceparent" "$EV_TP_MAL:traceparent no W3C" "$EV_SIN_RID:sin X-Request-Id" \
           "$EV_PROD:producer fuera de formato" "$EV_TS:timestamp numerico"; do
  id=${par%%:*}; nombre=${par#*:}
  echo "$dlt" | grep -q "$id" && ok "2  a event_dead_letter: $nombre" || fail "2  no llego a event_dead_letter: $nombre"
done
echo "$dlt" | grep -q "$EV_OTRO" && fail "2  el otro eventType fue a dead-letter (deberia ignorarse)" || ok "2  el otro eventType se ignora (no va a dead-letter)"
echo "$dlt" | grep -q "$EV_OK" && fail "2  el evento valido repetido fue a dead-letter" || ok "2  el eventId repetido no va a dead-letter"

echo "-- 3. reenviar un intento ya evaluado con un eventId nuevo (una sola nota por intento)"
publicar "$EV_NUEVO" ATTEMPT_CLOSED "$P_OK"
esperar_scores 2 && fail "3  llego un segundo SCORE_CALCULATED (debe haber una sola nota por intento)" || ok "3  no se publica un segundo score"

echo
if [ "$fallos" -eq 0 ]; then echo "Evaluador con el bot: todos los casos OK"; else echo "Evaluador con el bot: $fallos caso(s) fallaron"; exit 1; fi
