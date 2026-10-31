# 09 — Modo IA por curso (con IA / sin IA)

> Cada cohorte decide si usa IA. El dato es de Courses (`ai_enabled`); llm-service lo lee y cada
> dominio elige su camino. La regla acordada el 2026-10-09 es: **sin IA no se consume ningún modelo
> externo ni de pago**. Desde el 2026-10-22 la única excepción son los embeddings **en proceso**
> (`onnx-local`) del RAG, que no salen del servicio ni tienen costo
> ([registro](../registro/2026-10-22-rag-sin-ia-embeddings-locales.md)). El estado por dominio
> está en §4.

Este documento junta en un lugar lo que antes estaba repartido entre el
[contrato con Tema 02](../contracts/equipos/tema-02-cursos-y-matricula.md), el
[registro de consumo](08-registro-de-consumo-de-ia.md) y los registros de cada dominio. No repite
esos detalles: los enlaza.

## 1. De dónde sale el dato

| Qué | Dónde |
|---|---|
| Dueño del dato | Courses (Tema 02), campo `ai_enabled` de la cohorte (ref 7189). Expresa la **intención del docente** (Issue #352). Por defecto `true`. |
| Quién lo cambia | Gestor o docente, en Courses. Apagarlo o encenderlo se puede siempre; la IA efectiva exige `ai_enabled = true` y `calibration_status = APPROVED` cuando está activo el flag estricto de calibración. |
| Cómo lo lee llm-service | `GET /api/course/course-cohorts/{id}?organization_id={org}` por el API Gateway, con token de servicio y scope `course.cohorts.read` (o `course.enrollment.read`, que Courses también acepta). |
| Acuerdo | [tpi-course#111](https://github.com/2026-P4-BE/tpi-course/issues/111), [tpi-course#246](https://github.com/2026-P4-BE/tpi-course/issues/246), formalizado en [tpi-llm#352](https://github.com/2026-P4-BE/tpi-llm/issues/352). |
| Evento de cambio | Propuesto (`COURSE_COHORT_AI_TOGGLED` en `courses.events`), consumo implementado en `llm-service` detrás de flag (`LLM_COURSES_AI_ENABLED_EVENTS_ENABLED`, default `false`). Hoy Cursos todavía no lo publica; rige la caché con TTL de respaldo. |

## 2. Flujo dentro de llm-service

```
Courses: cohorte.ai_enabled + calibration_status
        │  GET /api/course/course-cohorts/{id}?organization_id={org}  (Bearer M2M)
        ▼
GatewayCourseAiEnabledClient          adapter/out/http
  · caché por cohorte, 10 s (llm.courses.ai-enabled-cache-ttl-seconds)
  · invalidación por evento COURSE_COHORT_AI_TOGGLED (propuesto, detrás de flag)
  · permiso de calibración, 3 s (llm.courses.calibration-permission-cache-ttl-seconds)
  · timeout 1,5 s; tras una falla espera 10 s antes de reintentar
  · una sola consulta en vuelo por cohorte
        │  CourseAiStatus                       │  CalibrationPermission
        ▼                                       ▼
CourseAiModeService → CourseAiMode    CourseAiGuard (calibración)
  · Flag strict (true):                 · ai_enabled = true → ALLOWED
    ai_enabled && APPROVED → AI_ENABLED · Transitorio: ai_enabled=false + PENDING + ai_requested_at → ALLOWED
    false o sin APPROVED   → NO_AI      · ai_enabled = false sin pedido → DENIED
  · Flag default (false):               · caída / error → UNAVAILABLE
    ai_enabled = true → AI_ENABLED
    ai_enabled = false → NO_AI
  · vacío / falla → UNKNOWN
        │
        ▼
cada dominio decide su camino (§4)
```

`CourseAiModePort` es el puerto que deben usar los dominios para **decidir**.
`CourseAiEnabledPort` (el dato crudo) solo lo usa el registro de consumo para **etiquetar**.

## 3. Qué pasa ante una falla

| Respuesta de Courses | Resultado |
|---|---|
| `200` con `ai_enabled` | Se usa y se cachea 10 s. |
| `200` sin el campo, o cuerpo vacío | Sin dato; se reintenta tras 10 s. |
| `404` (cohorte inexistente o dada de baja) | Sin dato y se descarta lo cacheado: nunca se asume «con IA». En calibración se informa `NOT_FOUND` (HTTP 404). |
| `401` / `403` / `5xx` / timeout | Se usa el último valor cacheado para `ai_enabled`; si no hay, sin dato. En calibración se informa `UNAVAILABLE` (HTTP 503) y no se reutiliza un permiso viejo. Primer fallo en `WARN`, los siguientes en `DEBUG`. |

«Sin dato» llega a los dominios como `UNKNOWN`, que no habilita gasto en ningún dominio,
incluido el evaluador (D1: fail-closed ante caída o 404 de Courses; revierte la excepción de G03
para asegurar cero consumo de LLM, ver §4). La única excepción es el RAG cuando la función
`embedding` del curso es `onnx-local`: vectoriza en proceso y responde de forma extractiva sin
modelo ni costo, aun con `UNKNOWN` (desde el 2026-10-23); con embeddings externos sigue
fail-closed. En el registro de consumo,
en cambio, se graba `course_ai_enabled = true` para no ocultar consumo real (ver
[08 §ai_enabled](08-registro-de-consumo-de-ia.md)). Cuando el dato llega, una cohorte con
`ai_enabled = false` queda fuera del resumen de consumo por defecto (`include_non_ai=false`); con
`include_non_ai=true` vuelve a contarse.

### Token de servicio

El cliente manda el token estático `LLM_COURSES_SERVICE_TOKEN` si está cargado. Si está vacío, pide
uno renovable por `client_credentials` ante Users (`CourseServiceTokenProvider`, con
`APP_CLIENT_ID` / `APP_CLIENT_SECRET`). La elección la hace `CourseServiceBearerToken`, con la misma
regla que ya aplica por su cuenta `GatewayCoursesMembershipClient`.

El token renovable pide el scope `course.enrollment.read`, el único con el que `llm-service` está
dado de alta en Users. Courses lo acepta para leer la cohorte: `getCourseCohortById` exige
`course.cohorts.read` **o** `course.enrollment.read` (`@PreAuthorize` de
`CourseCohortsApiController` y `swagger.yaml` de tpi-course). `course.cohorts.read` figura en los
`needs` para cuando Identity vuelva a registrar el cliente; hasta entonces no se pide.

Si Users no responde, el emisor no reintenta durante 10 s: los pedidos que llegan en ese lapso fallan
enseguida en vez de esperar 1,5 s cada uno detrás del mismo candado. Lo mismo vale para la
membresía, que comparte el emisor.

**Presupuesto de tiempo.** Una llamada de IA puede esperar hasta 1,5 s por el token y 1,5 s por
`ai_enabled`: 3 s, el corte del Gateway. Pasa solo cuando el token vence justo en una consulta sin
caché (una vez cada vigencia del token, que se renueva 30 s antes de vencer, y con la caché de 10 s
de la cohorte vencida). Con Users caído pasa una vez cada 10 s, no en cada llamada.

> **Incidente 2026-10-17:** en el server 2 `LLM_COURSES_SERVICE_TOKEN` tenía el marcador
> `pendiente-token-m2m` y `APP_CLIENT_SECRET` estaba vacío. Toda consulta daba `401` y ninguna
> cohorte recibía su `ai_enabled` real. Además el pedido de token salía en camelCase y Users lo
> rechazaba con `400` aunque hubiera secreto. Se corrigió el formato (snake_case), el compose del
> server dejó de exigir el token estático y `LLM_USERS_BASE_URL` apunta al Gateway de la plataforma.

### De dónde sale `APP_CLIENT_SECRET`

El cliente M2M `llm-service` está dado de alta en Users desde el onboarding
([tpi-system-compose#191](https://github.com/2026-P4-BE/tpi-system-compose/issues/191), registro
`llm-service g03 course.enrollment.read,course.activities.read`). Identity guarda el secreto en el
Vault de la plataforma, en `secret/tpi/g03/env`, clave `APP_CLIENT_SECRET`. Nadie lo copia a mano:
la plataforma prevé que el Vault Agent lo escriba en `/run/secrets/app.env` y que el micro lo importe
(`SPRING_CONFIG_IMPORT`), según la guía `docs/vault-teams.md` de tpi-system-compose.

`compose.server.yaml` no usa ese agente: llm-service habla con Vault directo (ADR-027, AppRole `g03`
en `~/llm-service/.vault/`) y solo para las credenciales de proveedores. Por eso el secreto nunca
llegaba al proceso.

**Solución vigente (provisoria, 2026-10-17).** En el server 2 el secreto se copió de Vault al `.env`
(`APP_CLIENT_SECRET`, archivo con permisos `600`) con un script que no lo imprime, y
`LLM_COURSES_SERVICE_TOKEN` quedó vacío. Verificado: Users emite el token (vigencia 300 s), Courses
responde `200` y `ai_call_log.course_ai_enabled` coincide con el valor de Courses. Si Identity rota el
secreto, hay que volver a copiarlo y recrear el contenedor; mientras tanto vuelve el `401`.

Para leerlo sin mostrarlo (desde el server 2, red de la mesh):

```sh
# login AppRole con ~/llm-service/.vault/{role_id,secret_id,ca.pem} contra
# https://tpi-vault.tail767776.ts.net:8200 y luego:
GET /v1/secret/data/tpi/g03/env   →   .data.data.APP_CLIENT_SECRET
```

**Solución definitiva (pendiente, P8).** Que el proceso tome el secreto de Vault al arrancar, sin
copia en el `.env`: o bien el Vault Agent de la plataforma (`app.env` + `SPRING_CONFIG_IMPORT`), o
bien el cliente de Vault que llm-service ya tiene para las credenciales de proveedores. Ver §5.

## 4. Qué hace cada dominio

«Debería» es la regla acordada; «Hoy» es lo que hace el código de `develop` al 2026-10-17.

| Dominio (`AiCallDomain`) | Debería, sin IA | Hoy | Hueco |
|---|---|---|---|
| Corrector de abiertas (`open_answer_grader`, EP-12) | Solo el camino sin IA, siempre con `needs_review: true` | ✅ `AiCorrectionRefiner` llama al juez y a embeddings solo con `AI_ENABLED`. La búsqueda del material por enunciado (preguntas sin `origin`, `ReferenceMaterialService`) vectoriza el enunciado solo con `AI_ENABLED` y el camino con IA encendido; con `NO_AI` o `UNKNOWN` es léxica, sin modelo ([registro](../registro/2026-10-23-g03-busqueda-por-enunciado.md)) | — |
| Evaluador (`evaluator`) | Motor de reglas sin modelo, nota provisoria (o cierre neutro por plazo) | ✅ Con `NO_AI` el evaluador no responde (`EvaluationEngine.NONE`, registro 2026-10-24 `evaluador-sin-ia-no-responde`): ni nota, ni `SCORE_*` (tampoco `SCORE_NOT_EVALUATED`), ni cola; solo cuenta `llm.evaluator.engine{engine=none}`. Con `UNKNOWN` (Cursos no respondió) el intento espera `RULES_ENGINE_PENDING` sin evento: si Cursos lo confirma con IA se evalúa con modelo; si lo confirma sin IA, se cierra sin publicar. Desafíos avisa a Motor (`ANNOUNCEMENT`) sin nota; Motor cierra en neutro (ajuste 0 %, XP base) al vencer el plazo del práctico (24 h por defecto). Tableros y alertas de diferidos deben excluir `RULES_ENGINE_PENDING` y `COURSE_BUDGET_EXHAUSTED` (no son caídas) | P1 |
| Tutor (`tutor`) | Búsqueda léxica en el material, sin modelo (LLM-EP05-H06) y selector con caída al camino sin IA (H07) | ✅ Responde 200 con `state: unavailable`, `origin: unavailable`, `incident_reason: ai_disabled` y mensaje fijo «El tutor con IA no está habilitado para este curso.», sin descontar cuota, sin `ai_call_log` y sin guardar turnos con IA (FR-010) | P2 |
| RAG (`rag`) | Con embeddings **en proceso** (`onnx-local`): índice y búsqueda vectorial, síntesis extractiva sin modelo. Con embeddings **externos**: índice y búsqueda léxicos, síntesis extractiva ([ADR-025](../00-gobierno-y-evolucion/adr/ADR-025-arquitectura-doble-implementacion-rag.md)) | ✅ Con `NO_AI` **confirmado** o `UNKNOWN` y `embedding = onnx-local`: ingesta, worker, reindexado y reanudación indexan sin OCR ni modelos; `POST /rag/chat` vectoriza en proceso y responde extractivo (si el embedding falla, búsqueda léxica) y el benchmark mide con el modelo del curso. Con embeddings externos se conserva 409 `AI_DISABLED`, ingesta `DEFERRED_NO_AI` (sin descarga, OCR ni embeddings) y `MATERIAL_INDEXED {chunk_count: 0}`; al encenderse la IA se indexa solo sin segundo evento si ocurre dentro de las 24 h de la copia en staging (después, la URL prefirmada venció y hace falta una versión nueva del material) (FR-020 a FR-025). `UNKNOWN` con embeddings externos sigue fail-closed con 409 | P3 |
| Generador (`generator`) | Sin generación; ofrecer solo el banco existente | ✅ Creación y regeneración responden 409 `AI_DISABLED` (`code: AI_DISABLED`, `error: ai_disabled`); jobs encolados de cursos que perdieron la IA terminan `FAILED` con motivo `ai_disabled` sin llamar al modelo (FR-040, FR-041) | — |
| Agente y desafío personalizado (`agent`, `personalized_challenge`) | Apagados | ✅ Mención @agente responde 204 sin RAG ni modelo (FR-011); red del AI Gateway corta llamadas no autorizadas antes del proveedor (FR-003) | — |
| Calibración | Una cohorte con pedido de IA vigente puede calibrarse; el resto de las calibraciones de curso sigue bloqueado | ✅ Los endpoints que inician calibración de curso (`POST /calibrations`, `/calibration-drafts/{id}/runs`, `/calibration-verifications` y `/challenge-calibrations/{id}/runs`) y el worker aceptan una cohorte con `ai_enabled=true` **o** (`calibration_status=PENDING` y `ai_requested_at != null`); ya no existe una lista de cohortes forzadas por demo. Sin pedido responden 409 `AI_DISABLED`; cohorte inexistente 404 `LLM_COURSE_COHORT_NOT_FOUND`; Cursos caído 503 `SERVICE_UNAVAILABLE` (`params.dependency=courses`). Con la corrida ya autorizada, cada caso solo corta si Cursos retira el permiso o la cohorte deja de existir; una caída de Cursos a mitad de la corrida no la interrumpe. El evaluador aún no valida la calibración activa (deuda separada) | P5 |
| Moderación (`moderation`) | **Sigue activa.** La seguridad no depende del modo; detectores deterministas resuelven sin modelo | ✅ Con cohorte sin IA, `ModerationCandidateDecisionService` usa solo detectores deterministas (`FallbackModerationPort`): THREAT/INSULT → `BLOCK`, SELF_HARM → `PENDING` + `EXPIRED` enseguida (revisión docente sin modelo). Lo no resuelto (`NONE`) se aprueba (`ALLOW deterministic`) con marca interna de auditoría en log/métrica (excepción a H-1, Clarification Q2, FR-060 a FR-062) | — |
| Registro de consumo | Etiqueta cada llamada con `course_ai_enabled` | ✅ `GatewayUsageLog` | — |

## 5. Huecos (pedidos aparte)

Ninguno se implementa en este documento. Cada uno se carga y prioriza por separado.

- **P1 · Evaluador sin IA.** Con `NO_AI` el evaluador no responde y no publica nada; con `UNKNOWN` el
  intento espera `RULES_ENGINE_PENDING` sin evento hasta que Cursos confirme el modo. Aguas abajo, Motor
  cierra en neutro por plazo (24 h por defecto). El motor de reglas (`RulesEvaluator`) queda sin conectar.
- **P2 · Tutor sin IA.** Cerrado para corte de consumo: el tutor responde «no habilitado» (`incident_reason: ai_disabled`,
  mensaje fijo) sin usar modelo ni descontar cuota. Búsqueda léxica en el material (LLM-EP05-H06/H07) sigue abierta para cuando se priorice.
- **P3 · RAG por cohorte.** Cerrado para corte de gasto: con embeddings externos, consultas con contexto vacío,
  `/rag/chat` con 409 `AI_DISABLED` e ingesta diferida (`DEFERRED_NO_AI`) con `chunk_count: 0`. Desde el
  2026-10-22, con embeddings en proceso (`onnx-local`) el RAG se mantiene en cohortes confirmadas sin IA;
  `UNKNOWN` sigue cerrado ([registro](../registro/2026-10-22-rag-sin-ia-embeddings-locales.md)). RAG léxico
  por cohorte (US #8350) sigue pendiente aparte.
- **P4 · Generador, agente y desafío personalizado.** Cerrado: generador responde 409 `AI_DISABLED`, agente
  responde 204 y la red del AI Gateway corta llamadas con cohorte sin IA antes del proveedor.
- **P5 · Calibración al encender la IA y Hueco de Q1.** Cerrado con Cursos (2026-10-21): el pedido explícito
  de IA deja la cohorte en `calibration_status=PENDING` con `ai_requested_at` en la misma transacción. LLM
  habilita la calibración con `ai_enabled=true` **o** (`PENDING` + `ai_requested_at`), solo en el dominio de
  calibración. Queda como deuda separada que el evaluador exija una calibración activa
  ([tpi-llm#158](https://github.com/2026-P4-BE/tpi-llm/issues/158)).
- **P6 · Backoffice.** El informe «Pantallas de backoffice para los servicios de IA» (2026-10-16)
  no muestra el modo. Proponer: aviso «Este curso no usa IA» arriba de la pestaña IA del curso, con
  Proveedores, Golden set y Presupuesto deshabilitados; y en Consumo, marcar el gasto de cohortes
  sin IA, porque es una fuga.
- **P7 · Membresías y contenido del RAG.** `GatewayCoursesMembershipClient` ya cae al token
  renovable. `GatewayCourseContentClient` usa solo el token estático, pero hoy solo atiende jobs FILE
  previos al contrato (sin `media_type`) y transcripciones de VIDEO (flag apagado): la ingesta actual
  baja el material por URL prefirmada. Con el token vacío, esos dos casos fallarían con `401`;
  conviene pasarlo a `CourseServiceBearerToken`.
- **P8 · `APP_CLIENT_SECRET` desde Vault.** Reemplazar la copia en el `.env` del server (§3, «De dónde
  sale `APP_CLIENT_SECRET`») por una lectura de `secret/tpi/g03/env` al arrancar, para que una
  rotación de Identity no corte la consulta a Courses.
- **P9 · Demora al cambiar el modo.** Un cambio de `ai_enabled` en Courses se ve recién al vencer la
  caché (§2), porque hoy Cursos no publica evento de cambio.
  1. **Hecho (2026-10-24): TTL de 60 s a 10 s**
     ([registro](../registro/2026-10-24-ttl-cache-ai-enabled.md)). `application.yml` y
     `compose.server.yaml` pasan `LLM_COURSES_AI_ENABLED_CACHE_TTL_SECONDS` (default 10). No hay
     sondeo: solo se consulta cuando llega un pedido de IA con la caché vencida y, con una sola
     consulta en vuelo por cohorte, el tope es de 6 por minuto por cohorte en uso. Costo real: con
     Courses caído, cada 10 s un pedido espera hasta 1,5 s el timeout antes de usar el último valor.
  2. **Listo de nuestro lado, falta Tema 02: invalidar por evento**
     ([registro](../registro/2026-10-31-evento-cambio-ai-enabled.md)). Listener
     `CourseAiToggledListener` implementado sobre `courses.events` con group propio
     `tema-07-llm-service-ai-cache-group` (para no competir con `CourseMaterialListener`), protegido
     por la feature flag `LLM_COURSES_AI_ENABLED_EVENTS_ENABLED` (por defecto `false`). Al recibir
     `COURSE_COHORT_AI_TOGGLED` (clave `course_cohort_id`), borra la entrada de la cohorte en
     `GatewayCourseAiEnabledClient` sin leer `ai_enabled` del evento (Cursos sigue siendo la fuente de
     verdad); la próxima consulta HTTP trae el valor fresco. El TTL de 10 s queda de respaldo.
     Cuando el evento ande en producción en Cursos, el TTL sube a 300 s, que es lo que realmente baja
     las consultas a Cursos.
     - **Límite conocido**: la caché es por proceso y hoy hay una sola réplica. Con varias
       réplicas en el mismo group, solo una borraría y el resto esperaría al TTL.
     - **Efecto con Cursos caído**: tras un evento se borra el último valor conocido, así que el modo
       queda `UNKNOWN` (no habilita gasto) hasta que Cursos responda.

## 6. Cómo verificarlo

- Prueba unitaria: `GatewayCourseAiEnabledClientTest`, `GatewayCourseAiEnabledClientCalibrationTest`,
  `CourseServiceBearerTokenTest`, `CourseAiModeServiceTest`, `CourseAiGuardCalibrationTest`; del evaluador,
  `EvaluationEngineSelectorTest` y `AttemptEvaluationCourseEngineTest`.
- Calibración: `CalibrationRunControllerPermissionTest`, `CalibrationAiDisabledControllerTest`,
  `RealCalibrationExecutorTest` y `CalibrationProviderAdapterCourseGuardTest`.
- En el server: que no aparezca `No se pudo consultar ai_enabled a Courses: HTTP 401` en
  `docker compose -p llm-service logs llm-service`, y que una llamada de una cohorte con IA quede con
  `course_ai_enabled = true` en `ai_call_log`.
