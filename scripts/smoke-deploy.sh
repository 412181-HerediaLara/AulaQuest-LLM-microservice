#!/usr/bin/env bash
# Smoke test post-deploy de llm-service. Solo lectura: no crea datos, no llama a ningun proveedor LLM.
#
# Uso:
#   BASE_URL=https://<host>/ MGMT_URL=http://<host>:8087 bash scripts/smoke-deploy.sh
#   (local con el overlay compose.debug.yaml: valores por defecto)
#
# Opcional: BASE_URL=http://localhost:8086   puerto de la app (rutas /api/llm/**)
#           MGMT_URL=http://localhost:8087   puerto de management (actuator); MGMT_URL= lo omite
#           SERVICE_ID=practical-challenge-service  servicio con el que se simula la identidad del Gateway
#           RUN_TUTOR=1   ademas corre scripts/probar-bot-tutor.sh (SOLO con proveedor "fake", nunca en prod)
#
# Bloques: [1] salud/actuator  [2] ruta publica  [3] anti-spoofing  [4] auth: las rutas privadas exigen
# identidad (401 problem+json)  [5] identidad de servicio via headers del Gateway  [6] las rutas de cada
# capacidad existen y responden sin 5xx.
# Sale con codigo distinto de cero si algun control falla.
set -u

BASE_URL="${BASE_URL:-http://localhost:8086}"
BASE_URL="${BASE_URL%/}"
MGMT_URL="${MGMT_URL-http://localhost:8087}"
SERVICE_ID="${SERVICE_ID:-practical-challenge-service}"
COHORT=00000000-0000-4000-8000-000000000001
CUERPO_TUTOR="{\"attempt_id\":\"$COHORT\",\"challenge_id\":\"$COHORT\",\"course_cohort_id\":\"$COHORT\",\"learner_id\":\"$COHORT\",\"message\":\"hola\",\"risk_level\":\"low\"}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fallos=0
ok()   { echo "OK    $1"; }
fail() { echo "FALLO $1"; fallos=$((fallos + 1)); }
skip() { echo "SKIP  $1"; }

# req <metodo> <url> [headers...]  -> deja $status, $ctype y el cuerpo en $TMP/body
req() {
  local m=$1 u=$2; shift 2
  local args=(-s -o "$TMP/body" -w '%{http_code} %{content_type}' --max-time 15 -X "$m" "$u")
  while [ $# -gt 0 ]; do
    case "$1" in
      --data-raw) args+=(--data-raw "$2"); shift 2 ;;
      *) args+=(-H "$1"); shift ;;
    esac
  done
  local res; res=$(curl "${args[@]}") || { status=000; ctype=""; return; }
  status=${res%% *}; ctype=${res#* }
}
esperar() {   # esperar <nombre> <status> [problem]
  if [ "$status" != "$2" ]; then fail "$1: se esperaba HTTP $2 y llego $status"
  elif [ "${3:-}" = problem ] && [[ "$ctype" != application/problem+json* ]]; then
    fail "$1: HTTP $2 pero content-type '$ctype' (se esperaba application/problem+json)"
  else ok "$1 -> HTTP $status"; fi
}
sin_5xx() {   # existe la ruta (no 404) y el servidor no explota (no 5xx)
  case "$status" in
    404) fail "$1: HTTP 404, la ruta no existe en este deploy" ;;
    5*|000) fail "$1: HTTP $status" ;;
    *) ok "$1 -> HTTP $status" ;;
  esac
}
SVC=("X-Principal-Type: service" "X-Service-Id: $SERVICE_ID" "X-Request-Id: smoke-deploy")

echo "Smoke de deploy: app=$BASE_URL mgmt=${MGMT_URL:-<omitido>}"
req GET "$BASE_URL/api/llm/public/ping"
[ "$status" = 000 ] && { echo "FALLO no se llega a $BASE_URL"; exit 2; }

echo "== [1] salud y actuator =="
if [ -n "$MGMT_URL" ]; then
  req GET "$MGMT_URL/actuator/health";  esperar "health" 200
  grep -q '"status":"UP"' "$TMP/body" && ok "health status=UP" || fail "health no esta UP: $(cat "$TMP/body")"
  req GET "$MGMT_URL/actuator/health/readiness"; esperar "readiness" 200
  req GET "$MGMT_URL/actuator/health/liveness";  esperar "liveness" 200
  req GET "$MGMT_URL/actuator/prometheus"; esperar "prometheus" 200
  grep -q 'jvm_memory' "$TMP/body" && ok "prometheus expone metricas" || fail "prometheus sin metricas"
else
  skip "actuator (MGMT_URL vacio)"
fi

echo "== [2] ruta publica =="
req GET "$BASE_URL/api/llm/public/ping"; esperar "public/ping sin token" 200

echo "== [3] anti-spoofing: el Gateway descarta la identidad que manda el cliente =="
if [ "${VIA_GATEWAY:-0}" = 1 ]; then
  req GET "$BASE_URL/api/llm/public/ping" "X-User-Id: 1" "X-User-Roles: ADMIN" "X-Service-Scopes: llm.golden-set.manage"
  esperar "ping con identidad spoofeada" 200
  if grep -q '"X-User-Roles"[^,}]*ADMIN' "$TMP/body"; then fail "el ping devolvio X-User-Roles=ADMIN: la identidad spoofeada llega a la app"
  else ok "la identidad spoofeada no se refleja"; fi
else
  skip "anti-spoofing: lo hace el Gateway, no el servicio (correr con VIA_GATEWAY=1 y BASE_URL del Gateway)"
fi

echo "== [4] las rutas privadas exigen identidad =="
for p in "whoami" "rubric-templates" "evaluation-presets" "rag/documents" "tutor/conversations" \
         "v1/courses/$COHORT/generation-requests" "jwks-status"; do
  req GET "$BASE_URL/api/llm/$p"
  esperar "GET /api/llm/$p sin identidad" 401 problem
done
req POST "$BASE_URL/api/llm/tutor/interactions" "Content-Type: application/json" "Idempotency-Key: $COHORT"
esperar "POST tutor/interactions sin identidad" 401 problem

echo "== [5] identidad de servicio (headers del Gateway) =="
req GET "$BASE_URL/api/llm/whoami" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"
esperar "whoami como servicio" 200
grep -q "$SERVICE_ID" "$TMP/body" && ok "whoami refleja el servicio" || fail "whoami no refleja $SERVICE_ID"
req GET "$BASE_URL/api/llm/internal" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"
esperar "internal sin scope de golden set" 403 problem
req POST "$BASE_URL/api/llm/tutor/interactions" "${SVC[@]}" "X-Service-Scopes: otro.scope" \
  "Content-Type: application/json" "Idempotency-Key: $COHORT"   --data-raw "$CUERPO_TUTOR"
esperar "tutor con scope incorrecto" 403 problem

echo "== [6] las capacidades responden (existen y no dan 5xx; 200/401/403/422 son validos) =="
req GET "$BASE_URL/api/llm/rubric-templates" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"; sin_5xx "rubricas: catalogo de plantillas"
req GET "$BASE_URL/api/llm/evaluation-presets" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"; sin_5xx "evaluador: presets"
req GET "$BASE_URL/api/llm/rag/documents" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"; sin_5xx "RAG: documentos"
req GET "$BASE_URL/api/llm/tutor/conversations" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"; sin_5xx "tutor: conversaciones"
req GET "$BASE_URL/api/llm/v1/courses/$COHORT/generation-requests" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"
if [ "$status" = 404 ]; then skip "generador: 404, apagado (llm.generator.jobs.enabled=false); EXIGIR_GENERADOR=1 lo vuelve obligatorio"; [ "${EXIGIR_GENERADOR:-0}" = 1 ] && fail "generador: apagado y se lo exigia"
else sin_5xx "generador: solicitudes"; fi
req GET "$BASE_URL/api/llm/jwks-status" "${SVC[@]}" "X-Service-Scopes: llm.tutor.interact"; sin_5xx "JWKS: estado"

if [ "${RUN_TUTOR:-0}" = 1 ]; then
  echo "== [7] tutor extremo a extremo con el bot (solo proveedor fake) =="
  BASE_URL="$BASE_URL" SERVICE_ID="$SERVICE_ID" bash "$(dirname "$0")/probar-bot-tutor.sh" || fallos=$((fallos + 1))
fi

echo
if [ "$fallos" -eq 0 ]; then echo "Smoke de deploy: OK"; else echo "Smoke de deploy: $fallos control(es) fallaron"; exit 1; fi
