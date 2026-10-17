# 09 — Modo IA por curso (con IA / sin IA)

> Cada cohorte decide si usa IA. El dato es de Courses (`ai_enabled`); llm-service lo lee y cada
> dominio elige su camino. La regla acordada el 2026-10-09 es: **sin IA no se consume ningún modelo,
> ni de pago, ni local, ni de embeddings**. Hoy esa regla se cumple en un solo dominio (ver §4).

Este documento junta en un lugar lo que antes estaba repartido entre el
[contrato con Tema 02](../contracts/equipos/tema-02-cursos-y-matricula.md), el
[registro de consumo](08-registro-de-consumo-de-ia.md) y los registros de cada dominio. No repite
esos detalles: los enlaza.

## 1. De dónde sale el dato

| Qué | Dónde |
|---|---|
| Dueño del dato | Courses (Tema 02), campo `ai_enabled` de la cohorte (ref 7189). Por defecto `true`. |
| Quién lo cambia | Gestor o docente, en Courses. Apagarlo se puede siempre; encenderlo exige `calibration_status = APPROVED` (si no, `409`). |
| Cómo lo lee llm-service | `GET /api/course/course-cohorts/{id}` por el API Gateway, con token de servicio y scope `course.cohorts.read` (o `course.enrollment.read`, que Courses también acepta). |
| Acuerdo | [tpi-course#111](https://github.com/2026-P4-BE/tpi-course/issues/111), implementado en tpi-course#121 (mergeado el 2026-10-11). |
| Evento de cambio | No hay. Por eso la caché es corta. |

## 2. Flujo dentro de llm-service

```
Courses: cohorte.ai_enabled
        │  GET /api/course/course-cohorts/{id}  (Bearer M2M)
        ▼
GatewayCourseAiEnabledClient          adapter/out/http
  · caché por cohorte, 60 s (llm.courses.ai-enabled-cache-ttl-seconds)
  · timeout 1,5 s; tras una falla espera 10 s antes de reintentar
  · una sola consulta en vuelo por cohorte
        │  Optional<Boolean>
        ▼
CourseAiModeService → CourseAiMode    application / domain
  · true  → AI_ENABLED
  · false → NO_AI
  · vacío → UNKNOWN   (allowsAiSpend() = false: ante la duda no se gasta)
        │
        ▼
cada dominio decide su camino (§4)
```

`CourseAiModePort` es el puerto que deben usar los dominios para **decidir**.
`CourseAiEnabledPort` (el dato crudo) solo lo usa el registro de consumo para **etiquetar**.

## 3. Qué pasa ante una falla

| Respuesta de Courses | Resultado |
|---|---|
| `200` con `ai_enabled` | Se usa y se cachea 60 s. |
| `200` sin el campo, o cuerpo vacío | Sin dato; se reintenta tras 10 s. |
| `404` (cohorte inexistente o dada de baja) | Sin dato y se descarta lo cacheado: nunca se asume «con IA». |
| `401` / `403` / `5xx` / timeout | Se usa el último valor cacheado; si no hay, sin dato. Primer fallo en `WARN`, los siguientes en `DEBUG`. |

«Sin dato» llega a los dominios como `UNKNOWN`, que no habilita gasto. En el registro de consumo,
en cambio, se graba `course_ai_enabled = true` para no ocultar consumo real (ver
[08 §ai_enabled](08-registro-de-consumo-de-ia.md)).

### Token de servicio

El cliente manda el token estático `LLM_COURSES_SERVICE_TOKEN` si está cargado. Si está vacío, pide
uno renovable por `client_credentials` ante Users (`CourseServiceTokenProvider`, con
`APP_CLIENT_ID` / `APP_CLIENT_SECRET`). La elección la hace `CourseServiceBearerToken`, con la misma
regla que ya aplica por su cuenta `GatewayCoursesMembershipClient`.

> **Incidente 2026-10-17:** en el server 2 `LLM_COURSES_SERVICE_TOKEN` tenía el marcador
> `pendiente-token-m2m` y `APP_CLIENT_SECRET` estaba vacío. Toda consulta daba `401` y ninguna
> cohorte recibía su `ai_enabled` real. Para que funcione hay que vaciar el token estático, cargar
> `APP_CLIENT_SECRET` y apuntar `LLM_USERS_BASE_URL` al Gateway de la plataforma.

## 4. Qué hace cada dominio

«Debería» es la regla acordada; «Hoy» es lo que hace el código de `develop` al 2026-10-17.

| Dominio (`AiCallDomain`) | Debería, sin IA | Hoy | Hueco |
|---|---|---|---|
| Corrector de abiertas (`open_answer_grader`, EP-12) | Solo el camino sin IA, siempre con `needs_review: true` | ✅ `AiCorrectionRefiner` llama al juez y a embeddings solo con `AI_ENABLED` | — |
| Evaluador (`evaluator`) | Motor de reglas sin modelo, nota provisoria | ⚠️ Siempre evalúa con modelo. Solo `CourseBudgetGate` mira el modo, y con `NO_AI` no corta la bolsa. El [motor de reglas](../registro/2026-10-17-g03-evaluador-motor-reglas-sin-ia.md) existe pero no está cableado | P1 |
| Tutor (`tutor`) | Búsqueda léxica en el material, sin modelo (LLM-EP05-H06) y selector con caída al camino sin IA (H07) | ❌ No consulta el modo: siempre usa el modelo | P2 |
| RAG (`rag`) | Índice y búsqueda léxicos, síntesis extractiva ([ADR-025](../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md)) | ⚠️ Los dos modos existen pero se eligen **para todo el servicio** (`LLM_RAG_MODALITY`, `LLM_RAG_INDEX_MODE`), no por cohorte | P3 |
| Generador (`generator`) | Sin generación; ofrecer solo el banco existente | ❌ No consulta el modo | P4 |
| Agente y desafío personalizado (`agent`, `personalized_challenge`) | Apagados | ❌ No consultan el modo | P4 |
| Calibración | No se calibra: una cohorte sin IA se activa sin calibración | ➖ No necesita consultar. La relación va al revés: Courses pide calibración para encender la IA | P5 |
| Moderación (`moderation`) | **Sigue activa.** La seguridad no depende del modo; 4 de sus 6 categorías ya se resuelven sin IA ([02](02-funciones-de-ia.md)) | ➖ No consulta, y está bien | — |
| Registro de consumo | Etiqueta cada llamada con `course_ai_enabled` | ✅ `GatewayUsageLog` | — |

## 5. Huecos (pedidos aparte)

Ninguno se implementa en este documento. Cada uno se carga y prioriza por separado.

- **P1 · Evaluador sin IA.** Cablear el motor de reglas según `CourseAiModePort` (C2 del registro
  del motor) y publicar la nota con proveedor `rules` (C6). Hasta entonces una cohorte sin IA se
  evalúa con modelo.
- **P2 · Tutor sin IA.** Cargar y hacer LLM-EP05-H06 y H07, que esperan la decisión de ADR-025.
- **P3 · RAG por cohorte.** Que la modalidad salga de `CourseAiModePort` y no solo de la variable
  global. La variable puede seguir como tope del servicio.
- **P4 · Generador, agente y desafío personalizado.** Definir qué ve un curso sin IA y cortar la
  llamada al modelo.
- **P5 · Calibración al encender la IA.** Contrato para que Courses pida una calibración cuando una
  cohorte activa pasa a `ai_enabled = true` ([tpi-llm#158](https://github.com/2026-P4-BE/tpi-llm/issues/158)).
- **P6 · Backoffice.** El informe «Pantallas de backoffice para los servicios de IA» (2026-10-16)
  no muestra el modo. Proponer: aviso «Este curso no usa IA» arriba de la pestaña IA del curso, con
  Proveedores, Golden set y Presupuesto deshabilitados; y en Consumo, marcar el gasto de cohortes
  sin IA, porque es una fuga.
- **P7 · Membresías y contenido del RAG.** `GatewayCoursesMembershipClient` y
  `GatewayCourseContentClient` también usan el token estático; revisar si en el server mandan el
  marcador.

## 6. Cómo verificarlo

- Prueba unitaria: `GatewayCourseAiEnabledClientTest`, `CourseServiceBearerTokenTest`,
  `CourseAiModeServiceTest`.
- En el server: que no aparezca `No se pudo consultar ai_enabled a Courses: HTTP 401` en
  `docker compose -p llm-service logs llm-service`, y que una llamada de una cohorte con IA quede con
  `course_ai_enabled = true` en `ai_call_log`.
