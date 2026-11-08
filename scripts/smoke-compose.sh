#!/usr/bin/env bash
set -euo pipefail

project_name="llm-s1-smoke"
mode="${1:-}"

# compose.yaml fija container_name y nombra las redes: sin este override el smoke choca con cualquier
# contenedor/red de otro proyecto (p. ej. `llm-service`) y exige que exista la red externa `tpi-platform`.
# Todo lo que crea el smoke lleva el prefijo del proyecto y se borra al salir.
override="$(mktemp)"
cat > "$override" <<EOF
services:
  llm-service:
    container_name: ${project_name}-app
networks:
  default:
    name: ${project_name}-net
  tpi-platform:
    name: ${project_name}-platform
    external: false
EOF

# La clave AES de credenciales es obligatoria (compose.yaml); si no viene del entorno o de .env, se genera una descartable.
export LLM_CREDENTIALS_MASTER_KEY="${LLM_CREDENTIALS_MASTER_KEY:-$(openssl rand -base64 32)}"
# V215 y los seeds de dev exigen organización; el smoke descarta su base, así que usa una efímera.
export EXISTING_DATA_ORGANIZATION_ID="${EXISTING_DATA_ORGANIZATION_ID:-$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)}"
export DEV_ORGANIZATION_ID="${DEV_ORGANIZATION_ID:-$EXISTING_DATA_ORGANIZATION_ID}"
# Garage acepta secretos RPC de 32 bytes hexadecimales. El smoke descarta sus volúmenes al salir, así
# que genera valores efímeros sin requerir un .env de laboratorio.
export GARAGE_RPC_SECRET="${GARAGE_RPC_SECRET:-$(openssl rand -hex 32)}"
export GARAGE_DEFAULT_ACCESS_KEY="${GARAGE_DEFAULT_ACCESS_KEY:-smoke-$(openssl rand -hex 12)}"
export GARAGE_DEFAULT_SECRET_KEY="${GARAGE_DEFAULT_SECRET_KEY:-$(openssl rand -hex 32)}"

dc() { docker compose -p "$project_name" -f compose.yaml -f "$override" "$@"; }

cleanup() { dc down --volumes --remove-orphans; rm -f "$override"; }
trap cleanup EXIT

if [[ "$mode" == "--cold" ]]; then
  echo "[T7] Modo --cold: eliminando imágenes/volúmenes previos de '$project_name' antes de medir."
  dc down --rmi all --volumes --remove-orphans || true
fi

mvn -q -DskipTests package

start_ts=$(date +%s)
# El storage de laboratorio es Garage y expone su estado mediante healthcheck; se espera
# la salud de la app a mano.
dc up --build -d
for _ in $(seq 1 60); do
  [[ "$(docker inspect -f '{{.State.Health.Status}}' "${project_name}-app" 2>/dev/null)" == "healthy" ]] && break
  sleep 5
done
end_ts=$(date +%s)
elapsed=$((end_ts - start_ts))

dc exec -T llm-service wget -qO- http://localhost:8087/actuator/health | grep -q '"status":"UP"'
dc exec -T llm-service wget -qO- http://localhost:8087/actuator/health/readiness | grep -q '"status":"UP"'
dc exec -T llm-service wget -qO- http://localhost:8086/api/llm/public/ping >/dev/null
# Una ruta privada sin identidad tiene que dar 401 (si da 404 o 5xx, la app no monto la API o la seguridad).
dc exec -T llm-service wget -S -qO- http://localhost:8086/api/llm/whoami 2>&1 | grep -q 'HTTP/1.1 401'
echo "Docker Compose S1 smoke test: OK"
if [[ "$mode" == "--cold" ]]; then
  echo "[T7] Tiempo de arranque en frío (docker compose up --build + healthy): ${elapsed}s"
else
  echo "[T7] Tiempo de arranque (docker compose up --build + healthy): ${elapsed}s (usar --cold para medir en frío)"
fi
