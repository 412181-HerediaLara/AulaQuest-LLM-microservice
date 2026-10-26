# Copiloto de autoría: contrato de ChangeSets y operación

Fecha: 2026-10-22. Plan: `2026-10-22_053000-copiloto-authoring-llm-autocontenido.md` (Task C3).
Contrato aditivo OpenAPI 4.11.0. Migración `V178__authoring_requests_and_changesets.sql`.

## Decisión anterior

`llm-service` no tenía una capacidad de autoría de archivos. La generación de material existente
(`GENERATOR`) produce preguntas teóricas y no un ChangeSet de archivos con validación de repositorio,
idempotencia por docente/cohorte ni presupuesto por función `AUTHORING`.

## Motivo

El copiloto permite que un profesor pida una propuesta de archivos para el repositorio de un desafío
práctico, la revise y decida incorporarla a Monaco. LLM debe ser dueño de la cola durable, el AI
Gateway, el timeout, los reintentos y el presupuesto existente; Prácticos sigue siendo dueño del
desafío, la cohorte, la autorización docente y la aceptación. La aceptación **no** debe ejecutar Git:
el único camino que guarda sigue siendo el botón preexistente del editor.

## Regla vigente

- Tres rutas M2M bajo `/api/llm/v1/courses/{course_cohort_id}/practical-change-set-requests`:
  crear, consultar estado y obtener el ChangeSet schema v1.
- Identidad `practical-challenge-service`, `aud=llm-service`, scope `llm.generator.manage`,
  `X-Delegated-User`, `X-Request-Id`, `traceparent` e `Idempotency-Key` UUID.
- LLM devuelve contenido final validado, nunca parches ni commits. El `request_id` del ChangeSet es
  el UUID durable del pedido en LLM.
- `snapshot_sha256` es el SHA-256 de un array JSON compacto ordenado por path en bytes UTF-8, con
  claves `path`, `content`, `sha256` en ese orden; hash hexadecimal en minúsculas.
- Cola durable con `SKIP LOCKED`, lease y máximo tres trabajos `GENERATING` por cohorte. Tres
  intentos totales con backoff exponencial y jitter sólo para timeout, transporte, `429` o `5xx`.
- Presupuesto reutilizado `llm.course_ai_budget` y deployment `AUTHORING` por cohorte con fallback
  global. Sin deployment, credencial o bolsa, falla cerrado sin llamar al proveedor.
- Sin SSE, WebSocket ni Kafka. El front hace polling sólo a Prácticos.
- La aceptación en Prácticos devuelve los cambios a Monaco y **no** llama Git, `syncTemplate` ni
  modifica el repositorio.

## Documentos actualizados

- `docs/contracts/equipos/llm-service-contrato-authoring-practicos.md` (nuevo).
- `docs/contracts/authoring-changeset-v1.md` (nuevo).
- `docs/03-capacidades-de-ia/10-copiloto-authoring-operacion.md` (nuevo).
- `docs/contracts/llm-service.openapi.yaml` (4.11.0, aditivo).
- Índices: `docs/contracts/README.md`, `docs/contracts/equipos/README.md`,
  `docs/03-capacidades-de-ia/README.md`, `docs/contracts/00-mapa-de-integracion.md`.

## Evidencia

- Fuente de verdad del comportamiento: controlador, store, worker, productor y validador de
  `authoring` en la rama de implementación; migración V178.
- Validación de formato: parseo YAML con detección de claves duplicadas y resolución de las
  referencias nuevas del OpenAPI.
- La integración real con Prácticos y Cursos no está verificada en este corte: el gate de Cursos es
  fail-closed y el alta del scope/trusted service es un prerrequisito externo.
