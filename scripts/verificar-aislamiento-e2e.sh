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
#   --strict  falla de forma cerrada: sale con 1 si encuentra tráfico de prueba y con 3
#             si no pudo consultar alguna fuente (para cron/CI)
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
no_verificable=0

echo "== 1. Logs de llm-service (últimos ${VENTANA} min) =="
if logs=$(docker logs --since "${VENTANA}m" llm-service 2>&1); then
  menciones_log=$(printf '%s\n' "$logs" | grep -icE "e2e-|requestId=e2e" || true)
  if [[ "$menciones_log" -gt 0 ]]; then
    echo "  ✗ $menciones_log líneas con tráfico E2E en el log"
    printf '%s\n' "$logs" | grep -iE "e2e-|requestId=e2e" | tail -5 | sed 's/^/    /' || true
    fallos=$((fallos + 1))
  else
    echo "  ✓ sin líneas de E2E"
  fi
else
  echo "  ? no se pudieron leer los logs de llm-service"
  no_verificable=$((no_verificable + 1))
fi

echo "== 2. Base llm (últimos ${VENTANA} min) =="
psql_query() {
  docker exec -e PGPASSWORD="${PGPASSWORD:-llm}" tpi-llm-postgres \
    psql -U llm -d llm -At -v ON_ERROR_STOP=1 -c "$1"
}

if menciones_db=$(psql_query "
  select count(*) from llm.agent_mentions
  where request_id like 'e2e-%'
    and created_at > now() - interval '${VENTANA} minutes';"); then
  echo "  agent_mentions con request_id e2e-*: ${menciones_db}"
  if [[ "$menciones_db" != "0" ]]; then
    fallos=$((fallos + 1))
  fi
else
  echo "  agent_mentions con request_id e2e-*: no disponible"
  no_verificable=$((no_verificable + 1))
fi

# El `request_id` viaja hasta `ai_call_log`, así que el consumo de pruebas se puede aislar
# exactamente por prefijo. No se infiere por curso: la suite usa cursos compartidos con
# alumnos reales y contarlos daría falsos positivos.
if consumo=$(psql_query "
  select count(*) from llm.ai_call_log
  where occurred_at > now() - interval '${VENTANA} minutes'
    and request_id like 'e2e-%';"); then
  echo "  llamadas a modelos con request_id e2e-*: ${consumo}"
  if [[ "$consumo" != "0" && "$consumo" != "" ]]; then
    fallos=$((fallos + 1))
    if detalle=$(psql_query "
      select domain || ' · ' || model || ' · ' || count(*) || ' llamadas'
      from llm.ai_call_log
      where occurred_at > now() - interval '${VENTANA} minutes'
        and request_id like 'e2e-%'
      group by domain, model order by 1 limit 5;"); then
      printf '%s\n' "$detalle" | sed 's/^/    /'
    else
      echo "    ? no se pudo obtener el desglose"
    fi
  fi
else
  echo "  llamadas a modelos con request_id e2e-*: no disponible"
  no_verificable=$((no_verificable + 1))
fi

echo
if [[ "$fallos" -gt 0 ]]; then
  echo "RESULTADO: se detectó tráfico E2E en el entorno compartido (${fallos} comprobación/es)."
  if [[ "$no_verificable" -gt 0 ]]; then
    echo "  Además, ${no_verificable} fuente(s) no se pudieron consultar: el resultado no está completo."
  fi
  if [[ "$STRICT" == "si" ]]; then
    exit 1
  fi
  exit 0
fi

if [[ "$no_verificable" -gt 0 ]]; then
  echo "RESULTADO: verificación no disponible (${no_verificable} fuente/s inaccesible/s); el entorno NO se puede declarar limpio."
  if [[ "$STRICT" == "si" ]]; then
    exit 3
  fi
  exit 0
fi

echo "RESULTADO: entorno limpio, sin tráfico E2E en la ventana."
