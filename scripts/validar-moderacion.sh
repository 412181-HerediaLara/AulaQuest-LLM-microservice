#!/usr/bin/env bash
# EP-08 / H07-04 — validates the moderator end to end through the lab gateway, like the /moderacion console does.
# Needs the demo stack up:   scripts/up.sh moderacion -- -d
# Usage:                     scripts/validar-moderacion.sh        (GATEWAY=http://host:port to point elsewhere)
# Only curl + grep: no jq. Exits 1 if any check fails.
set -uo pipefail
# -e omitido a propósito: el script sigue para mostrar todos los fallos juntos.

GATEWAY="${GATEWAY:-http://localhost:8080}"
API="$GATEWAY/api/llm/moderation"
failures=0
run="val-$(date +%s)"
body="$(mktemp)"
# Al salir, también con Ctrl-C a mitad del caso 7, deja a los proveedores arriba y borra el temporal.
trap 'rm -f "$body"; outage false >/dev/null 2>&1' EXIT

ok()   { echo "  ✓ $1"; }
fail() { echo "  ✗ $1"; failures=$((failures + 1)); }
check() { if grep -q -- "$2" <<<"$3"; then ok "$1"; else fail "$1 (esperaba $2, llegó: $3)"; fi; }

decide() { # key, candidate, context -1 (optional)
  local context=""
  [[ -n "${3:-}" ]] && context=", \"context\": [ { \"position\": -1, \"sender_id\": \"a1\", \"text\": \"$3\" } ]"
  # From a file: on Windows, curl gets command-line arguments in the ANSI code page and breaks the UTF-8 accents.
  printf '{ "idempotency_key": "%s", "course_cohort_id": "cohorte-validacion", "sender_id": "alumno-1", "candidate": "%s"%s }' "$1" "$2" "$context" > "$body"
  curl -sS -X POST "$API/v1/decisions" -H 'Content-Type: application/json' --data-binary @"$body"
}
outage() { # enabled, provider (optional = all)
  local target=""
  [[ -n "${2:-}" ]] && target=", \"provider\": \"$2\""
  curl -sS -X PUT "$API/demo/outage" -H 'Content-Type: application/json' --data-binary "{ \"enabled\": $1$target }" >/dev/null
}
state() { curl -sS "$API/demo/state"; }
total_calls() { state | grep -o '"calls":[0-9]*' | cut -d: -f2 | awk '{ s += $1 } END { print s + 0 }'; }

echo "Moderador vía $GATEWAY"
if ! state | grep -q '"providers"'; then
  echo "  ✗ El gateway no responde /demo/state. ¿Levantaste 'scripts/up.sh moderacion'?"
  exit 1
fi
outage false

echo "Caso 2 · boludo amistoso"
check "ALLOW" '"decision":"ALLOW"' "$(decide "$run-2" "che boludo, ¡aprobé!" "¿cómo te fue?")"

echo "Caso 3 · insulto con contexto (Esc. 1)"
r3="$(decide "$run-3" "sos un pelotudo" "dejá de molestar")"
check "BLOCK" '"decision":"BLOCK"' "$r3"
check "severidad MEDIUM" '"severity":"MEDIUM"' "$r3"
check "categoría informada" '"category":"[A-Z_]*"' "$r3"
check "proveedor informado" '"classifier_used":"\(omni-moderation\|llama-guard\)"' "$r3"
check "latencia informada" '"latency_ms":[0-9]' "$r3"

echo "Caso 4 · amenaza velada"
check "BLOCK HIGH" '"severity":"HIGH"' "$(decide "$run-4" "sé dónde vivís, cuidate a la salida")"

echo "Caso 5 · reintento con la misma clave del caso 3"
before="$(total_calls)"
check "mismo veredicto" '"severity":"MEDIUM"' "$(decide "$run-3" "sos un pelotudo" "dejá de molestar")"
after="$(total_calls)"
if [[ "$before" == "$after" ]]; then ok "no llamó a ningún proveedor ($after llamadas)"; else fail "llamó al proveedor ($before → $after)"; fi

echo "Caso 6 · omni caído"
outage true omni-moderation
check "responde Llama Guard" '"classifier_used":"llama-guard"' "$(decide "$run-6" "sos un pelotudo" "dejá de molestar")"
outage false

echo "Caso 7 · todos caídos y recuperación (Esc. 2)"
outage true
# Insulto suelto, sin destinatario: el respaldo sin IA (MOD-H14) no lo da por claro y queda PENDING.
check "PENDING" '"decision":"PENDING"' "$(decide "$run-7" "dejá de molestar, pelotudo" "otra vez con lo mismo")"
check "encolado" '"queue_pending":[1-9]' "$(state)"
outage false
resolved=""
for _ in $(seq 1 30); do
  history="$(curl -sS "$API/demo/decisions?limit=100")"
  if grep -q "\"idempotency_key\":\"$run-7\",\"decision\":\"BLOCK\",\"severity\":\"MEDIUM\"" <<<"$history"; then resolved=yes; break; fi
  sleep 2
done
if [[ -n "$resolved" ]]; then ok "la cola lo resolvió: PENDING → BLOCK MEDIUM"; else fail "no se resolvió en 60 s"; fi
check "el historial conserva el PENDING" "\"idempotency_key\":\"$run-7\",\"decision\":\"PENDING\"" "$history"
if grep -q "pelotudo\|molestar" <<<"$history"; then fail "el historial muestra texto de alumnos (CA5)"; else ok "historial sin texto de alumnos (CA5)"; fi

echo "Caso 8 · todos caídos: el respaldo sin IA bloquea lo claro (MOD-H14)"
outage true
r8="$(decide "$run-8" "sos un pelotudo" "dejá de molestar")"
check "BLOCK MEDIUM" '"severity":"MEDIUM"' "$r8"
check "lo decidió el respaldo" '"classifier_used":"deterministic"' "$r8"
check "amenaza: BLOCK HIGH" '"severity":"HIGH"' "$(decide "$run-8b" "te voy a matar")"
outage false

echo
if (( failures == 0 )); then echo "OK: moderador validado de punta a punta."; else echo "FALLARON $failures chequeos."; exit 1; fi
