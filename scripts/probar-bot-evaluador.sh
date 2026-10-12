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
#    los SCORE_* salen por ahi; se filtra por el header eventType.
#  - Los mensajes rechazados no se publican en llm.events.DLT: quedan en la tabla llm.event_dead_letter,
#    que se lee con psql dentro del contenedor de Postgres (PG_CONTAINER). Desde la tarea #5007 los rechazos
#    del evaluador no guardan el cuerpo (raw_value nulo, solo metadatos en payload); la tabla es compartida
#    y otros listeners pueden seguir guardandolo. El chequeo busca por course_cohort_id y verifica esa regla.
#  - Cada corrida usa ids nuevos, asi que se puede repetir contra el mismo broker sin contaminarse.
#  - Cada ATTEMPT_CLOSED lleva los headers obligatorios traceparent (W3C) y X-Request-Id; sin ellos, o con
#    producer/timestamp fuera de contrato, llm-service lo rechaza a event_dead_letter (casos del bloque 2).
#  - No prueba SCORE_DEFERRED (el bot no falla solo: hay que forzar el fallo del evaluador).
#  - Los bloques 4 a 7 prueban los intentos sin evidencia (chat vacio, solo preguntas sin ayuda): el evaluador
#    publica SCORE_NOT_EVALUATED sin nota y sin llamar al modelo (acuerdo con Tema 05, US #4463).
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

# publicar <event_id> <event_type> <payload> [event_version] [headers] [producer] [timestamp]
#   event_version por defecto 1 ("-" lo omite); headers por defecto $HEADERS_OK, en formato
#   "clave:valor,clave:valor" ("-" no manda ninguno); producer y timestamp van como JSON crudo.
# El envelope se arma por concatenacion: el bash 3.2 de macOS rompe las comillas anidadas dentro de $(...).
publicar() {
  local version=${4:-1} headers=${5:-$HEADERS_OK} producer=${6:-$PRODUCER} timestamp=${7:-$TIMESTAMP}
  local campo_version=''
  [ "$version" != "-" ] && campo_version='"event_version":'$version','
  local msg='{"event_id":"'$1'","event_type":"'$2'",'$campo_version'"timestamp":'$timestamp',"producer":'$producer',"payload":'$3'}'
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

# scores de ESTE intento en llm.events (el topic tambien trae los ATTEMPT_CLOSED: se filtra por el header eventType)
scores() { leer $TOPIC | grep 'eventType:SCORE_CALCULATED' | grep '"attempt_id":"'$ATTEMPT'"'; }

# esperar_scores <cantidad>: reintenta hasta 8 veces (~1 min) y deja el resultado en $encontrados / $n
esperar_scores() {
  local i
  for i in 1 2 3 4 5 6 7 8; do
    encontrados=$(scores); n=$(echo "$encontrados" | grep -c 'SCORE_CALCULATED')
    [ "$n" -ge "$1" ] && return 0
  done
  return 1
}

# esperar_rechazos <event_id>...: la fila se escribe de forma asincrona. Reintenta hasta ver todos los
# event_id rechazados de ESTA cohorte (por campo, no por texto) y deja la lectura en $dlt.
esperar_rechazos() {
  local i id faltan
  for i in 1 2 3 4 5 6 7 8; do
    dlt=$(psql_llm "select payload::text || ' | ' || reason from llm.event_dead_letter where payload ->> 'course_cohort_id' = '$COHORT'")
    faltan=0
    for id in "$@"; do
      echo "$dlt" | grep -q "$id" || faltan=1
    done
    [ "$faltan" -eq 0 ] && return 0
    sleep 3
  done
  return 1
}

TRANSCRIPT='[{"role":"student","content":"No entiendo por que mi recursion no corta"},{"role":"tutor","content":"Que pasa con n en cada llamada?"}]'
P_OK='{"attempt_id":"'$ATTEMPT'","course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","transcript":'$TRANSCRIPT'}'
P_SIN_ATTEMPT='{"course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","transcript":[]}'
P_NO_UUID='{"attempt_id":"abc","course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","transcript":[]}'
P_NO_ARRAY='{"attempt_id":"'$ATTEMPT'","course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","transcript":"hola"}'

echo "Evaluador con el bot, broker en el contenedor $KAFKA_CONTAINER"
echo "intento $ATTEMPT / cohorte $COHORT"
echo

echo "-- 1. ATTEMPT_CLOSED valido"
publicar "$EV_OK" ATTEMPT_CLOSED "$P_OK"
if esperar_scores 1; then
  ok "1  llego un SCORE_CALCULATED"
  linea=$(echo "$encontrados" | head -1)
  [[ "$linea" == *$'\t'"$ATTEMPT"$'\t'* ]] && ok "1  Message Key = attempt_id" || fail "1  la key no es el intento: ${linea:0:200}"
  [[ "$linea" == *'"event_version":1'* ]] && ok "1  event_version = 1" || fail "1  falta event_version 1"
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
publicar "$EV_OK" ATTEMPT_CLOSED "$P_OK"           # mismo event_id repetido
publicar "$EV_OTRO" SOMETHING_ELSE "$P_OK"         # otro event_type
publicar "$EV_A" ATTEMPT_CLOSED "$P_SIN_ATTEMPT"   # sin attempt_id
publicar "$EV_B" ATTEMPT_CLOSED "$P_NO_UUID"       # attempt_id que no es UUID
publicar "$EV_C" ATTEMPT_CLOSED "$P_NO_ARRAY"      # transcript que no es array
publicar "$EV_V" ATTEMPT_CLOSED "$P_OK" -           # sin event_version
publicar "$EV_SIN_TP" ATTEMPT_CLOSED "$P_OK" 1 "X-Request-Id:$REQUEST_ID"                     # sin traceparent
publicar "$EV_TP_MAL" ATTEMPT_CLOSED "$P_OK" 1 "traceparent:$TRACE_ID,X-Request-Id:$REQUEST_ID" # traceparent no W3C
publicar "$EV_SIN_RID" ATTEMPT_CLOSED "$P_OK" 1 "traceparent:$TRACEPARENT"                    # sin X-Request-Id
publicar "$EV_PROD" ATTEMPT_CLOSED "$P_OK" 1 "$HEADERS_OK" '"practice-service"'              # producer fuera de formato
publicar "$EV_TS" ATTEMPT_CLOSED "$P_OK" 1 "$HEADERS_OK" "$PRODUCER" 1790541463              # timestamp numerico
sleep 15
# Una lectura vacia (broker lento) no equivale a "cero scores": se reintenta hasta ver el del bloque 1.
esperar_scores 1
n=$(echo "$encontrados" | grep -c 'SCORE_CALCULATED')
[ "$n" -eq 1 ] && ok "2  sigue habiendo un solo score (event_id repetido, otro event_type e invalidos no lo duplican)" || fail "2  hay $n scores y se esperaba 1"

# Los nueve rechazos tienen que estar en la tabla, por campo (cohorte) y no por texto crudo. Si el writer
# volviera a guardar solo raw_value, payload quedaria vacio y fallan los nueve casos de abajo.
esperar_rechazos "$EV_A" "$EV_B" "$EV_C" "$EV_V" "$EV_SIN_TP" "$EV_TP_MAL" "$EV_SIN_RID" "$EV_PROD" "$EV_TS"
cuerpos=$(psql_llm "select count(*) from llm.event_dead_letter where payload ->> 'course_cohort_id' = '$COHORT' and raw_value is not null")
[ "$cuerpos" = "0" ] && ok "2  la dead-letter del evaluador no guarda el cuerpo del aviso (raw_value nulo)" || fail "2  $cuerpos fila(s) de dead-letter guardan el cuerpo en raw_value"
for par in "$EV_A:sin attempt_id" "$EV_B:attempt_id no UUID" "$EV_C:transcript no es array" "$EV_V:sin event_version" \
           "$EV_SIN_TP:sin traceparent" "$EV_TP_MAL:traceparent no W3C" "$EV_SIN_RID:sin X-Request-Id" \
           "$EV_PROD:producer fuera de formato" "$EV_TS:timestamp numerico"; do
  id=${par%%:*}; nombre=${par#*:}
  echo "$dlt" | grep -q "$id" && ok "2  a event_dead_letter: $nombre" || fail "2  no llego a event_dead_letter: $nombre"
done
echo "$dlt" | grep -q "$EV_OTRO" && fail "2  el otro event_type fue a dead-letter (deberia ignorarse)" || ok "2  el otro event_type se ignora (no va a dead-letter)"
echo "$dlt" | grep -q "$EV_OK" && fail "2  el evento valido repetido fue a dead-letter" || ok "2  el event_id repetido no va a dead-letter"

echo "-- 3. reenviar un intento ya evaluado con un event_id nuevo (una sola nota por intento)"
publicar "$EV_NUEVO" ATTEMPT_CLOSED "$P_OK"
esperar_scores 2 && fail "3  llego un segundo SCORE_CALCULATED (debe haber una sola nota por intento)" || ok "3  no se publica un segundo score"

echo
# sin_nota / scores_de <attempt_id>: resultados de un intento cualquiera en llm.events
sin_nota() { leer $TOPIC | grep 'eventType:SCORE_NOT_EVALUATED' | grep '"attempt_id":"'$1'"'; }
scores_de() { leer $TOPIC | grep 'eventType:SCORE_CALCULATED' | grep '"attempt_id":"'$1'"'; }

# esperar_sin_nota <attempt_id> <cantidad>: reintenta hasta 8 veces y deja el resultado en $encontrados
esperar_sin_nota() {
  local i
  for i in 1 2 3 4 5 6 7 8; do
    encontrados=$(sin_nota "$1"); n=$(echo "$encontrados" | grep -c 'SCORE_NOT_EVALUATED')
    [ "$n" -ge "$2" ] && return 0
  done
  return 1
}

# verificar_sin_nota <bloque> <attempt_id> <motivo>: el evento sin nota de un intento ya llego
verificar_sin_nota() {
  local linea
  linea=$(echo "$encontrados" | head -1)
  [[ "$linea" == *$'	'"$2"$'	'* ]] && ok "$1  Message Key = attempt_id" || fail "$1  la key no es el intento: ${linea:0:200}"
  [[ "$linea" == *'"reason":"'$3'"'* ]] && ok "$1  reason = $3" || fail "$1  reason inesperado: ${linea:0:200}"
  [[ "$linea" == *'"producer":"tema-07-llm-service"'* ]] && ok "$1  producer = tema-07-llm-service" || fail "$1  producer inesperado"
  for h in eventId: eventType:SCORE_NOT_EVALUATED "X-Request-Id:$REQUEST_ID" "traceparent:00-$TRACE_ID-"; do
    [[ "$linea" == *"$h"* ]] && ok "$1  header $h" || fail "$1  falta el header $h"
  done
  [[ "$linea" == *'"score"'* || "$linea" == *'"dimensions"'* ]] && fail "$1  lleva nota (no deberia)" || ok "$1  sin nota: no lleva score ni dimensions"
  local calculados
  calculados=$(scores_de "$2" | grep -c 'SCORE_CALCULATED')
  [ "$calculados" -eq 0 ] && ok "$1  no hay SCORE_CALCULATED para el intento" || fail "$1  hay $calculados SCORE_CALCULATED y se esperaba 0"
}

echo "-- 4. chat vacio: SCORE_NOT_EVALUATED / NO_CHAT, sin nota y sin llamar al modelo"
ATT_VACIO=$(uid); EV_VACIO=$(uid); EV_VACIO_2=$(uid)
P_VACIO='{"attempt_id":"'$ATT_VACIO'","course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","transcript":[]}'
publicar "$EV_VACIO" ATTEMPT_CLOSED "$P_VACIO"
if esperar_sin_nota "$ATT_VACIO" 1; then
  ok "4  llego un SCORE_NOT_EVALUATED"
  verificar_sin_nota 4 "$ATT_VACIO" NO_CHAT
else
  fail "4  no llego ningun SCORE_NOT_EVALUATED en ~1 min"
fi

echo "-- 5. reenviar el intento sin chat con un event_id nuevo (un solo cierre sin nota)"
publicar "$EV_VACIO_2" ATTEMPT_CLOSED "$P_VACIO"
esperar_sin_nota "$ATT_VACIO" 2 && fail "5  llego un segundo SCORE_NOT_EVALUATED (debe haber uno por intento)" || ok "5  no se publica un segundo SCORE_NOT_EVALUATED"

echo "-- 6. solo preguntas sin ayuda (outcome unavailable): SCORE_NOT_EVALUATED / NO_USABLE_TUTOR_RESPONSE"
ATT_CAIDA=$(uid); EV_CAIDA=$(uid)
T_CAIDA='[{"interaction_id":"'$(uid)'","position":0,"role":"student","content":"Hola, necesito ayuda","at":"2026-09-20T14:50:00Z","outcome":"unavailable"}]'
P_CAIDA='{"attempt_id":"'$ATT_CAIDA'","course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","transcript":'$T_CAIDA'}'
publicar "$EV_CAIDA" ATTEMPT_CLOSED "$P_CAIDA"
if esperar_sin_nota "$ATT_CAIDA" 1; then
  ok "6  llego un SCORE_NOT_EVALUATED"
  verificar_sin_nota 6 "$ATT_CAIDA" NO_USABLE_TUTOR_RESPONSE
else
  fail "6  no llego ningun SCORE_NOT_EVALUATED en ~1 min"
fi

echo "-- 7. chat con una pregunta sin ayuda y una respuesta real: se evalua lo utilizable"
ATT_MIXTO=$(uid); EV_MIXTO=$(uid)
T_MIXTO='[{"position":0,"role":"student","content":"No entiendo la recursion","outcome":"completed"},{"position":1,"role":"tutor","content":"Que pasa con n en cada llamada?","outcome":"completed"},{"position":2,"role":"student","content":"Y si el caso base falla?","outcome":"unavailable"}]'
P_MIXTO='{"attempt_id":"'$ATT_MIXTO'","course_cohort_id":"'$COHORT'","learner_id":"'$LEARNER'","transcript":'$T_MIXTO'}'
publicar "$EV_MIXTO" ATTEMPT_CLOSED "$P_MIXTO"
for i in 1 2 3 4 5 6 7 8; do
  calculados=$(scores_de "$ATT_MIXTO" | grep -c 'SCORE_CALCULATED'); [ "$calculados" -ge 1 ] && break
  sleep 2
done
[ "$calculados" -eq 1 ] && ok "7  llego un SCORE_CALCULATED" || fail "7  hay $calculados SCORE_CALCULATED y se esperaba 1"
sin=$(sin_nota "$ATT_MIXTO" | grep -c 'SCORE_NOT_EVALUATED')
[ "$sin" -eq 0 ] && ok "7  no hay SCORE_NOT_EVALUATED" || fail "7  hay $sin SCORE_NOT_EVALUATED y se esperaba 0"

echo
if [ "$fallos" -eq 0 ]; then echo "Evaluador con el bot: todos los casos OK"; else echo "Evaluador con el bot: $fallos caso(s) fallaron"; exit 1; fi
