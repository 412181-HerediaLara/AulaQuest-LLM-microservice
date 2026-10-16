#!/usr/bin/env bash
# Valida las reglas de alerta del RAG (HU #4008 · tarea 7618) con `promtool test rules`.
#
# Usa el `promtool` local si está en el PATH; si no, cae a la imagen de Prometheus
# vía Docker; si no hay ninguno de los dos, termina en 0 avisando que se omite,
# para no bloquear a quien no tiene las herramientas.
#
# `--skip-exit-code=N` cambia ese 0 por N, para que quien lo invoque (p. ej.
# RagAlertsPromtoolTest con 77) distinga "omitido" de "validado" sin leer la salida.
set -euo pipefail

SKIP_EXIT_CODE=0
case "${1:-}" in
  --skip-exit-code=*) SKIP_EXIT_CODE="${1#--skip-exit-code=}" ;;
  "") ;;
  *) echo "uso: $0 [--skip-exit-code=N]" >&2; exit 2 ;;
esac

ALERTS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../docs/05-operacion-y-despliegue/02-observabilidad/alertas" && pwd)"
TESTS_FILE="rag-alerts.tests.yml"

run_promtool() {
  if command -v promtool >/dev/null 2>&1; then
    (cd "$ALERTS_DIR" && promtool test rules "$TESTS_FILE")
    return 0
  fi
  if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
    # MSYS_NO_PATHCONV: en Git Bash (Windows) evita que `-w /work` se reescriba como
    # `C:/Program Files/Git/work`, que Docker rechaza. En Linux/macOS no tiene efecto.
    MSYS_NO_PATHCONV=1 docker run --rm --entrypoint promtool -v "$ALERTS_DIR":/work -w /work \
      prom/prometheus:latest test rules "$TESTS_FILE"
    return 0
  fi
  echo "SKIP: ni promtool ni Docker disponibles; no se validaron las reglas de alerta."
  return "$SKIP_EXIT_CODE"
}

run_promtool
