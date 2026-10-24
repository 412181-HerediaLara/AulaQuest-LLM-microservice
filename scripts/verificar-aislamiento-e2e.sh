#!/usr/bin/env bash
# Verifica que la suite E2E no esté contaminando el entorno compartido (T23).
#
# Revisa dos fuentes:
#   1. Los logs de llm-service: menciones/resoluciones con requestId que empiecen en "e2e-".
#   2. La base: filas recientes en agent_mentions y ai_call_log que provengan de tests.
#
# Uso:
#   scripts/verificar-aislamiento-e2e.sh [minutos] [--strict]
#
#   minutos   ventana hacia atrás (por defecto 60)
#   --strict  termina con código 1 si encuentra tráfico de prueba (para cron/CI)
#
# Variables:
#   (el consumo se aísla por request_id, no por curso)
#
# Requiere acceso al contenedor llm-service y a tpi-llm-postgres en el mismo host.
set -euo pipefail

VENTANA="${1:-60}"
STRICT="no"
if [[ "${2:-}" == "--strict" || "${1:-}" == "--strict" ]]; then
  STRICT="si"
  [[ "${1:-}" == "--strict" ]] && VENTANA=60
fi

if ! [[ "$VENTANA" =~ ^[0-9]+$ ]]; then
  echo "Uso: $0 [minutos] [--strict]" >&2
  exit 2
fi

fallos=0

echo "== 1. Logs de llm-service (últimos ${VENTANA} min) =="
menciones_log=$(docker logs --since "${VENTANA}m" llm-service 2>&1 \
  | grep -iE "e2e-|requestId=e2e" | grep -v "UNKNOWN_TOPIC" | wc -l || true)
if [[ "$menciones_log" -gt 0 ]]; then
  echo "  ✗ $menciones_log líneas con tráfico E2E en el log"
  docker logs --since "${VENTANA}m" llm-service 2>&1 \
    | grep -iE "e2e-|requestId=e2e" | tail -5 | sed 's/^/    /'
  fallos=$((fallos + 1))
else
  echo "  ✓ sin líneas de E2E"
fi

echo "== 2. Base llm (últimos ${VENTANA} min) =="
psql_query() {
  docker exec -e PGPASSWORD="${PGPASSWORD:-llm}" tpi-llm-postgres \
    psql -U llm -d llm -At -c "$1"
}

menciones_db=$(psql_query "
  select count(*) from llm.agent_mentions
  where request_id like 'e2e-%'
    and created_at > now() - interval '${VENTANA} minutes';" 2>/dev/null || echo "?")
echo "  agent_mentions con request_id e2e-*: ${menciones_db}"
if [[ "$menciones_db" != "0" && "$menciones_db" != "?" ]]; then
  fallos=$((fallos + 1))
fi

# El `request_id` viaja hasta `ai_call_log`, así que el consumo de pruebas se puede aislar
# exactamente por prefijo. No se infiere por curso: la suite usa cursos compartidos con
# alumnos reales y contarlos daría falsos positivos.
consumo=$(psql_query "
  select count(*) from llm.ai_call_log
  where occurred_at > now() - interval '${VENTANA} minutes'
    and request_id like 'e2e-%';" 2>/dev/null || echo "?")
echo "  llamadas a modelos con request_id e2e-*: ${consumo}"
if [[ "$consumo" != "0" && "$consumo" != "?" && "$consumo" != "" ]]; then
  fallos=$((fallos + 1))
  psql_query "
    select domain || ' · ' || model || ' · ' || count(*) || ' llamadas'
    from llm.ai_call_log
    where occurred_at > now() - interval '${VENTANA} minutes'
      and request_id like 'e2e-%'
    group by domain, model order by 1 limit 5;" 2>/dev/null | sed 's/^/    /' || true
fi

echo
if [[ "$fallos" -gt 0 ]]; then
  echo "RESULTADO: se detectó tráfico E2E en el entorno compartido (${fallos} comprobación/es)."
  [[ "$STRICT" == "si" ]] && exit 1
  exit 0
fi

echo "RESULTADO: entorno limpio, sin tráfico E2E en la ventana."
