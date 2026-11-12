#!/usr/bin/env bash
# Carga las rutas de pantalla de las guías del Centro de ayuda (PUT /help/routes/{audience}).
# Los números son los del manual ACTIVO: si se reordena un capítulo, revisar el JSON antes de cargar.
# Uso: BASE_URL=https://gateway TOKEN=<jwt plataforma> scripts/cargar-rutas-ayuda.sh ADMIN [archivo.json]
set -euo pipefail

audience="${1:?uso: $0 <AUDIENCIA> [archivo.json]}"
file="${2:-$(dirname "$0")/help-routes/$(echo "$audience" | tr '[:upper:]' '[:lower:]').json}"
: "${BASE_URL:?definir BASE_URL (API Gateway)}"
: "${MANUAL_VERSION:?definir la version del manual para la que se preparo el JSON}"
: "${TOKEN:?definir TOKEN (permiso llm.help-manual.write)}"
[ -f "$file" ] || { echo "No existe $file" >&2; exit 1; }

curl --fail-with-body -sS -X PUT "$BASE_URL/api/llm/v1/help/routes/$audience?manual_version=$MANUAL_VERSION" \
  -H "Authorization: Bearer $TOKEN" \
  -H "X-Request-Id: $(cat /proc/sys/kernel/random/uuid)" \
  -H 'Content-Type: application/json' \
  --data-binary "@$file"
echo
