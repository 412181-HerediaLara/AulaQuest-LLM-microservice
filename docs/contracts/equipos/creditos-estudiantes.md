# Créditos estudiantiles y transparencia administrativa

Contrato canónico del incremento CREDITS_V1, OpenAPI 4.14.0. Implementado en esta rama; merge, despliegue y E2E deben comprobarse por separado. No implica activación de enforcement ni aceptación frontend.

## Objetivo y autoridad

Créditos es una representación económica, no tokens de modelos ni monedas de otros servicios. La decisión de Producto/Facu comunicada en esta sesión fija **1 USD = 100.000 créditos** sin margen. No consta acta institucional adicional y no se inventa una fecha de aprobación o firma.

El ledger USD existente sigue siendo la única autoridad de asignaciones, reservas, cargos, ajustes, deuda y bloqueo. No hay nueva wallet, tabla, migración, tarifa ni autoridad económica. La conversión no se configura desde frontend ni cambia retroactivamente la contabilidad.

### Handoff de fronteras económicas — 2026-10-27

- La bolsa es capacidad autorizada para distribuir y respaldar compromisos financieros;
  no es el gasto físico restante de toda la IA del curso. ADMIN fija; profesor distribuye.
- El saldo del alumno procede del ledger: asignación menos histórico conciliado,
  liquidaciones netas y reservas. Mostrar cargos desde esa evidencia, no desde tokens o costo físico.
- El piso del comando absoluto USD/Créditos es el compromiso financiero registrado,
  también con nuevas admisiones apagadas. Costo personal/institucional sin débito no eleva ese piso.
  Las respuestas USD informativas anteriores conservan sus estadísticas y mínimo informativo;
  no usarlos como autoridad financiera de CREDITS_V1.
- La key propia del alumno (scope `STUDENT`) paga sus intentos físicos; no crea Créditos ni financia la bolsa.
  La key personal de un docente (scope `USER`) **sí** se cotiza y debita en Créditos como un despacho del
  sistema (aclarado el 2026-11-16, ver "Cierre G03" más abajo).
  Auxiliares/fallback del sistema conservan su admisión y cargo correspondientes. Tutor
  no repite una inferencia personal incierta con otra key; preserva el fallback seguro.
- Fondos declarados, estadísticas físicas y contadores operativos son informativos respecto
  del saldo estudiantil. `null`/cobertura parcial no equivalen a cero ni a gratuidad.
- OFF/OBSERVE/ENFORCE, inicialización, selección de key, reservas, liquidación y control del
  fallback pertenecen al backend. Las pantallas consumen los contratos existentes; este cierre
  no requiere nuevos endpoints, DTO, permisos o modificaciones frontend.

La [matriz económica y sus límites](../../02-arquitectura-y-plataforma/fronteras-economicas-creditos-y-api-keys.md)
identifica controles institucionales separados y las garantías que no son universales.

### Modo de la cohorte en la posición del alumno — OpenAPI 4.83.0 (2026-11-15)

Cambio aditivo de respuesta, sin endpoints, parámetros ni permisos nuevos (contrato v2 0.5.0,
rutas todavía apagadas):

- `GET /api/llm/v2/credits/courses/{course}/me` y `GET .../students/{student}` suman `mode`
  (`TRACKING` | `MANAGED`, siempre presente). Se lee en el mismo snapshot que el saldo.
- Uso en pantalla: con `TRACKING`, mostrar la vista V1 de siempre; con `MANAGED`, `balance.usable`
  es lo gastable y `balance.available` lo contable. Un valor ausente o desconocido no habilita la
  vista MANAGED: el frontend vuelve a V1 o muestra el gastable como no disponible.
- Motivo: el alumno no tiene `llm.budget.read`, así que no puede leer `/economy` para saber el modo.
  Registro en [2026-11-15-modo-credito-alumno](../../registro/2026-11-15-modo-credito-alumno.md).

### Cierre G03 — OpenAPI 4.86.0 y v2 0.8.0 (2026-11-16)

Registro: [2026-11-16-cierre-creditos-g03](../../registro/2026-11-16-cierre-creditos-g03.md). Todo es aditivo y no requiere migración. Las rutas v2 siguen apagadas por defecto (`llm.credits.http-enabled`).

**Bolsa V1 y aportes V2: qué es cada cosa**

- **Bolsa V1** (`course_ai_budget`): el ADMIN fija el total (`PUT /admin/courses/{c}/ai-budget`) y el profesor lo reparte con asignaciones y recargas. Es lo único que el alumno gasta, en TRACKING y en MANAGED.
- **Aporte V2**: una partida con procedencia. Puede ser una solicitud docente respaldada por su key personal, aprobada por un ADMIN, o un aporte institucional. Al aprobarse incrementa el total de **la misma** bolsa V1, que se sigue repartiendo con los mismos comandos.
  - **Lo propio del aporte.** El techo de financiación (límites `COHORT`), el estado de respaldo (congelar, reactivar o sustituir) y la procedencia FIFO de lo consumido.
  - **Requisitos.** Las solicitudes exigen la cohorte en MANAGED; configurar límites solo exige el checkpoint.
- **TRACKING**: la bolsa V1 queda registrada como fuente `LEGACY_UNKNOWN` desde el checkpoint, sin cambiar lo que ve nadie.
- **MANAGED**: la procedencia rige el gasto. `PUT` de la bolsa responde 409 `economic_contract_upgrade_required` cuando ya hay un aporte docente aprobado.
- **"Modo", dos conceptos distintos.** V1 devuelve `budget_mode`/`enforcement` (`ENFORCE` \| `OBSERVE` \| `OFF`): si la admisión monetaria está activa para la cohorte. V2 devuelve `mode` (`TRACKING` \| `MANAGED`): qué economía rige. No se deben mezclar en pantalla.

**Respuestas efectivas por pantalla**

Las respuestas de error son ProblemDetail con `code`, `request_id` y `traceparent`. En las rutas v2 hay dos 404 distintos, y la pantalla debe tratar los dos como "mostrar V1": si el flag está apagado, Spring responde un 404 sin `code`; si la cohorte no tiene checkpoint, el 404 trae `credit_resource_not_found`.

| Pantalla | Llamada | 2xx | Errores a manejar |
|---|---|---|---|
| Presupuesto V1 (ADMIN) | `GET /courses/{c}/ai-budget`, `GET …/ai-budget/credits`, `PUT /admin/courses/{c}/ai-budget` | Bolsa, versión y `distributable_credits` | 422 `LLM_AMOUNT_BELOW_MINIMUM` (`error=invalid_amount`, con `minimum_usd`) si el total queda por debajo de lo asignado más lo ya comprometido en el ledger; 409 `economic_contract_upgrade_required` (MANAGED con aporte docente) |
| Reparto V1 (PROFESOR/ADMIN) | Recargas y asignaciones con `Idempotency-Key` | Resultado, con `replay` en el replay | 409 `LLM_ALLOCATION_EXCEEDS_BUDGET` (`error=budget_exceeded`, con `available_credits` o `available_usd`) si no hay capacidad; 422 `LLM_AMOUNT_BELOW_MINIMUM` si la asignación absoluta queda por debajo de lo consumido; 409 `LLM_IDEMPOTENCY_KEY_REUSED` si la clave ya se usó con otro contenido. La `Idempotency-Key` se reutiliza al reintentar tras un timeout o un 5xx |
| Modo y saldo del alumno | `GET /v2/…/me` → `mode`, `balance.usable` y `balance.available` | `TRACKING` → vista V1; `MANAGED` → `usable` es lo gastable | 404 (cualquiera de los dos) → vista V1 |
| Economía de la cohorte (docente o ADMIN) | `GET /v2/…/economy`, `GET /v2/…/students/{s}` | `mode`, `version` y finanzas | 403 `credit_permission_denied` sin `llm.budget.read` o sin ser docente activo ni ADMIN; 404 en otra organización |
| Checkpoint y activación MANAGED (ADMIN) | `POST /v2/…/economy/checkpoint {reference}`, `GET` y `POST /v2/…/economy/activation` | `{reference}`; `{mode, version, reconciled, backed, drained, configured}`; `{id}` | Checkpoint: 409 `credit_checkpoint_organization_unverified` / `credit_checkpoint_conflict` (también si otro checkpoint ganó la carrera). Activación: 409 `credit_state_conflict`; antes de activar, mostrar la readiness |
| Límite COHORT (ADMIN) | `POST /v2/…/funding/limits {kind: COHORT, subject: <cohorte>, amount_usd, version, evidence}` + `Idempotency-Key`; `GET /v2/…/funding/limits` | `{id}`; `[{id, kind, subject, limit, used, remaining, version}]` | Alta con `version=0` y luego con la versión vigente. 409 `credit_state_conflict` por otra versión, por un `subject` distinto de la cohorte o por un límite menor a lo usado. 403 mientras falte `llm.funding-limits.write` o `llm.funding-origin.read` en Identity |
| Solicitud de aporte (PROFESOR) | `POST /v2/…/funding/requests {credential, amount_usd, evidence}` + `Idempotency-Key`; `GET /v2/…/funding/requests/me`; `POST /v2/…/funding/cancellations {source, evidence}` | `{id}`; `[Source]` | 409 `credit_funding_credential_unavailable` / `credit_funding_limits_required` / `credit_funding_limit_exhausted` / `credit_state_conflict` (la cohorte no está en MANAGED); 404 `credit_resource_not_found` por una key ajena o inexistente; 403 mientras falte `llm.funding.request` |
| Decisión (ADMIN) | `POST /v2/…/funding/decisions {source, approve, source_version, cohort_version, evidence}` + `Idempotency-Key`; `GET /v2/…/funding/sources` | `{id}`; `[Source]` con `approval` y `backing` | 409 `credit_state_conflict` si la versión cambió, la fuente ya no está PENDING o la key dejó de estar apta; 403 mientras falte `llm.funding.approve` |
| Retenciones EXPOSED (ADMIN) | `GET /courses/{c}/ai-budget/exposures?limit=` y `POST …/exposures/{operation_id}/resolutions` | Lista con `operation_id`, `expected_generation`, `held_credits`, `resolvable` y `blocked_by`; la resolución devuelve `released_credits` | Lista vacía en otra organización; 404 sin organización. Resolución: 409 con `params.reason` (`NOT_EXPOSED`, `STALE_GENERATION`, `IN_FLIGHT`, `USAGE_KNOWN`, `IDEMPOTENCY_CONFLICT`) |
| Tutor y RAG (alumno) | Interacción vía Practice | Respuesta | 429 de saldo agotado (`error=ai_balance_exhausted`); 503 `ai_pricing_unavailable`, que también aparece en una cohorte MANAGED fuera de ENFORCE |

**Operativa de retenciones EXPOSED**

Un timeout sin usage del proveedor deja la reserva retenida. El ADMIN la resuelve así:

1. Lista las retenciones de la cohorte.
2. Para cada `resolvable=true`, envía la resolución con `expected_generation`, un motivo, `evidence_reference` (ticket o acta) e `Idempotency-Key`.
3. Si sale `IN_FLIGHT`, reintenta después de `lease_expires_at`. Si sale `USAGE_KNOWN`, no la resuelve: la evidencia se liquida.

La resolución libera la reserva como pérdida institucional, sin crear consumo para el alumno. Una sola retención pendiente bloquea `drained` y, con eso, la activación MANAGED.

**MANAGED nunca consume sin débito**

Si una cohorte MANAGED sale de la lista ENFORCE, el gateway rechaza Tutor, RAG y asistente (503) en vez de despachar sin reserva. La readiness muestra `configured=false`. Se corrige restituyendo la configuración; las cohortes TRACKING no cambian, ni siquiera si falla la lectura del modo. La key propia del alumno también recibe 503 en ese caso.

En MANAGED, el chat RAG, el chat del agente y las menciones de un alumno se cobran en Créditos aunque su recorrido no esté en `llm.gateway.economy.multidomain.flows`. Sin bindings de precio responden 503. En V1, esos recorridos siguen dependiendo de esa lista. La consulta del docente sigue siendo costo institucional.

**Keys personales**

Solo la key propia del alumno (scope `STUDENT`) queda fuera de Créditos. La key personal del docente (scope `USER`) se cotiza y debita como el sistema: en ENFORCE exige un binding de precio para esa credencial y sin él responde 503 `ai_pricing_unavailable`. Esta es la regla vigente del código; cambiarla es una decisión de producto pendiente.

### Dominio funcional en el historial del alumno — OpenAPI 4.46.0 (2026-11-01)

Cambio aditivo de respuesta, sin endpoints, parámetros ni permisos nuevos:

- `GET /api/llm/me/ai-consumption/history` (vistas MOVEMENTS y RESERVATIONS): cada item suma
  `domain` (string o `null`, siempre presente). Semántica en [Historial y reservas](#historial-y-reservas).
- `GET /api/llm/v2/credits/courses/{course}/me/history` (contrato v2 0.2.0, todavía apagado): cada
  `Movement` suma `domain` con el mismo vocabulario. Ese listado es un journal **por posting**: una
  misma operación produce varias filas (reserva, consumo, liberación, y una por partida si se
  financió con varias fuentes), todas con el mismo `domain`. No contar filas como "usos".
- Movimientos anteriores al cambio: el dominio ya estaba persistido en el ledger desde V146/V165,
  así que los consumos históricos con operación de IA lo muestran sin migración. Solo la apertura
  consolidada (HISTORICAL_CONSUMPTION / OPENING) y los movimientos sin IA quedan en `null`.

### Transición a la economía por partidas — OpenAPI 4.43.0 (2026-11-01)

Cambios aditivos de [ADR-031](../../00-gobierno-y-evolucion/adr/ADR-031-economia-creditos-por-partidas.md),
**sin habilitar** en ningún entorno. Lo que un consumidor actual debe tolerar desde ya:

- `PUT /admin/courses/{course_cohort_id}/ai-budget` conserva el total absoluto. En una cohorte
  MANAGED con aportes docentes aprobados, cambiar el total responde
  `409 economic_contract_upgrade_required` (ProblemDetail correlacionado, sin escrituras). La
  pantalla debe mostrarlo como "usar la gestión de contribuciones", nunca reintentar el PUT.
- El historial `GET .../ai-budget/students/{student_id}/credits` (`AiBudgetCredit.source`) suma el
  valor `MARKET_PURCHASE`. Un consumidor con enum cerrado debe aceptarlo (o mostrar un origen
  genérico) **antes** de que se habiliten compras; los orígenes anteriores no cambian.
- Las rutas nuevas `/api/llm/v2/credits/courses/{course}/**` ([contrato](../credit-economy.openapi.json))
  están apagadas (`llm.credits.http-enabled` ausente) y exigen capacidades de Identity que todavía
  no existen ([autorización](../credit-economy-authorization.md)). Mientras estén apagadas el
  servicio no monta sus controladores: no construir pantallas productivas contra ellas todavía.
- Antes de pasar una cohorte a MANAGED o aprobar aportes docentes, el frontend de administración
  debe distinguir contribución ADMIN y total agregado, usar el comando nuevo y manejar el 409. Sin
  esa evidencia de transición el backend rechaza la activación.

## Administración de Créditos — Asignaciones y recargas

Estos contratos de escritura son aditivos a los USD. Solo ADMIN o PROFESSOR con permiso de escritura de Courses sobre la cohorte pueden usarlos; STUDENT no. El destinatario debe ser alumno activo. La identidad y el permiso no se infieren del body. Todos requieren `Idempotency-Key` UUID. La escritura y la auditoría usan los comandos transaccionales existentes, incluidos el límite de la bolsa, concurrencia y protección contra reintentos. Un mismo UUID usado en rutas USD y Créditos con igual alumno, importe canónico y motivo devuelve el resultado original; con datos diferentes responde `409 idempotency_conflict`.

| Método y ruta (prefijo `/api/llm`) | Semántica | Body |
|---|---|---|
| `PUT /courses/{course_cohort_id}/ai-budget/students/{student_id}/credit-allocation` | Asignación **absoluta**; reemplaza el total anterior | `{"credits":"50000","reason":"Reparto autorizado"}` |
| `POST /courses/{course_cohort_id}/ai-budget/students/bulk/credit-allocation` | La misma asignación absoluta para cada alumno, atómica, hasta 500 | `{"student_ids":["7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10"],"credits":"50000","reason":"Reparto autorizado"}` |
| `POST /courses/{course_cohort_id}/ai-budget/students/{student_id}/top-ups/credits` | Recarga **incremental**; suma al total actual | `{"credits":"25000","reason":"Ampliación autorizada"}` |

`credits` es cadena de entero **positivo, múltiplo de 10**, sin signo, separadores, ceros iniciales ni fracciones. La política fija `1 USD = 100000 Créditos`; el dinero administrativo canónico admite cuatro decimales, por lo que 10 Créditos = USD 0.0001 es la menor escritura exacta. Un valor no representable, cero, negativo o superior a 9.999.999.999.990 Créditos se rechaza con `422 invalid_amount`; nunca se redondea. La proyección de lectura conserva ocho decimales USD internamente y tres decimales exactos en Créditos. Ninguna respuesta nueva de escritura contiene USD.

Ejemplo de asignación individual confirmada (UUID sintéticos):

```json
{"course_cohort_id":"c0a80101-0000-4000-8000-000000000001","student_id":"7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10","unit":"CREDITS","policy_version":"CREDITS_V1","allocated":{"credits":"50000","exact_credits":"50000.000"},"course_pool":{"total":{"credits":"100000","exact_credits":"100000.000"},"allocated":{"credits":"50000","exact_credits":"50000.000"},"available":{"credits":"50000","exact_credits":"50000.000"}}}
```

El bulk devuelve `items` con `student_id` y `allocated` por destinatario más la misma `course_pool`. Ejemplo completo con una cohorte y un destinatario sintéticos:

```json
{"course_cohort_id":"c0a80101-0000-4000-8000-000000000001","unit":"CREDITS","policy_version":"CREDITS_V1","items":[{"student_id":"7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10","allocated":{"credits":"50000","exact_credits":"50000.000"}}],"course_pool":{"total":{"credits":"100000","exact_credits":"100000.000"},"allocated":{"credits":"50000","exact_credits":"50000.000"},"available":{"credits":"50000","exact_credits":"50000.000"}}}
```

La recarga devuelve `id`, `source`, `course_cohort_id`, `student_id`, `unit`, `policy_version`, `delta`, `allocated`, `reason` y `created_at`; `id` y fecha se conservan en replay. Por ejemplo:

```json
{"id":"22222222-2222-4222-8222-222222222222","source":"PROFESSOR_TOP_UP","course_cohort_id":"c0a80101-0000-4000-8000-000000000001","student_id":"7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10","unit":"CREDITS","policy_version":"CREDITS_V1","delta":{"credits":"25000","exact_credits":"25000.000"},"allocated":{"credits":"75000","exact_credits":"75000.000"},"reason":"Ampliación autorizada","created_at":"2026-10-25T10:00:00Z"}
```

El resultado de asignación muestra la bolsa, **no** el saldo individual disponible después de consumos y reservas. Tras un `200`, refrescar el GET de Créditos de la vista correspondiente. `409 budget_exceeded` puede incluir `available_credits`, redondeado hacia abajo al múltiplo de 10 aceptado por la escritura (un `"0"` indica que con la bolsa actual no entra ningún importe escribible); `422 invalid_amount` por mínimo incluye `minimum_credits`, redondeado hacia arriba al siguiente múltiplo de 10 aceptado por la escritura (por ejemplo, un consumo de USD 0.00015000 informa `"20"`, no `"15"`). Las rutas USD conservan sus campos `*_usd`. `401/403` indican identidad o autoridad insuficiente; `503` indica Courses o persistencia/auditoría indispensables indisponibles. Todos los errores siguen `ProblemDetail`. La ruta histórica `GET .../credits` continúa devolviendo historia USD y no debe utilizarse como comando CREDITS_V1.

La nueva pantalla STUDENT consume exclusivamente estas proyecciones sin USD. Las rutas monetarias históricas continúan por compatibilidad; este incremento no constituye su retirada ni un cambio de permisos.

## API y roles

Todas las rutas llevan el prefijo `/api/llm` en Gateway. No inventar otro host ni acceder directamente al servicio.

| Método y sufijo | Autorización | Parámetros |
|---|---|---|
| GET /me/ai-consumption | Identidad propia humana o M2M Tutor confiable; estudiante activo en Courses | course_cohort_id obligatorio; from/to opcionales |
| GET /me/ai-consumption/history | Misma identidad propia y membresía | Cohorte; view MOVEMENTS o RESERVATIONS; from/to; cursor; limit |
| GET /admin/consumption/credit-policy | ADMIN humano o M2M administrativo existente; lectura auditada | Ninguno |
| GET /admin/consumption/credits | ADMIN, lectura auditada | course_cohort_id y student_id obligatorios; from/to opcionales |
| GET /admin/consumption/credits/history | ADMIN, lectura auditada | Cohorte y alumno; view MOVEMENTS, RESERVATIONS o EVENTS; fechas; cursor; limit; attempt_id/operation_id opcionales |
| GET /admin/consumption/calls | ADMIN, lectura física durable auditada | Fechas; course_cohort_id, attributed_user_id, financial_student_id, domain, provider, model, deployment_id, attempt_id, operation_id opcionales; cursor; limit |

Las llamadas STUDENT nunca admiten student_id. El sujeto procede de la identidad autenticada por Gateway, no de un UUID o rol fabricado por frontend. Se preservan scopes/delegación M2M del Tutor; consultar OpenAPI para la configuración real. No enviar tokens de servicios desde un navegador.

PROFESSOR conserva sus contratos monetarios y suma la proyección docente autorizada en esta sesión: créditos y USD de sus cohortes, con costo físico separado del cargo estudiantil. No accede a rutas ADMIN; ver la sección docente al final. La presentación ya está definida funcionalmente, pero su integración frontend/E2E sigue pendiente.

No se altera /admin/consumption/users ni su flag de privacidad. La nueva consulta financiera exige una cuenta explícita, no crea un listado global alternativo.

### Compatibilidad: contratos existentes, no proyecciones nuevas

| Ruta existente (mismo prefijo) | Uso y límite |
|---|---|
| /me/ai-budget, /me/ai-economic-balance | USD histórico; no usar para la nueva pantalla STUDENT |
| /courses/{course_cohort_id}/ai-budget/students/{student_id}/balance | Saldo USD ADMIN/docente propio, controles actuales |
| /courses/{course_cohort_id}/ai-budget/students/{student_id}/credits | Historial USD de asignaciones: su nombre antiguo no significa CREDITS_V1 |
| /courses/{course_cohort_id}/ai-budget/students/{student_id}/top-ups | POST monetario idempotente actual; no hay comando nuevo en este incremento |
| /courses/{course_cohort_id}/ai-consumption y variantes | Reportes docentes actuales, sin ampliación de permisos |
| /admin/consumption/summary, /providers, /domains, /timeseries | Informativos, no saldo financiero |
| /admin/consumption/users | Mantiene flag de privacidad y autorización actuales |
| /admin/consumption/credentials y fondos | Fondos declarados por proveedor/credencial, no crédito del alumno |
| /admin/gateway/usage y /calls | Buffer operativo no durable; distinto de /admin/consumption/calls |

Las APIs de modelos/deployments no son un CRUD de tarifas. La auditoría de calibración no es un historial económico general. Ninguna se reutiliza para inventar evidencia faltante.

### Fechas y límites

- Fechas ISO YYYY-MM-DD, UTC, desde inclusivo hasta día final inclusivo. Sin fechas: semántica de período de ConsumptionFilter vigente (mes actual hasta hoy).
- El período solo filtra estadísticas físicas en el resumen: **no recorta el saldo actual**.
- En historial, omitir ambas fechas consulta toda la historia reconstruible; si se envían, rige el período solicitado.
- Máximo 366 días por período explícito. Cursor keyset opaco; conservar exactamente cuenta, vista y filtros entre páginas.
- limit predeterminado 20, rango 1–100. Colecciones vacías devuelven 200 y items vacío.
- Filtros desconocidos son 422. Etiquetas físicas acotadas a 200 caracteres; UUID válidos. Todos se parametrizan.
- Se propagan X-Request-Id y traceparent según el contrato de Gateway. No registrar Authorization, claves, prompts o respuestas.

### Ejemplos de solicitudes

```http
GET /api/llm/me/ai-consumption?course_cohort_id=11111111-1111-4111-8111-111111111111&from=2026-10-01&to=2026-10-23
GET /api/llm/me/ai-consumption/history?course_cohort_id=11111111-1111-4111-8111-111111111111&view=MOVEMENTS&limit=20
GET /api/llm/admin/consumption/credits?course_cohort_id=11111111-1111-4111-8111-111111111111&student_id=22222222-2222-4222-8222-222222222222
GET /api/llm/admin/consumption/calls?financial_student_id=22222222-2222-4222-8222-222222222222&limit=20
```

El alumno nunca solicita el tercer ejemplo. En el cuarto, usuario atribuido físicamente y alumno financiero son filtros distintos y no intercambiables.

## Política accesible y conversión

GET /admin/consumption/credit-policy devuelve la política completa estable. Todos los resúmenes y páginas contienen policy con unit CREDITS, version CREDITS_V1, factor string 100000, exact_scale 3, rounding y explicación pedagógica. La proyección STUDENT no contiene source_unit USD, tarifas ni importes monetarios.

La consulta ADMIN de política registra `AI_CREDIT_POLICY_VIEWED` sobre el recurso estable
`ai-credit-policy` de la versión consultada, con identidad y correlación existentes. La auditoría
es obligatoria aunque la política sea constante: si falla, devuelve 503 sin exponer la política.

```text
exact_credits(x) = x_USD × 100000
```

Se agregan los importes monetarios exactos antes de convertir. Todos los importes y factores son strings decimales, nunca doubles. El formato USD administrativo conserva ocho decimales; exact_credits conserva tres. Los créditos enteros no tienen límite de un int/long: consumirlos como texto/decimal arbitrario.

| Campo | Redondeo de credits |
|---|---|
| available, incluso negativo | FLOOR, hacia menos infinito |
| allocated, consumed, reserved, top_ups | DOWN, hacia cero |
| historical_consumption, settled_consumption, settlement_adjustments, posted_delta | DOWN |
| debt, commitment_shortfall positivos | CEILING, hacia más infinito |

Ejemplo exacto -0.100 créditos: FLOOR produce -1, DOWN produce 0. Exacto -1.900: FLOOR -2, DOWN -1. Exacto +0.900: ambos 0. La deuda positiva de 0.100 muestra 1 con CEILING, nunca desaparece por truncamiento.

No sumar enteros redondeados para reconstruir totales. Pueden diferir del entero total. Un movimiento con entero 0 conserva magnitud y signo en exact_credits y direction. Ningún redondeo modifica admisión ni genera un cargo.

STUDENT Amount: `{"credits":"49999","exact_credits":"49999.900"}`.
ADMIN Amount añade `"usd":"0.49999900"`. Un importe no reconstruible es el objeto completo null, no ceros.

## Resumen: campos y ecuaciones

| Campo | Tipo y significado |
|---|---|
| course_cohort_id | UUID de cuenta autorizada |
| student_id | Solo ADMIN, UUID del alumno financiero |
| as_of | Instant UTC de la lectura observada |
| policy | Metadatos versionados; no autoridad de admisión |
| balance | allocated, consumed, reserved, available, debt, commitment_shortfall |
| recorded_totals | historical_consumption, settled_consumption, top_ups, settlement_adjustments |
| financial_quality | has_estimated_settlements, has_partial_settlements, pending_attempts, adjustment_breakdown_available, historical_coverage |
| availability | scope, budget_mode, initialization_status, status |
| physical_usage | Período y estadísticas de intentos atribuibles, nunca saldo de tokens |

```text
A = última asignación vigente (incluye recargas)
D = débito histórico conciliado de apertura
S = liquidaciones netas canónicas, incluidos ajustes y cargos FIXED confirmados
R = reservas activas canónicas

allocated = A
consumed = D + S
reserved = R
available = A - D - S - R
debt = max(D + S - A, 0)
commitment_shortfall = max(-available, 0)
```

top_ups suma incrementos explícitos ADMIN_TOP_UP/PROFESSOR_TOP_UP ya incluidos en A. No incluye inferencias de aumentos absolutos antiguos. Nunca volver a sumarlo al saldo.
settlement_adjustments expresa efecto neto en capacidad: positivo devuelve saldo, negativo aumenta gasto. Ya está incluido en S, no reaplicarlo.
Si el primer orden de evidencias no puede distinguirse por fecha, ese desglose es null y adjustment_breakdown_available=false; S sigue siendo correcto.

### Ejemplo de evolución

| Paso | Asignado USD | Consumido USD | Reservado USD | Disponible USD | Efecto contabilizado en créditos |
|---|---:|---:|---:|---:|---:|
| Inicial | .50 | 0 | 0 | .50 | +50000 |
| Recarga | .75 | 0 | 0 | .75 | +25000 |
| Reserva | .75 | 0 | .10 | .65 | null |
| Consumo .06 y liberación restante | .75 | .06 | 0 | .69 | -6000 |
| Ajuste devuelve .01 | .75 | .05 | 0 | .70 | +1000 |
| Ajuste aumenta .02 | .75 | .07 | 0 | .68 | -2000 |
| Evidencia tardía adicional .70 | .75 | .77 | 0 | -.02 | -70000; deuda 2000 |

La deuda es un estado derivado, no otro movimiento. La reserva liberada tampoco es recarga. La explicación de esta tabla es ADMIN/técnica; no renderizar columnas USD en STUDENT.

### Disponibilidad

scope es SYSTEM_PAID_ASSISTANCE. budget_mode OFF/OBSERVE/ENFORCE deriva de configuración vigente por cohorte.

| status | Interpretación |
|---|---|
| NOT_ENFORCED | El modo aplicado no impone este presupuesto |
| INITIALIZATION_REQUIRED | ENFORCE sin inicialización; GET no la crea |
| PENDING_COURSE_POOL | Inicialización pendiente por capacidad de bolsa |
| INSUFFICIENT_BUDGET | Disponible no supera el mínimo económico vigente |
| CHECK_ON_REQUEST | Hay capacidad preliminar; la solicitud aún debe cotizar/reservar |

No equivale a “todas las funciones disponibles”. No asegura precio elegible, proveedor sano, matrícula futura o capacidad para una petición concreta. Puede mostrarse entero cero y CHECK_ON_REQUEST si existe residuo monetario superior al mínimo; la próxima admisión sigue usando USD exactos.

## Tokens físicos, costo y calidad

physical_usage:
- from/to: fechas de estadísticas, independientes de as_of.
- recorded_attempts: cantidad de filas físicas atribuibles, no operaciones lógicas.
- tokens_in, tokens_out: long nullable; total completo null si falta cualquier componente. tokens_total null si cualquiera es desconocido.
- known_tokens_in/out/total: subtotales conocidos, no estimación de los faltantes.
- has_estimates: alguna evidencia ESTIMATED; has_legacy_usage: evidencia histórica LEGACY sin certificar.
- partial_attempts: solo uno de input/output conocido; unknown_attempts: ambos desconocidos.
- pending_attempts: hecho AUTHORIZED todavía no resuelto.

Se incluyen tutor, agent, rag y personalized_challenge del usuario/cohorte registrados. No se reconstruyen usuarios ausentes ni actividad anterior no atribuida. Moderación y tareas institucionales quedan fuera de estas estadísticas de asistencia. Los intentos personales atribuibles pueden aparecer físicamente sin un cargo estudiantil: USER no decide pagador.

Failover puede generar varios intentos físicos, incluso fallidos, cada uno con su evidencia. Replay de la misma operación no crea otro cargo. No calcular consumo financiero desde tokens, desde costos físicos totales ni desde asignación menos saldo.

Calidad financiera usa las últimas evidencias de liquidación estimadas/parciales, cantidad pendiente y cobertura histórica consolidada. La suma neta registrada no acredita que toda incertidumbre esté resuelta.

## Historial y reservas

Una página contiene cuenta autorizada, view, as_of, policy, items, coverage y next_cursor nullable.

| Campo de movimiento | Significado |
|---|---|
| id | Identidad estable con prefijo de origen; tratar como string opaco |
| kind | INITIAL_ALLOCATION, TOP_UP, ALLOCATION, HISTORICAL_CONSUMPTION, CONSUMPTION, ADJUSTMENT, RECONCILIATION o SETTLEMENT |
| occurred_at | Fecha persistida; no se fabrica una fecha histórica |
| direction | CREDIT, DEBIT, NONE o NOT_POSTED |
| posted_delta | Efecto sobre saldo contabilizado antes de reservas, nullable |
| reservation | Solo vista de reservas; original, current_held, released_amount=null, closed_at nullable, coverage y state |
| quality | Calidad realmente registrada; no aprobación de una tarifa |
| late | Evidencia posterior al cierre registrado de solicitud |
| related_attempt_id | Referencia propia nullable |
| domain | Exclusivo STUDENT (y PROFESSOR, ver Historial docente); string nullable, siempre presente. Dominio funcional de IA que originó el movimiento (OpenAPI 4.46.0) |
| origin | Exclusivo ADMIN: source, actor_id, related_operation_id, request_id, traceparent, cuando constan |

`domain` responde "en qué se usó": es el dominio que la operación de IA dejó persistido en el
ledger al reservar (`gateway_economic_operations.domain` para FIXED; para PROVIDER_COST, el del
intento físico en `ai_call_log` o el de la solicitud en `gateway_economic_requests`). Valores de
la lista cerrada del servicio, en snake_case: `tutor`, `agent`, `personalized_challenge`,
`evaluator`, `rag`, `moderation`, `generator`, `authoring`, `open_answer_grader`,
`practical_grader`, `platform`, o `unattributed` cuando el llamador no lo informó (es un dato
persistido, no una inferencia). Mostrar un texto genérico ante un valor desconocido: la lista
puede crecer. Es `null` en INITIAL_ALLOCATION, TOP_UP, ALLOCATION y en HISTORICAL_CONSUMPTION
(apertura consolidada sin llamadas identificables). No se infiere de textos, modelos ni fechas, y
no equivale a `kind`, `direction` ni a la fuente de financiación. Una liquidación tardía
(ADJUSTMENT) conserva el dominio del intento original; FIXED sigue siendo una sola fila por
operación aunque se haya financiado con varias partidas.

Una entrada interna delta_usd positiva aumenta gasto: posted_delta es su negativo. Primer asiento por intento es CONSUMPTION; revisiones posteriores identificables son ADJUSTMENT/RECONCILIATION. Fechas ambiguas permanecen SETTLEMENT. Las asignaciones absolutas se transforman en deltas mediante la secuencia completa antes de filtrar fechas.

El histórico de apertura se representa consolidado; no se inventan sus llamadas. FIXED se cobra una sola vez por operación confirmada, nunca repartido entre intentos.

RESERVATIONS expone REQUEST_ENVELOPE, ATTEMPT_RETENTION y FIXED_RESERVATION. posted_delta=null y direction=NOT_POSTED: no sumar reservas como consumo. Puede haber reservas cerradas; el importe retenido actual está en current_held. released_amount es null porque no existe un journal completo acreditable de liberaciones. No se promete available_after histórico ni reconstrucción de cambios no persistidos.

state distingue el tipo de evidencia: el sobre usa OPEN/CLOSED según su cierre persistido;
la retención usa HELD/NO_RETAINED_BALANCE según el importe vigente; FIXED conserva
HELD/EXPOSED/CONFIRMED/RELEASED del ledger. NO_RETAINED_BALANCE no prueba por sí solo
si hubo liberación o liquidación, ni que se conozca todo costo final. null significa
estado no acreditable. No convertir estos estados de lectura en nuevos asientos.

EVENTS es solo ADMIN: tipos de transición económica registrados, sin payloads libres. No sumar eventos y asientos como cargos distintos.

### Consistencia y paginación

Cada respuesta usa una transacción corta read-only REPEATABLE_READ y un snapshot MVCC. Courses se verifica antes; auditoría ADMIN obligatoria antes de responder. No hay locks de cohorte para reporting.

Keyset descendente fecha/id, con marca superior y vínculo a cuenta/vista/filtros. El cursor no es una credencial y no reemplaza SQL/autorización. No es un snapshot congelado entre páginas: escrituras o confirmaciones concurrentes pueden verse al refrescar. Reservas y llamadas son estados mutables observados, no journal de cada revisión. Reconsultar el resumen al refrescar, no reconstruirlo sumando páginas.

## Detalle físico ADMIN

/admin/consumption/calls consulta ai_call_log durable, no el buffer /admin/gateway/usage o /calls.

Cada item contiene attempt_id, occurred_at, provider, model, deployment_id, attempt_sequence, domain, course_cohort_id, attributed_user_id, credential_scope, usage, applied_price, physical_cost, financial_link, origin, outcome y attempt_state.

- usage: input_tokens/output_tokens nullable y quality real.
- applied_price: input_usd_per_1k/output_usd_per_1k, source y effective_from del snapshot aplicado. effective_to=null y verification_status=NOT_RECORDED si la aprobación/expiración no fue persistida. Nunca sustituir por tarifa actual.
- physical_cost: usd nullable y quality; CALCULATED no significa precio comercial verificado.
- financial_link: status, settlement_mode, financial_student_id, posted_student_charge nullable, settlement_count.
- LINKED significa cuenta estudiantil PROVIDER_COST; el agregado son liquidaciones netas ya contabilizadas, puede ser cero con evidencia pendiente.
- UNLINKED no equivale a gratuito/exento. LOGICAL_ONLY identifica FIXED no repartido. NON_STUDENT_ACCOUNT no implica cargo estudiantil.
- Los joins agregan liquidaciones separadamente: no multiplican tokens por revisiones.
- No se exponen claves, endpoint privado, configuración, claims, fingerprints, prompts o respuestas.

El caso conocido permite explicar tokens → snapshot → costo físico → liquidación → créditos. No todas las llamadas recorren toda esa secuencia y no todas corresponden al alumno. ADMIN puede filtrar el historial por intento/operación para profundizar, sin arrays anidados ilimitados.

## Ejemplos JSON completos y schemas

Fixtures sintéticos, sin tarifas propuestas para producción:

- [Resumen STUDENT](../examples/creditos/student-summary.json)
- [Resumen ADMIN equivalente](../examples/creditos/admin-summary.json)
- [Movimientos STUDENT](../examples/creditos/student-history.json)
- [Movimientos ADMIN](../examples/creditos/admin-history.json)
- [Reservas STUDENT](../examples/creditos/student-reservations.json)
- [Política ADMIN](../examples/creditos/admin-policy.json)
- [Detalle físico ADMIN, conocido y desconocido](../examples/creditos/admin-calls.json)

La tabla anterior define todos los campos; [OpenAPI](../llm-service.openapi.yaml) define los tipos requeridos, nulabilidad y respuestas ejecutables. Los tests validan ejemplos y serialización, no existe otro schema autónomo.

## Errores

Se usa ProblemDetail y el contrato común code/error/correlación:
- 401/403: identidad, delegación, scope, rol o membresía.
- 422: parámetros/cursor/vista/fechas inválidos.
- 503: Courses, base o auditoría indispensable no disponible; no datos parciales ni permiso implícito.
- 200 con items vacío: sin datos.
- 200 con cuenta UNINITIALIZED: GET no asigna crédito.
- Saldo insuficiente al consultar: 200 con availability, no 429.

429 ai_balance_exhausted y 503 ai_pricing_unavailable corresponden a operaciones que intentan invocar, no a la simple lectura. Mantener la explicación existente en [economía durable](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/economia-durable.md). Un frontend no reintenta automáticamente una invocación económica rechazada.

Ejemplo sintético de parámetro inválido (correlación y timestamp varían):

```json
{
  "type":"urn:tpi:llm:problem:invalid-parameter",
  "title":"Parámetro inválido",
  "status":422,
  "detail":"UUID inválido",
  "instance":"/api/llm/me/ai-consumption",
  "code":"VALIDATION_ERROR",
  "params":{"parameter":"course_cohort_id"},
  "errors":[{"field":"course_cohort_id","code":"VALIDATION_INVALID_VALUE","params":{"parameter":"course_cohort_id"}}],
  "timestamp":"2026-10-23T14:00:00Z",
  "request_id":"fixture-request",
  "error":"invalid_parameter",
  "parameter":"course_cohort_id"
}
```

Ejemplo sintético de auditoría indispensable no disponible:

```json
{
  "type":"urn:tpi:llm:problem:dependency-unavailable",
  "title":"Operación económica no disponible",
  "status":503,
  "detail":"No fue posible completar la operación económica de forma segura",
  "instance":"/api/llm/admin/consumption/credits",
  "code":"SERVICE_UNAVAILABLE",
  "params":{"dependency":"storage"},
  "errors":[],
  "timestamp":"2026-10-23T14:00:00Z",
  "request_id":"fixture-request",
  "error":"dependency_unavailable"
}
```

No usar title/detail para programar decisiones; usar status, code y extensiones contractuales. Un fallo de Courses o JDBC puede conservar un detalle distinto dentro del mismo contrato común.


## Más información — texto para el alumno

> Los créditos representan tu presupuesto de asistencia. No son los tokens que procesan los modelos. Se asignan al iniciar el uso según la configuración del curso; los responsables autorizados pueden ampliarlos.
>
> Cada solicitud puede utilizar modelos con consumos diferentes. Los tokens de entrada son lo que el modelo procesa; los de salida son lo que genera. Si se necesita un respaldo, puede haber varios intentos con consumo.
>
> Antes de usar IA se puede reservar parte de tu saldo. Una reserva no es gasto definitivo: lo no utilizado se libera cuando corresponde. Si falta información, una parte permanece pendiente; no significa que sea gratuita.
>
> La información posterior puede devolver créditos o aumentar el consumo. Una diferencia tardía excepcional puede dejar saldo negativo y limitar nuevos usos pagos. Al agotarse el saldo no se bloquean funciones institucionales como moderación o evaluación.
>
> Se muestran enteros: podés ver cero aunque quede una fracción pequeña. El detalle conserva los valores exactos. Los créditos usan una conversión oficial fija CREDITS_V1; el cálculo lo realiza el backend, no tu navegador.

Para ADMIN agregar la conversión oficial, fórmulas, precisión y distinción entre precio aplicado y aprobación del catálogo descritas arriba. La explicación STUDENT no necesita revelar USD.

## Verificación y límites de entrega

- [ ] STUDENT propio, dos alumnos/cohortes, manipulación de identidad rechazada.
- [ ] ADMIN humano/M2M permitido; PROFESSOR rechazado en rutas ADMIN.
- [ ] Cursos/auditoría fallidos: sin exposición.
- [ ] Inicialización/recargas/reservas/ajustes/deuda coinciden con ledger; GET sin escrituras.
- [ ] Falta de uso/precio preservada como null; FIXED no repartido; precios históricos conservados.
- [ ] Cursor/filtros/paginación bajo concurrencia y aislamiento.
- [ ] APIs monetarias anteriores sin regresión.
- [ ] Gate local y cobertura registrados; no confundir con E2E.
- [ ] En entorno autorizado: SHA desplegado, Gateway/Courses, datos sintéticos, aceptación frontend y E2E.

No se tocó frontend, servidor, flags ni precios. La conformidad anterior de las pantallas administrativas no acepta automáticamente estas rutas nuevas.

## Proyección PROFESSOR — ampliación funcional autorizada

El equipo confirmó durante la implementación que el profesor debe ver créditos **y USD** correspondientes a sus cohortes, globalmente y por alumno. Esto reemplaza la presentación docente pendiente de la versión inicial del plan. No modifica tarifas, pagadores, exclusiones, presupuesto ni permisos de escritura.

### Cuatro lecturas aditivas

Base: /api/llm/courses/{course_cohort_id}/ai-consumption/credits.

| Método y sufijo | DTO | Parámetros adicionales |
|---|---|---|
| GET base | ProfessorCreditSummary | from/to, granularity day/week/month (default day) |
| GET /students | ProfessorCreditStudentPage | from/to, granularity, cursor, limit |
| GET /students/{student_id} | ProfessorCreditStudent | from/to, granularity |
| GET /history | ProfessorCreditHistory | student_id opcional, view MOVEMENTS/RESERVATIONS, from/to, cursor, limit |

No se agrega un endpoint por gráfico. Resumen y detalle ya contienen dominios y evolución temporal. Los filtros temporales siguen afectando actividad física, no saldo actual; en historia filtran movimientos. Sin fechas, historia incluye todos los hechos reconstruibles.

ADMIN conserva acceso por sus contratos y puede consultar estas vistas de cohorte. PROFESSOR requiere autorización de lectura real en Courses, incluyendo el rol docente de solo lectura. can_write no es necesario para consultar y sigue siendo necesario para mutar presupuesto. STUDENT no accede.

La selección individual exige matrícula estudiantil activa confirmada por Courses: un UUID del frontend no prueba pertenencia. El histórico general conserva cuentas estudiantiles históricas de la cohorte; no acredita matrícula actual de todos sus titulares. No se abre /admin/consumption/** ni se envía origin/actor_id/request_id/traceparent a la proyección docente.

Cada lectura se audita antes de responder. Fallos de Courses o auditoría son seguros: no hay permiso implícito, datos parciales expuestos ni fallback a reportes globales.

### Información financiera y física

ProfessorCreditSummary:
- course_cohort_id, as_of y policy compartida.
- financial.student_accounts: cuentas con asignación o cuenta económica registrada, no tamaño del padrón.
- financial.balance: mismas seis magnitudes en USD, créditos enteros y exactos.
- financial.recorded_totals y financial_quality: mismas definiciones canónicas y nulabilidad.
- physical: totals, domains y timeseries; **todos los scopes GLOBAL/COURSE/USER y dominios realmente registrados**.

Las asignaciones y liquidaciones se agregan en USD antes de convertir. La deuda y commitment_shortfall del curso son la suma de esas magnitudes positivas por cuenta, antes del redondeo; no se compensa deuda de un alumno con el excedente de otro. El disponible agregado no promete que un alumno concreto pueda gastar.

ProfessorCreditStudent contiene student_id, balance, recorded_totals, financial_quality, availability y physical, con metadatos comunes. Para la misma cuenta/snapshot, los créditos coinciden con STUDENT y ADMIN. La estadística física docente incluye todos los dominios atribuibles al alumno en la cohorte, mientras la vista propia STUDENT conserva su estadística de asistencia. Esa diferencia no altera cargos.

physical.totals, y totals de cada grupo, contienen:
- usage: from/to, recorded_attempts, tokens completos nullable, subtotales conocidos y calidad según la definición anterior.
- costs.cost_usd: total nullable si falta el costo de algún intento.
- costs.known_cost_usd: subtotal registrado disponible; no completitud ni precio verificado.
- costs.reported_attempts: intentos con tokens REPORTED.
- costs.estimated_cost_attempts: costos marcados ESTIMATED.
- costs.unknown_cost_attempts: costos NULL.

domains y timeseries son listas de {key, totals}. Los dominios se agrupan desde ai_call_log, sin una lista estática incompleta; null conserva falta de atribución. Las series contienen períodos UTC **con hechos registrados**: no se simulan consumos en huecos. Las APIs anteriores siguen siendo útiles, pero sus totales de plataforma separan USER; esta nueva proyección completa declara la inclusión de todas las keys.

Costo físico de moderación/evaluación/ingesta puede existir sin débito estudiantil. No multiplicar por el factor para llamar a ese costo “créditos descontados”. El cargo financiero solo proviene del ledger, incluidos intentos fallidos/failover que efectivamente lo originaron.

### Listado, matrícula y cobertura

/students pagina candidatos de la unión de asignaciones, cuentas STUDENT y usuarios con consumo físico atribuido. **No requiere tener una asignación.** Tras cerrar la transacción SQL, Courses confirma cada estudiante antes de exponerlo. Los usuarios sin confirmación no se presentan como alumnos.

No existe en este incremento un contrato de padrón completo de Courses. Un alumno sin asignación, sin cuenta y sin hechos no aparecerá; el frontend puede completar su padrón mediante el contrato propio del equipo de Cursos, sin inventarlo aquí.

unconfirmed_candidates cuenta candidatos descartados de esa página. Puede haber items vacío y next_cursor no nulo: seguir paginando. El cursor avanza por candidatos, no por el número de alumnos visibles. No revela sus identidades descartadas. El orden es estable por UUID para este listado; la historia conserva fecha/id descendentes.

Las consultas se acotan a 100 candidatos y una transacción corta. No se mantienen transacciones abiertas durante las verificaciones de Courses. Las respuestas por página son snapshots, no una transacción abierta entre solicitudes.

### Historial docente

/history admite toda la cohorte o student_id verificado. Cada movimiento añade student_id y domain nullable; conserva id, kind, occurred_at, direction, posted_delta, reservation, quality, late y related_attempt_id. **No contiene el origen administrativo sensible.**

domain procede del intento físico enlazado a la operación y a la misma cohorte, o de la atribución persistida de la operación económica de esa cuenta. Esto permite explicar un cargo FIXED sin repartirlo entre intentos. Una asignación o apertura consolidada sin ese vínculo devuelve domain=null. No inferir dominio por nombre del modelo o por proximidad temporal.

MOVEMENTS y RESERVATIONS son vistas distintas. Una reserva no es un asiento; una deuda no crea otro cargo. EVENTS continúa exclusivo de ADMIN. El costo institucional sin enlace estudiantil solo aparece en physical, no se fabrica un movimiento de débito.

### Ejemplos completos

Todos son sintéticos; no son una tarifa ni un despliegue aprobado:

- [Resumen de cohorte y costos institucionales](../examples/creditos/professor-summary.json).
- [Alumno individual, costo físico distinto del cargo](../examples/creditos/professor-student.json).
- [Listado con un alumno sin asignación](../examples/creditos/professor-students.json).
- [Historia con dominio acreditado y asignación sin dominio](../examples/creditos/professor-history.json).
- [Reservas docentes sin doble cargo](../examples/creditos/professor-reservations.json).

### Matriz definitiva de consumo frontend

| Rol | Funcionalidad | Endpoint (tras /api/llm) | DTO | Estado | Permiso | Uso recomendado |
|---|---|---|---|---|---|---|
| STUDENT | Saldo y tokens propios | /me/ai-consumption | StudentCreditSummary | Nuevo implementado en rama | Identidad propia y matrícula | Pantalla sin USD |
| STUDENT | Movimientos/reservas | /me/ai-consumption/history | StudentCreditHistory | Nuevo implementado | Propio | Detalle paginado |
| PROFESSOR | Consumos plataforma actuales | /courses/{cohort}/ai-consumption, /domains, /timeseries | DTO de consumo existentes | Existente conservado | Courses lectura | Vistas anteriores, USER separado |
| PROFESSOR | Créditos globales y actividad completa | /courses/{cohort}/ai-consumption/credits | ProfessorCreditSummary | Nuevo implementado | Courses lectura | Panel de cohorte |
| PROFESSOR | Alumnos con métricas | .../credits/students | ProfessorCreditStudentPage | Nuevo implementado | Courses y matrícula de cada alumno | Tabla, sin exigir presupuesto previo |
| PROFESSOR | Detalle individual | .../credits/students/{student} | ProfessorCreditStudent | Nuevo implementado | Cohorte propia y alumno verificado | Créditos, USD, dominios, serie |
| PROFESSOR | Historia de cohorte/alumno | .../credits/history | ProfessorCreditHistory | Nuevo implementado | Cohorte; alumno opcional verificado | Movimientos y reservas |
| PROFESSOR | Asignación/recarga USD | /courses/{cohort}/ai-budget y rutas vigentes | DTO financieros existentes | Existente conservado | Escritura solo con can_write | Administración actual |
| ADMIN | Política completa | /admin/consumption/credit-policy | AdminCreditPolicy | Nuevo implementado | ADMIN y auditoría | Fórmula y unidades |
| ADMIN | Cuenta e historia | /admin/consumption/credits y /history | AdminCreditSummary/History | Nuevo implementado | ADMIN y auditoría | Transparencia financiera |
| ADMIN | Intentos durables | /admin/consumption/calls | CreditPhysicalCallPage | Nuevo implementado | ADMIN y auditoría | Tarifa aplicada/costo/cargo |
| ADMIN | Reportes anteriores | /admin/consumption/** ya existentes | DTO vigentes | Existente conservado | Reglas/flag actuales | Panel global anterior |

“Implementado” no significa mergeado ni integrado en frontend. No quedan propuestas docentes bloqueadas por presentación monetaria: esa decisión fue autorizada. Sí siguen pendientes aceptación de contratos, pantallas, despliegue y E2E real.
