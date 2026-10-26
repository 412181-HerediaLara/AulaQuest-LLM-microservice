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

# Git Bash (MSYS), MSYS2 y Cygwin reescriben los argumentos que parecen rutas POSIX
# al invocar un binario nativo: un `-w /work` termina como `C:/Program Files/Git/work`
# y Docker lo rechaza (exit 125). Para no depender de ese comportamiento, se desactiva
# la conversión y se evita el argumento problemático: no se usa `-w` y se pasa la ruta
# absoluta del contenedor. Como con la conversión apagada el origen `/c/...` no lo
# entiende Docker Desktop, se normaliza con `cygpath`. En Linux/macOS nada de esto cambia.
volume_source() {
  case "$(uname -s 2>/dev/null)" in
    MINGW* | MSYS* | CYGWIN*) cygpath -w "$1" ;;
    *) printf '%s' "$1" ;;
  esac
}

run_promtool() {
  if command -v promtool >/dev/null 2>&1; then
    (cd "$ALERTS_DIR" && promtool test rules "$TESTS_FILE")
    return 0
  fi
  if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
    export MSYS_NO_PATHCONV=1
    export MSYS2_ARG_CONV_EXCL='*'
    docker run --rm --entrypoint promtool -v "$(volume_source "$ALERTS_DIR")":/work \
      prom/prometheus:latest test rules "/work/$TESTS_FILE"
    return 0
  fi
  echo "SKIP: ni promtool ni Docker disponibles; no se validaron las reglas de alerta."
  return "$SKIP_EXIT_CODE"
}

run_promtool
