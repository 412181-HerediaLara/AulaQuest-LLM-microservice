# 2026-09-28 · Demo local del tutor

## Decisión anterior

No había forma visual de mostrar el tutor de Tema 05. El README y el laboratorio mencionan
`llm-workbench/` y `compose.workbench.yaml`, pero no existen en este repo (quedaron en el repo
anterior), y ese workbench nunca tuvo pantalla para `POST /api/llm/tutor/interactions`. Además, el
gateway-mock del lab (`lab/gateway/nginx.conf`) firma todo como `admin-service`, así que el tutor
respondía 401 desde el navegador. Lo único disponible era `scripts/probar-bot-tutor.sh` (OK/FALLO).

## Motivo

Hacía falta presentar el tutor completo: cómo funciona, sus niveles de seguridad, qué anda y qué
falta, levantándolo local con un solo comando.

## Regla vigente

- Nuevo perfil `tutor-demo` en `scripts/up.sh` → `compose.tutor-demo.yaml`: un nginx en el puerto
  8090 que sirve `lab/tutor-demo/index.html` y reenvía `/api/llm/**` a `llm-service:8086`
  sobrescribiendo siempre la identidad (`lab/tutor-demo/default.conf.template`). Cada identidad es
  un prefijo de ruta; el navegador nunca manda headers de identidad.
- La página tiene 19 escenarios con ✔/✘ (funcionales, idempotencia, validación, identidad, guardias
  de entrada y de salida, suplantación y degradación a `unavailable`), un chat libre, telemetría del
  gateway de modelos y una tabla de estado y pendientes.
- No cambian el backend, los contratos, las migraciones, las dependencias ni la CI. `lab/gateway/`
  y `compose.yaml` quedan igual.

## Hallazgos que la demo deja a la vista

- Los bloqueos de las guardias responden `state: completed`; el `blocked` del contrato no se usa.
- `guardTriggered` solo queda en `llm.audit_events`, sin endpoint ni métrica.
- No existe `/interactions/stream` (SSE).
- `riskLevel` solo afecta la guardia de salida.
- El contrato con Tema 05 (§3) dice que `unavailable` y la guardia de salida no se pueden probar con
  el bot; la demo prueba ambos.

## Documentos actualizados

`README.md` (perfil `tutor-demo`), `docs/02-arquitectura-y-plataforma/07-laboratorio-integracion-local.md`
(sección «Demo del tutor»).

## Evidencia de prueba

- `bash scripts/up.sh local tutor-demo debug -- -d` y `http://localhost:8090`: «Correr todo» dio
  19 de 19 dos veces seguidas. El escenario «Modelo caído» restauró la asignación original y no
  dejó candidatos. En 375 px no hay scroll horizontal.
- Con `llm-service` detenido, la página muestra «no responde (504)» y los errores del proxy sin romperse.
- `bash scripts/probar-bot-tutor.sh`: todos los casos OK contra el mismo stack.
