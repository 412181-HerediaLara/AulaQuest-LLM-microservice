#!/usr/bin/env bash
# Smoke de contrato por el camino REAL: fake-gateway -> llm-service (+ platform-fixtures).
#
# Login real (POST /lab/login) para las personas fixture, bearer M2M real para los clientes
# de servicio, y un endpoint por clase de autorización (docente/humano, admin, servicio).
# Solo curl + grep/sed. No imprime tokens ni cookies: los guarda en un directorio temporal que
# se borra al salir.
#
# Uso:
#   GATEWAY=http://127.0.0.1:18080 scripts/smoke-gateway-contract.sh
#   FAKE_GATEWAY_HOST_PORT=18080 scripts/smoke-gateway-contract.sh   (GATEWAY por defecto)
#
# Sale con 1 si algún caso falla. Ver labs/README.md (sección "Smoke de contrato").
set -uo pipefail

GATEWAY="${GATEWAY:-http://127.0.0.1:${FAKE_GATEWAY_HOST_PORT:-8080}}"

# Cohorte 2026-1 de Programación I, sembrada en labs/infra/platform-fixtures V2__seed_fixtures.sql.
# El profesor (PROFESSOR) y el de solo lectura (PROFESSOR_READ_ONLY) son miembros de ella.
COHORT_ID="00000000-0000-4000-8000-000000000201"
# Alumno de referencia para los endpoints de servicio (no hace falta que exista como fixture:
# el principal de servicio solo valida su scope y el sujeto consultado).
LEARNER_ID="00000000-0000-4000-8000-0000000000a1"
# Intento inexistente: la nota de un intento ajeno/inexistente responde 404 de dominio.
ATTEMPT_ID="00000000-0000-4000-8000-0000000000e1"
# Plantilla inexistente: el alta de rúbrica con un cuerpo válido llega al dominio y responde 4xx.
TEMPLATE_ID="00000000-0000-4000-8000-0000000000f1"

# Credenciales FIXTURE de laboratorio (labs/infra/platform-fixtures application.yml). No son secretos reales.
# practical-challenge-service: clase C del tutor (scope llm.tutor.interact). NO tiene scope de nota.
PCS_CLIENT_ID="practical-challenge-service"
PCS_CLIENT_SECRET="fixture-practical-challenge-service-secret"
# practice-service: único servicio confiable para la nota (llm.evaluation.read) y el chat RAG
# del alumno (llm.rag.query).
PRS_CLIENT_ID="practice-service"
PRS_CLIENT_SECRET="fixture-practice-service-secret"

WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/smoke-gateway-contract.XXXXXX")"
trap 'rm -rf "$WORK_DIR"' EXIT

if ! command -v uuidgen >/dev/null 2>&1; then
  printf '✗ falta uuidgen, necesario para generar claves de idempotencia\n' >&2
  exit 1
fi

new_uuid() {
  local value
  value="$(uuidgen)" || return 1
  [[ -n "$value" ]] || return 1
  printf '%s' "$value" | tr 'A-Z' 'a-z'
}

# Sufijo por corrida para distinguir datos temporales. Las escrituras usan referencias inexistentes
# o payloads inválidos después de pasar autorización, así que no persisten recursos.
RUN_TS="$(date +%s)"

pass=0
fail=0

# Devuelve el código HTTP de una petición; "000" si no hubo respuesta.
http_code() {
  local code
  code="$(curl -s -o /dev/null -w '%{http_code}' "$@" 2>/dev/null)"
  printf '%s' "${code:-000}"
}

# check NOMBRE REGEX_ESPERADO CODIGO_OBTENIDO
check() {
  local name="$1" expect="$2" got="$3"
  if [[ "$got" =~ $expect ]]; then
    printf '✓ %s (HTTP %s)\n' "$name" "$got"
    pass=$((pass + 1))
  else
    printf '✗ %s (esperaba %s, llegó %s)\n' "$name" "$expect" "$got"
    fail=$((fail + 1))
  fi
}

# Login real de una persona fixture: guarda la cookie fu_at en un jar temporal.
login() {
  local persona="$1"
  local code
  code="$(http_code -c "$WORK_DIR/$persona.jar" -H 'Content-Type: application/json' \
    -d "{\"personaId\":\"$persona\"}" "$GATEWAY/lab/login")"
  check "login $persona" '^200$' "$code"
}

# Bearer M2M real (client_credentials). El header queda en un archivo temporal, fuera de argv.
# Quinto argumento opcional: rótulo del archivo, para emitir varios tokens del mismo cliente
# con scopes distintos sin que uno pise al otro.
bearer() {
  local client="$1" secret="$2" scope="$3" audience="$4" label="${5:-$1}"
  local body token
  body="$(curl -s -X POST "$GATEWAY/api/users/public/auth/token" \
    -H 'Content-Type: application/json' \
    -d "{\"client_id\":\"$client\",\"client_secret\":\"$secret\",\"grant_type\":\"client_credentials\",\"scope\":\"$scope\",\"audience\":\"$audience\"}")"
  token="$(printf '%s' "$body" | sed -n 's/.*"access_token" *: *"\([^"]*\)".*/\1/p')"
  if [[ -z "$token" ]]; then
    return 1
  fi
  printf 'Authorization: Bearer %s\n' "$token" > "$WORK_DIR/$label.hdr"
}

# Logins reales de las cuatro personas fixture.
login admin-plataforma
login profesor
login gestor-academico
login profesor-solo-lectura

# Precondición: el profesor ve sus cohortes por el camino del gateway.
check "profesor lista sus cohortes (/api/course/course-cohorts/me)" '^2[0-9]{2}$' \
  "$(http_code -b "$WORK_DIR/profesor.jar" "$GATEWAY/api/course/course-cohorts/me")"

# --- Clase docente/humano: GET de golden sets de la cohorte sembrada --------------------------
GOLDEN_SETS="$GATEWAY/api/llm/courses/$COHORT_ID/golden-sets"

check "docente (profesor) lee golden sets del curso => 2xx" '^2[0-9]{2}$' \
  "$(http_code -b "$WORK_DIR/profesor.jar" "$GOLDEN_SETS")"

# Mutación con solo lectura: el guard debe cortar antes de crear nada (403).
# El nombre es único por corrida: un nombre fijo daría 422 de duplicado en la segunda y pondría
# en rojo algo que no es de autorización.
GOLDEN_NAME="smoke-w9-$RUN_TS"
GOLDEN_BODY="{\"name\":\"$GOLDEN_NAME\"}"
check "docente solo lectura MUTA golden sets => 403" '^403$' \
  "$(http_code -b "$WORK_DIR/profesor-solo-lectura.jar" -X POST \
    -H 'Content-Type: application/json' -d "$GOLDEN_BODY" "$GOLDEN_SETS")"

check "docente solo lectura lee golden sets => 2xx" '^2[0-9]{2}$' \
  "$(http_code -b "$WORK_DIR/profesor-solo-lectura.jar" "$GOLDEN_SETS")"

check "docente sin credencial => 401" '^401$' "$(http_code "$GOLDEN_SETS")"

# --- Lista de desafíos de la cohorte: LLM la pide a Desafíos (fixtures) por M2M ---------------
CHALLENGES="$GATEWAY/api/llm/courses/$COHORT_ID/challenges"

check "docente (profesor) lista los desafíos del curso => 2xx" '^2[0-9]{2}$' \
  "$(http_code -b "$WORK_DIR/profesor.jar" "$CHALLENGES")"

CHALLENGES_BODY="$(curl -s -b "$WORK_DIR/profesor.jar" "$CHALLENGES" 2>/dev/null)"
# Los 5 desafíos de los fixtures, sin filtrar: incluye un borrador y uno archivado.
check "la lista trae todos los estados (PUBLISHED, DRAFT y ARCHIVED)" '^3$' \
  "$(for st in PUBLISHED DRAFT ARCHIVED; do printf '%s' "$CHALLENGES_BODY" | grep -c "\"status\":\"$st\""; done | grep -c '^[1-9]')"

check "docente solo lectura lista los desafíos => 2xx" '^2[0-9]{2}$' \
  "$(http_code -b "$WORK_DIR/profesor-solo-lectura.jar" "$CHALLENGES")"

check "lista de desafíos sin credencial => 401" '^401$' "$(http_code "$CHALLENGES")"

# --- Escritura por familia (F19): solo lectura => 403; profesor => no 403 --------------------
# Dominio aceptado en los casos de escritura: 2xx o 4xx de negocio. 401/403 serían rechazo de
# autorización (para el profesor) y 5xx sería defecto de dominio: ninguno entra en este patrón.
WRITE_DOMAIN_OK='^(2[0-9]{2}|400|404|409|422)$'

# Rúbricas del curso (RubricController#create). @Valid corre ANTES de la autorización, así que el
# cuerpo tiene que ser válido (template_version_id + name) para que el 403 venga del guard.
RUBRIC_URL="$GATEWAY/api/llm/courses/$COHORT_ID/rubrics"
RUBRIC_BODY="{\"template_version_id\":\"$TEMPLATE_ID\",\"name\":\"smoke-w9-rubrica-$RUN_TS\"}"

check "rúbrica: docente solo lectura => 403" '^403$' \
  "$(http_code -b "$WORK_DIR/profesor-solo-lectura.jar" -X POST \
    -H 'Content-Type: application/json' -d "$RUBRIC_BODY" "$RUBRIC_URL")"

check "rúbrica: profesor => no 401/403 (4xx de dominio aceptable)" "$WRITE_DOMAIN_OK" \
  "$(http_code -b "$WORK_DIR/profesor.jar" -X POST \
    -H 'Content-Type: application/json' -d "$RUBRIC_BODY" "$RUBRIC_URL")"

# Borrador de calibración (CalibrationDraftController#create). @Valid exige baseline (@NotBlank)
# y requireMutationHeaders exige Idempotency-Key + X-Request-Id: se mandan los tres.
DRAFT_URL="$GATEWAY/api/llm/courses/$COHORT_ID/calibration-drafts"
# La validación de baseline ocurre después del guard de autorización; este valor inválido no es un
# objeto JSON, por lo que la llamada autorizada no persiste un borrador.
DRAFT_BODY='{"baseline":"not-json"}'

check "borrador de calibración: docente solo lectura => 403" '^403$' \
  "$(http_code -b "$WORK_DIR/profesor-solo-lectura.jar" -X POST \
    -H 'Content-Type: application/json' -H "Idempotency-Key: $(new_uuid)" \
    -H "X-Request-Id: smoke-w9-$RUN_TS-ro" -d "$DRAFT_BODY" "$DRAFT_URL")"

check "borrador de calibración: profesor => no 401/403 (4xx/2xx de dominio aceptable)" "$WRITE_DOMAIN_OK" \
  "$(http_code -b "$WORK_DIR/profesor.jar" -X POST \
    -H 'Content-Type: application/json' -H "Idempotency-Key: $(new_uuid)" \
    -H "X-Request-Id: smoke-w9-$RUN_TS-prof" -d "$DRAFT_BODY" "$DRAFT_URL")"

# Shadow run (ShadowRunController#create). Sin @Valid: el 403 de autorización llega primero y el
# cuerpo vacío basta; el profesor recibe el rechazo de dominio por la falta de rúbrica candidata.
SHADOW_URL="$GATEWAY/api/llm/courses/$COHORT_ID/shadow-runs"

check "shadow run: docente solo lectura => 403" '^403$' \
  "$(http_code -b "$WORK_DIR/profesor-solo-lectura.jar" -X POST \
    -H 'Content-Type: application/json' -H "Idempotency-Key: $(new_uuid)" \
    -d '{}' "$SHADOW_URL")"

check "shadow run: profesor => no 401/403 (4xx/2xx de dominio aceptable)" "$WRITE_DOMAIN_OK" \
  "$(http_code -b "$WORK_DIR/profesor.jar" -X POST \
    -H 'Content-Type: application/json' -H "Idempotency-Key: $(new_uuid)" \
    -d '{}' "$SHADOW_URL")"

# --- Clase admin: lectura de administración ----------------------------------------------------
ADMIN_USAGE="$GATEWAY/api/llm/admin/gateway/usage"

check "admin lee /admin/gateway/usage con cookie admin => 2xx" '^2[0-9]{2}$' \
  "$(http_code -b "$WORK_DIR/admin-plataforma.jar" "$ADMIN_USAGE")"

check "admin endpoint con cookie de profesor => 403" '^403$' \
  "$(http_code -b "$WORK_DIR/profesor.jar" "$ADMIN_USAGE")"

check "admin endpoint sin credencial => 401" '^401$' "$(http_code "$ADMIN_USAGE")"

# --- Clase C: servicio (bearer M2M) -----------------------------------------------------------
# Tutor: bearer de practical-challenge-service (llm.tutor.interact).
if bearer "$PCS_CLIENT_ID" "$PCS_CLIENT_SECRET" "llm.tutor.interact" "llm-service"; then
  pcs_token="ok"
else
  pcs_token="sin token"
fi
check "emite bearer M2M $PCS_CLIENT_ID (llm.tutor.interact)" '^ok$' "$pcs_token"

# Nota del intento y chat RAG: bearer de practice-service. La nota exige llm.evaluation.read y el
# chat RAG exige llm.rag.query; se emite un token por scope para que cada caso pruebe el suyo.
if bearer "$PRS_CLIENT_ID" "$PRS_CLIENT_SECRET" "llm.evaluation.read" "llm-service" "practice-nota"; then
  prs_nota_token="ok"
else
  prs_nota_token="sin token"
fi
check "emite bearer M2M $PRS_CLIENT_ID (llm.evaluation.read)" '^ok$' "$prs_nota_token"

if bearer "$PRS_CLIENT_ID" "$PRS_CLIENT_SECRET" "llm.rag.query" "llm-service" "practice-rag"; then
  prs_rag_token="ok"
else
  prs_rag_token="sin token"
fi
check "emite bearer M2M $PRS_CLIENT_ID (llm.rag.query)" '^ok$' "$prs_rag_token"

# Cuerpo y claves de idempotencia armados antes: anidar $(...) con comillas escapadas dentro de
# los argumentos de curl partía el JSON (el servidor recibía solo "titulo").
# Null learnerId makes the controller reject after accepting the service scope, before creating a
# conversation, so repeated smoke runs leave no learner data behind.
TUTOR_BODY="{\"course_cohort_id\":\"$COHORT_ID\",\"learner_id\":null,\"titulo\":\"smoke w9\"}"
TUTOR_KEY_SERVICE="$(new_uuid)"
TUTOR_KEY_USER="$(new_uuid)"

# RAG del alumno: el cuerpo usa las claves snake_case del contrato (course_cohort_id, learner_id).
RAG_BODY="{\"course_cohort_id\":\"$COHORT_ID\",\"learner_id\":\"$LEARNER_ID\",\"pregunta\":\"smoke w9\"}"
RAG_URL="$GATEWAY/api/llm/rag/chat"
RAG_KEY_SERVICE="$(new_uuid)"
RAG_KEY_USER="$(new_uuid)"

if [[ "$pcs_token" == "ok" ]]; then
  # Dominio aceptado: 2xx o 4xx de negocio. 401/403 serían rechazo de identidad.
  DOMAIN_OK='^(2[0-9]{2}|400|404|409|422)$'
  check "tutor crea conversación con bearer de servicio => no 401/403" "$DOMAIN_OK" \
    "$(http_code -H @"$WORK_DIR/$PCS_CLIENT_ID.hdr" -H "Idempotency-Key: $TUTOR_KEY_SERVICE" \
      -H 'Content-Type: application/json' -d "$TUTOR_BODY" \
      -X POST "$GATEWAY/api/llm/tutor/conversations")"
else
  check "tutor crea conversación con bearer de servicio (sin token, no se ejecuta)" '^ok$' "sin token"
fi

check "tutor con cookie de usuario => 401/403" '^(401|403)$' \
  "$(http_code -b "$WORK_DIR/profesor.jar" -H 'Content-Type: application/json' \
    -H "Idempotency-Key: $TUTOR_KEY_USER" -d "$TUTOR_BODY" \
    -X POST "$GATEWAY/api/llm/tutor/conversations")"

# --- Nota del intento (EvaluationReadAuthorization) -------------------------------------------
NOTA_URL="$GATEWAY/api/llm/attempts/$ATTEMPT_ID/evaluation"

if [[ "$prs_nota_token" == "ok" ]]; then
  DOMAIN_OK='^(2[0-9]{2}|400|404|409|422)$'
  check "nota del intento con bearer practice-service + learner_id => no 401/403 (404 de dominio aceptable)" "$DOMAIN_OK" \
    "$(http_code -H @"$WORK_DIR/practice-nota.hdr" "$NOTA_URL?learner_id=$LEARNER_ID")"

  check "nota del intento con bearer practice-service sin learner_id => 400" '^400$' \
    "$(http_code -H @"$WORK_DIR/practice-nota.hdr" "$NOTA_URL")"
else
  check "nota del intento con bearer practice-service (sin token, no se ejecuta)" '^ok$' "sin token"
fi

if [[ "$pcs_token" == "ok" ]]; then
  check "nota del intento con bearer de practical-challenge-service (sin scope de nota) => 401/403" '^(401|403)$' \
    "$(http_code -H @"$WORK_DIR/$PCS_CLIENT_ID.hdr" "$NOTA_URL?learner_id=$LEARNER_ID")"
fi

check "nota del intento con cookie de usuario => 401/403" '^(401|403)$' \
  "$(http_code -b "$WORK_DIR/profesor.jar" "$NOTA_URL?learner_id=$LEARNER_ID")"

check "nota del intento sin credencial => 401" '^401$' \
  "$(http_code "$NOTA_URL?learner_id=$LEARNER_ID")"

# --- Chat RAG del alumno (RagGatewayAuthorization#requireLearner) -----------------------------
if [[ "$prs_rag_token" == "ok" ]]; then
  # Solo respuestas 2xx o errores de negocio conocidos: todo 5xx deja el smoke en rojo.
  check "chat RAG con bearer practice-service (llm.rag.query) => respuesta de dominio" \
    "$WRITE_DOMAIN_OK" \
    "$(http_code -H @"$WORK_DIR/practice-rag.hdr" -H "Idempotency-Key: $RAG_KEY_SERVICE" \
      -H 'Content-Type: application/json' -d "$RAG_BODY" -X POST "$RAG_URL")"
else
  check "chat RAG con bearer practice-service (sin token, no se ejecuta)" '^ok$' "sin token"
fi

check "chat RAG con cookie de usuario => 401/403" '^(401|403)$' \
  "$(http_code -b "$WORK_DIR/profesor.jar" -H 'Content-Type: application/json' \
    -H "Idempotency-Key: $RAG_KEY_USER" -d "$RAG_BODY" -X POST "$RAG_URL")"

echo "---"
echo "smoke-gateway-contract: $pass ✓ / $fail ✗ (gateway: $GATEWAY)"
[[ "$fail" -eq 0 ]]
