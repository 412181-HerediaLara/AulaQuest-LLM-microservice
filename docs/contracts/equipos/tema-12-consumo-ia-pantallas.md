# Contrato de integración — `llm-service` (Tema 07) ↔ Backoffice (Tema 12): pantallas de consumo y costo de IA

> **Estado: PUBLICADO en el OpenAPI 3.7.0** (consumo, proveedores, dominios y evolución en 3.6.0; usuarios,
> bolsa y reparto en 3.7.0). Los endpoints de este documento están en el
> [OpenAPI vigente](../llm-service.openapi.yaml), que prevalece sobre este texto. Los ejemplos de
> [`../examples/consumo-ia/`](../examples/consumo-ia/README.md) siguen sirviendo para armar y probar las
> pantallas sin backend. Los puntos 🔴/🟡 que siguen abiertos los confirma Tema 12 (sección 8).

## 0. Quién es dueño de qué

### Aclaración económica posterior a #190/#205

El wire vigente no cambia en el cierre Sprint 3. consumed_usd agrega costos físicos conocidos,
no cargos lógicos; calls cuenta filas/intentos físicos. Un failover puede tener varios costos.
NULL significa costo desconocido: un subtotal numérico no garantiza que no haya otros costos.
Los tokens parciales aportan sus conteos conocidos sin inventar el contador ausente.

Franco puede integrar los endpoints existentes de resumen, dominios, evolución, usuarios
(sujeto a su flag de privacidad), bolsa/reparto y GET /admin/consumption/credentials de #205.
Fondos por credencial GLOBAL no incluyen las keys COURSE/USER ni sustituyen el presupuesto del curso.
Los endpoints históricos por proveedor y los nuevos por key no deben sumarse como dos bolsas.
Desde #215, consumo acepta ADMIN humano autenticado por Gateway. El camino histórico M2M
conserva servicio, scope, delegado y ADMIN. usage/calls tienen otra guarda: ver §2.1.
Las pruebas locales de identidad no acreditan transporte ni membresía reales del servidor.

Propuesta NO PUBLICADA para una coordinación posterior: calidad de costo, cantidad de intentos
desconocidos y resumen lógico separado de retenciones/cargos. No se agregan esos campos al
OpenAPI ni se cambian pantallas o permisos en este incremento.

| Pieza | Dueño | Nota |
|---|---|---|
| Medición persistente, consultas `/api/llm/admin/consumption/**`, bolsa y reparto de dinero, OpenAPI | **Tema 07** | Credenciales y adaptadores de proveedores son nuestros |
| **Código de las pantallas de consumo** | **Back Office / Tema 12** | Según coordinación con Lucho, implementado en features/admin/slices/17-ai-consumption; no se desarrolla desde llm-service |
| Montar las rutas en `admin.routes.ts`, tarjeta en el dashboard, spec de rutas, proxy de desarrollo | **Tema 12** | Una línea por ruta; lista cerrada en la sección 2 |
| Recibir el evento de techo mensual (slice `14-alerts`) | **Tema 12** | Opcional; solo si se aprueba el evento (sección 6) |
| Pantalla del **profesor** para repartir dinero | **Tema 07** | NO va en `/admin` (exige `editGlobalConfig`): vive en nuestro módulo `features/ai-tutor`. Ver sección 7 |
| Padrón y membresía de alumnos y docentes | Tema 02 | Ya existe; nuestro backend valida con `CourseMembershipPort` |
| Nombres de profesores y alumnos | Tema 01 | Guardamos solo el UUID; el front resuelve el nombre |
| Premios o subastas que acreditan dinero a un alumno | Market (Tema 09) | **Futuro, no ahora.** Solo queda previsto el origen del crédito (`source`) |

El frontend llama directamente al Gateway, sin atravesar backoffice-service, según coordinación
con Lucho. Tema 07 mantiene backend, contratos y medición; Franco coordina la prueba con Lucho.
No editamos sus slices, menús, capabilities ni rutas. Los pasos de montaje históricos de §2
no acreditan el estado del repositorio frontend ni tareas nuevas asignadas a Francisco.

## 1. Reglas generales

| Elemento | Regla |
|---|---|
| Transporte HTTP | Todo bajo `/api/llm/**`, exclusivamente por el API Gateway. **Opción recomendada: el front llama directo al Gateway, sin pasar por `backoffice-service`.** |
| Autenticación | Sesión del usuario por el Gateway. El Gateway inyecta `X-User-Id` y `X-User-Roles`; el navegador **nunca** los aporta ni se confían. Endpoints `/admin/**`: rol **ADMIN**. Endpoints `/courses/{id}/ai-budget/**`: docente activo del curso (validado contra Courses). `/me/**`: el propio alumno. 401 sin sesión, 403 sin el rol. |
| Trazabilidad | `traceparent` y `X-Request-Id` en cada request. El servicio devuelve `X-Request-Id`; `traceparent` se acepta y se registra (logs y auditoría) pero **no** se devuelve en la respuesta (comprobado contra el servicio local). |
| Idempotencia | `Idempotency-Key` (UUID) obligatorio en los `PUT`/`POST` marcados abajo: misma clave + mismo payload → mismo resultado, sin duplicar; misma clave + payload distinto → `409`. |
| Errores | RFC 7807 (`application/problem+json`): `type` con la forma `urn:tpi:llm:problem:<slug>`, más `title`, `status`, `detail`, `instance` y la extensión `error` (slug en snake_case). `400` cuerpo inválido, `401`, `403`, `404`, `409`, `422`, `503`. |
| Nombres de cable | `snake_case` en cuerpos, query y extensiones; enums en MAYÚSCULAS; path params como en el resto del contrato. |
| **Dinero** | **Siempre cadena decimal exacta, nunca número JSON:** `"0.10"`, `"16.7500"`. Moneda implícita USD (campos `*_usd`). Hasta 4 decimales; en el servidor `NUMERIC(12,4)` / `BigDecimal`. El cliente **no** hace aritmética con `number`: para mostrar usa la cadena; para graficar convierte solo en el momento de dibujar. |
| Filtros comunes | Toda lectura de consumo acepta `include_non_ai` (booleano, **por defecto `false`**), `from` y `to` (fecha ISO-8601 UTC, ambos inclusivos). Un valor inválido → `422`. |
| Cursos sin IA | Quedan fuera de totales, proveedores, dominios, evolución, usuarios y reparto salvo `include_non_ai=true`. El consumo sin curso (calibración, plataforma) no se filtra y se ve como `"PLATFORM"`. |
| Estimado | Los costos se calculan con los tokens de la respuesta del proveedor y la tabla de precios; pueden diferir de la factura. Toda respuesta de consumo trae `"estimated": true`. |
| Privacidad | Ningún endpoint devuelve prompts, respuestas, soluciones ni historial. La vista por usuario es solo ADMIN, auditada y separada del panel agregado. |

## 2. Qué hace Tema 12 (lista cerrada)

**Estado informado por Lucho:** pantallas, proxy `/api/llm` y rutas bajo `/admin/ai-consumption`
implementados. Capability/tarjeta del menú y entorno integrado por confirmar por Back Office.
La lista siguiente conserva el montaje original; no significa que falten las pantallas.

Cinco cambios, todos en el repo `2026-P4-FE/2026-PIV-TPI-FE`; ninguno toca `tpi-backoffice`.

| # | Dónde | Cambio | Esfuerzo |
|---|---|---|---|
| 1 | `src/app/features/admin/admin.routes.ts` | Agregar 5 rutas **dentro de los `children` del shell** (para que muestre las notificaciones ErrorApi), cada una con `canMatch: [permissionGuard('editGlobalConfig')]`. **Etapa 1:** `loadComponent: loadPlaceholder` con `data.sectionTitle`, porque nuestras páginas todavía no están en su repo. **Etapa 2** (cuando Tema 07 las porte, tarea G6): cambiar solo esa línea al componente real | ~30 min + 10 min |
| 2 | `src/app/features/admin/slices/07-admin-dashboard-shell/admin-dashboard-home.component.ts` | Una `NavigationCard` "Consumo de IA" → `/admin/ai-consumption`, capability `editGlobalConfig` | ~15 min |
| 3 | `src/app/features/admin/admin.routes.spec.ts` | **Etapa 1:** agregar los 5 paths a `PLACEHOLDER_ROUTES` (con su título) y a `ADMIN_ONLY_PATHS`. **Etapa 2:** moverlos de `PLACEHOLDER_ROUTES` a `REAL_ROUTE_PATHS` | ~15 min + 5 min |
| 4 | `proxy.conf.backoffice-gateway.cjs` (solo desarrollo) | Enrutar `/api/llm` al Gateway **antes** del fallback `/api` (ver brief) | ~10 min |
| 5 | Opcional, solo si se aprueba el evento | Consumir el aviso de techo en `14-alerts` | a definir |

**Opción II (no recomendada):** envolver nuestros endpoints en `tpi-backoffice` (un controller, un
cliente, DTO, tests y auditoría por endpoint). Es lo que la regla de Vertical Slice evita; solo si
Tema 12 lo exige por una razón que hoy no vemos.

**Dependencia de plataforma (no de Tema 12):** el Gateway solo enruta servicios de su *allowlist*
(`GATEWAY_ALLOWLIST`, con prefijo `/api/{servicio sin -service}`; el valor por defecto del repo es
`users-service` y se sobreescribe por entorno). `llm-service` debe figurar para que `/api/llm/**`
responda con el rol ADMIN en `X-User-Roles`. 🔴 Lo verificamos nosotros (tarea G4) antes de entregar.

### 2.1 Backend y decisiones S1/C1 (sin cambio de contrato)

Todos los paths llevan prefijo `/api/llm`. Esto acredita código, no despliegue ni frontend.

| Endpoint/función | Fuente / seguridad vigente | Consumidor / acción |
|---|---|---|
| GET /admin/consumption/summary, providers, domains, timeseries | ai_call_log, precios/fondos; ADMIN humano o M2M histórico | FE directo Gateway; subtotales físicos, no cargos |
| PUT /admin/consumption/providers/{provider_key}/funds | Fondo declarado por proveedor; append-only, misma guarda | FE ADMIN; no sumar fondos por key a esta bolsa |
| GET /admin/consumption/credentials | Consumo/fondos por credencial GLOBAL; misma guarda | FE previsto; COURSE/USER no son fondos GLOBAL |
| PUT /admin/consumption/credentials/{credential_id}/funds | Credencial GLOBAL activa; ADMIN | Mantener monto, motivo e idempotencia; no es saldo autorizante |
| GET /admin/consumption/users | ADMIN, flag privacidad OFF, auditoría previa, página máx. 100 | FE; rol inferido, sin nombres/contenido; no habilitar flag sin aprobación |
| PUT /admin/courses/{courseCohortId}/ai-budget | Bolsa versionada, ADMIN humano desde #215 o M2M histórico | FE; atomicidad y mínimos, sin cargo comercial |
| GET /admin/gateway/usage, calls | Buffer/contadores JVM, no SQL; require() M2M con scope/delegado | FE previsto, sesión humana sola incompatible; S1 pendiente |
| GET/PUT /admin/gateway/budget-policies | Autoridad operativa existente #177, ADMIN humano | No sustituye bolsa/ledger ni generaliza permisos |

**S1 — diseño pendiente de Seguridad:** una guarda específica para únicamente los dos GET
usage/calls podría aceptar principal humano autenticado ADMIN y delegar el caso de servicio
al require() existente, sin requisitos adicionales ni cambio en otras rutas. No reemplazarlo
ciegamente por requireConsumptionAdmin: alteraría el camino M2M. No se implementa aquí.
Antes de aprobar, verificar sanitización de X-Principal-Type/X-User-Id/X-User-Roles/X-Service-*
en Gateway, JWT validado allí, red privada LLM y bypass de workbench/bearer de pruebas apagados.
LLM confía en headers de esa frontera privada; MockMvc no acredita la infraestructura.
Tests requeridos tras aprobación: ADMIN solo en esos GET; alumno/profesor 403, anónimo 401;
M2M actual sin rol humano permitido; servicio/scope/delegado inválidos rechazados; navegador
con headers falsos reemplazados/rechazados por Gateway. Hoy se preservan permiso M2M y rechazo humano.

**C1 — propuesta aditiva NO PUBLICADA:** acordar con Franco/Lucho contadores de costo desconocido,
estimado, uso parcial y pendientes, más un resumen lógico separado. No agregar campos ni rutas.
consumed_usd/calls/saldos mantienen su significado; un subtotal cero no convierte cada costo NULL
en cero. Ni precios estimados ni fondos declarados son autoridad presupuestaria o monetaria.

### 2.2 Prueba integrada con Lucho y Franco

Precondiciones: entorno no productivo autorizado, versión backend identificada, rutas vía
Gateway, usuarios sintéticos ADMIN/alumno sin compartir tokens, cohortes con modo IA conocido,
fechas UTC acordadas y keys de prueba configuradas por su responsable. Observación durable y
vista por usuario solo se habilitan allí con autorización; charging permanece OFF. Sin aprobación
de privacidad, users debe dar 404. No pedir ni guardar JWT/API keys.

| Caso | Ejecución / datos | Resultado | Dueño y alcance |
|---|---|---|---|
| ADMIN Gateway | summary/providers/domains/timeseries con sesión humana | 200, schema y request id, sin servicio inventado | Lucho + Franco/LLM; local MockMvc, transporte requiere Infra |
| Alumno/anónimo | Mismas rutas; intento de headers falsos | 403/401 según frontera; sin datos | LLM guardas locales; Seguridad/Infra sanitización real |
| ADMIN proxy dev | /api/llm → Gateway, misma sesión | Igual al directo; no apuntar al puerto privado LLM | Lucho/Infra; entorno integrado |
| Consumo de prueba | Éxito, failover y fallo controlados; curso/usuario identificados | Una fila por despacho, calls múltiples en failover, subtotal verificable | LLM coteja SQL; FE filtros/tablas; sin mostrar contenido |
| Proveedor/keys | Dos GLOBAL, más uso COURSE/USER | Totales físicos sin duplicar; fondos GLOBAL separados de proveedor | Picco configura; LLM/FE contrastan |
| Bolsa de curso | ADMIN fija total/motivo; reducción imposible y entrada inválida | 200/422 y auditoría; sin cobrar ni alterar repartos | LLM PostgreSQL local; Franco/Lucho integrado |
| Usuarios | Flag aprobado, role/curso/page/size, fallo sintético de auditoría | Solo ADMIN; límites; falla cerrada; OFF da 404 | LLM local; FE no decide habilitación |
| Gateway | M2M con scope/delegado y ADMIN humano | M2M 200; humano rechazado hasta S1; buffer distinto de histórico | LLM tests + Seguridad/Infra identidad real |
| Errores | Fechas invertidas, size inválido, replay cruzado, DB caída sintética | ProblemDetail, sin duplicación ni secretos | LLM tests; FE presentación de errores |

Sin entorno integrado puede terminar código/tests locales, pero no declararse E2E comprobado.
LLM_BUDGET_ALERT requiere consumidor confirmado. SCORE_CALCULATED/SCORE_DEFERRED, calibración
institucional/por curso y cliente HTTP de #194 corresponden a Calibración, no a consumos.

## 3. Rutas del front y pantallas

Subnavegación bajo `/admin/ai-consumption/`:

| Ruta (hijo del shell) | Página | Endpoint |
|---|---|---|
| `ai-consumption` | `AiConsumptionSummaryPageComponent` — USD del mes, % del techo, proyección, saldo total | `summary` |
| `ai-consumption/providers` | `AiConsumptionProvidersPageComponent` — aportado, consumido y restante por proveedor; carga de fondos | `providers` |
| `ai-consumption/domains` | `AiConsumptionDomainsPageComponent` — ranking y detalle por dominio | `domains` |
| `ai-consumption/timeseries` | `AiConsumptionTimeseriesPageComponent` — día / semana / mes, total y por dominio, con proyección | `timeseries` |
| `ai-consumption/users` | `AiConsumptionUsersPageComponent` — profesores y alumnos: asignado, consumido, restante; el ADMIN fija el total del curso | `users`, `ai-budget` |

Componentes del UI Kit `@2026-p4-fe/ui` por pantalla: Resumen → `generic-stat` (con `of` y `bar`),
`generic-callout`; Proveedores → `generic-card`/`generic-stat`, `generic-badge`; Dominios →
`generic-table`, `generic-chart type="donut"`; Evolución → `generic-segmented`, `generic-select`,
`generic-chart type="line"`; Usuarios → `generic-tabs`, `generic-table`, `generic-input`,
`generic-pagination`; estados → `generic-spinner`, `generic-skeleton`, `generic-empty-state`,
`generic-callout`. Referencia de diseño: `features/courses/pages/cohort-roster-page`.

## 4. Endpoints

Todos con `traceparent` y `X-Request-Id`. `from`, `to`, `include_non_ai` aplican a las lecturas
de consumo. Ejemplos completos en [`../examples/consumo-ia/`](../examples/consumo-ia/README.md).

### 4.1 Resumen — `GET /api/llm/admin/consumption/summary` (ADMIN)

```json
{
  "period": { "from": "2026-10-01", "to": "2026-10-10" },
  "include_non_ai": false,
  "month": {
    "month": "2026-10", "cost_usd": "5.0000", "calls": 412,
    "tokens_in": 183200, "tokens_out": 61400,
    "ceiling_usd": "20.0000", "ceiling_used_pct": "25.00",
    "projected_close_usd": "15.5000", "is_partial": true
  },
  "balance": { "funded_usd": "60.0000", "consumed_usd": "18.2500", "remaining_usd": "41.7500" },
  "estimated": true
}
```

### 4.2 Proveedores

- `GET /api/llm/admin/consumption/providers` (ADMIN) → lista; **omite proveedores sin uso**.
  `live_status`: `LIVE` (crédito consultado en vivo) o `DECLARED_ONLY` (proveedor sin consulta o
  caído: se devuelve el saldo declarado, **nunca un 5xx por eso**).
- `PUT /api/llm/admin/consumption/providers/{provider_key}/funds` (ADMIN, `Idempotency-Key`):
  cuerpo `{ "amount_usd": "20.0000", "reason": "Recarga octubre" }` → `200` con el ítem actualizado.
  `amount_usd` es el **total aportado vigente**; cada llamada agrega una fila append-only con autor y
  motivo. 🟡 Semántica "total vigente vs. incremento" a confirmar (sección 8).

Ítem:

```json
{
  "provider_key": "openrouter", "display_name": "OpenRouter",
  "funded_usd": "20.0000", "consumed_usd": "3.2500", "remaining_usd": "16.7500",
  "live_status": "LIVE",
  "live_credit": { "remaining_usd": "16.4000", "checked_at": "2026-10-10T14:03:11Z" },
  "last_funds_update": { "by": "3f1c0a52-7a4e-4f7e-9b6d-5d0c2a1b9e11", "at": "2026-10-01T09:00:00Z" }
}
```

### 4.3 Dominios

- `GET /api/llm/admin/consumption/domains` (ADMIN) → ordenado por `cost_usd` descendente.
- `GET /api/llm/admin/consumption/domains/{domain}` (ADMIN) → detalle con modelos, latencia y errores.

Dominios (lista cerrada, 🟡 a confirmar con PO): `tutor`, `agent`, `personalized_challenge`,
`evaluator`, `rag`, `moderation`, `generator`, `open_answer_grader`, `platform`. Un dominio fuera de
la lista → `404`. Llamadas anteriores al registro persistente se agrupan como `unattributed`.

Ítem de la lista:

```json
{ "domain": "tutor", "calls": 301, "tokens_in": 120400, "tokens_out": 40100,
  "cost_usd": "3.1000", "avg_cost_per_call_usd": "0.0103", "errors": 4, "error_rate_pct": "1.33" }
```

### 4.4 Evolución — `GET /api/llm/admin/consumption/timeseries` (ADMIN)

Parámetros: `granularity=day|week|month` (obligatorio), `domain` (opcional). Períodos en **UTC**,
semana ISO (lunes a domingo). Los períodos sin consumo vienen con cero, sin huecos. Rango máximo
12 meses (`422` si se excede). Mes o semana en curso: `is_partial: true`.

```json
{
  "granularity": "week", "timezone": "UTC", "domain": null, "estimated": true,
  "points": [
    { "period_start": "2026-09-28", "period_end": "2026-10-04", "cost_usd": "1.8000",
      "calls": 150, "tokens_in": 70000, "tokens_out": 24000, "is_partial": false }
  ]
}
```

### 4.5 Usuarios — `GET /api/llm/admin/consumption/users` (solo ADMIN)

Parámetros: `role=PROFESSOR|STUDENT` (obligatorio), `course_cohort_id` (opcional), `page`, `size`
(tope de tamaño). Devuelve solo UUID: el nombre lo resuelve el front con Tema 01.

```json
{
  "role": "STUDENT", "estimated": true,
  "items": [
    { "user_id": "7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10",
      "course_cohort_id": "c0a80101-0000-4000-8000-000000000001",
      "allocated_usd": "2.0000", "consumed_usd": "0.4500", "remaining_usd": "1.5500",
      "calls": 38, "tokens": 9100 }
  ],
  "course_pools": [
    { "course_cohort_id": "c0a80101-0000-4000-8000-000000000001",
      "total_usd": "10.0000", "allocated_usd": "6.4000", "available_usd": "3.6000" }
  ],
  "page": { "number": 0, "size": 20, "total_items": 1, "total_pages": 1 }
}
```

Cada consulta queda en la auditoría (quién, cuándo, con qué filtros; no el resultado).

### 4.6 Bolsa del curso y reparto

| Endpoint | Quién | Cuerpo / respuesta |
|---|---|---|
| `PUT /api/llm/admin/courses/{course_cohort_id}/ai-budget` | ADMIN | `{ "total_usd": "10.0000", "reason": "..." }` → `CourseAiBudget` (versionado) |
| `GET /api/llm/courses/{course_cohort_id}/ai-budget` | docente del curso | `CourseAiBudget` |
| `GET /api/llm/courses/{course_cohort_id}/ai-budget/students` | docente del curso | lista de `StudentAiBudget` (solo UUID) |
| `PUT /api/llm/courses/{course_cohort_id}/ai-budget/students/{student_id}` | docente del curso, `Idempotency-Key` | `{ "allocated_usd": "0.10", "reason": "..." }` |
| `POST /api/llm/courses/{course_cohort_id}/ai-budget/students/bulk` | docente del curso, `Idempotency-Key` | `{ "student_ids": ["..."], "allocated_usd": "0.10", "reason": "..." }` |
| `GET /api/llm/me/ai-budget?course_cohort_id=` | el propio alumno | `StudentAiBudget` propio (solo el endpoint; su pantalla llega con la Fase 2) |

`allocated_usd` es el **monto asignado total** a ese alumno (valor absoluto, idempotente); los
botones "+0,10", "+0,50" y "+1" los calcula el cliente. Reglas: no menor a lo ya consumido por ese
alumno (`422`, con `minimum_usd`); la suma de lo asignado nunca supera `total_usd` (`409`, con
`available_usd`); decimales hasta 4; el docente solo ve sus cohortes. La operación masiva es
atómica: o se aplican todos o ninguno. En la **Fase 1 el reparto es informativo**: un alumno que
gasta todo se muestra, **no se corta el uso** (`enforcement: "INFORMATIVE"`). El corte es la Fase 2,
detrás de un interruptor apagado por defecto.

```json
{
  "course_cohort_id": "c0a80101-0000-4000-8000-000000000001",
  "total_usd": "10.0000", "allocated_usd": "6.4000", "available_usd": "3.6000",
  "consumed_usd": "1.4500", "version": 3, "enforcement": "INFORMATIVE",
  "updated_by": "3f1c0a52-7a4e-4f7e-9b6d-5d0c2a1b9e11", "updated_at": "2026-10-10T13:50:00Z"
}
```

Cada crédito es una fila append-only con `source` (hoy `ADMIN_POOL` y `PROFESSOR_ASSIGNMENT`),
autor, motivo y clave de idempotencia. Queda previsto, **sin implementar**, un origen futuro
(`MARKET_PRIZE`, `MARKET_AUCTION`) con un contrato servicio a servicio propio.

## 5. Errores

| Caso | HTTP | `error` (extensión) | Datos extra |
|---|---|---|---|
| Sin sesión | 401 | `unauthorized` | — |
| Sin rol ADMIN / curso ajeno / destinatario no alumno | 403 | `forbidden` | — |
| Proveedor, dominio, curso o alumno inexistente | 404 | `not_found` | — |
| La suma asignada excede la bolsa | 409 | `budget_exceeded` | `available_usd` |
| `Idempotency-Key` reutilizada con otro payload | 409 | `idempotency_conflict` | — |
| Monto negativo, con más de 4 decimales o menor a lo consumido | 422 | `invalid_amount` | `minimum_usd` si aplica |
| Parámetro inválido (`granularity`, `role`, rango, `include_non_ai`) | 422 | `invalid_parameter` | `parameter` |
| Dependencia caída (Courses, base) | 503 | `dependency_unavailable` | `retry_after` |

Una falla de la consulta en vivo de un proveedor **no** es un error: devuelve `DECLARED_ONLY`.

## 6. Evento de techo mensual (opcional, no vigente)

Aviso informativo al cruzar el 70, 90 y 100 % del techo mensual, **una sola vez por umbral y por
mes**; no corta nada. Propuesto como `llm.budget_threshold_reached` en `llm.events`, con el envelope
de plataforma. Cambiar el AsyncAPI requiere aprobación explícita de Tema 07; no se implementa hasta
entonces. El payload no lleva usuarios ni contenido.

## 7. Pantalla del profesor (fuera de `/admin`)

Ruta `ai-tutor/budget/:courseCohortId` en nuestro módulo `features/ai-tutor`, con una capability de
PROFESSOR **ya existente**; no se agrega ninguna a `core/services/permissions.service.ts` y no se
toca `app.routes.ts`. Arriba, tres `generic-stat` (total, asignado, disponible, con `bar`); debajo,
el padrón de Tema 02 con búsqueda por nombre, legajo o correo (filtro en el cliente: ≤ ~180
alumnos), columnas asignado / consumido / restante, campo de monto con paso 0,01, botones rápidos y
selección múltiple para "asignar el mismo monto a todos los visibles". Entrada opcional "Repartir
dinero de IA" en la navegación del profesor de la cohorte: una línea de **Tema 02**; sin ella se
llega por URL o desde el tutor.

## 8. Puntos abiertos (a confirmar con Tema 12)

| # | Punto | Estado |
|---|---|---|
| 1 | Que `llm-service` esté en el `GATEWAY_ALLOWLIST` del entorno y que el rol ADMIN llegue en `X-User-Roles` por `/api/llm/**` (lo verifica Tema 07, tarea G4; procedimiento y riesgo en la sección 13). | 🟢 Verificado 2026-10-17: el front desplegado llega a `llm-service` por el Gateway como `X-Principal-Type: user` con ADMIN |
| 2 | Ir directo al Gateway (recomendado) en vez de `backoffice-service`, que es como pasan hoy las otras pantallas LLM. Antes el servicio solo aceptaba un servicio con id `backoffice-service` y la sesión ADMIN recibía 401 (sección 13). | 🟢 Directo al Gateway: desde el PR 215 el servicio acepta también al usuario ADMIN |
| 3 | Ubicación exacta de nuestros archivos dentro de `features/admin/` y nombre de la tarjeta/ícono (sección 12). | 🟡 A acordar en G5 |
| 4 | Semántica de `PUT .../funds`: total vigente o incremento. | Implementado como total vigente en el OpenAPI 3.6.0; falta la firma de producto |
| 5 | Lista cerrada de dominios y la etiqueta `unattributed` para llamadas anteriores al registro. | 🟡 A confirmar con PO |
| 6 | Evento de techo mensual: si Tema 12 lo quiere y qué haría al recibirlo. | 🟡 Opcional |
| 7 | Publicación de los endpoints en el OpenAPI (aprobación de Tema 07). | ✅ Publicados en el OpenAPI 3.6.0 y 3.7.0 |

## 9. Brief para el agente de código de Backoffice (copiable)

> Pegá esta sección completa como prompt. Es autocontenida. Se aplica en **dos etapas**: la 1 se puede
> hacer hoy; la 2 espera a que Tema 07 entregue sus páginas.

**Objetivo.** En el repo `2026-P4-FE/2026-PIV-TPI-FE`, montar la navegación de "Consumo de IA" de Tema 07
dentro de la zona de administración, haciendo **solo** los cambios de abajo. Las páginas, el servicio HTTP y
los modelos los entrega Tema 07 en `src/app/features/admin/pages/ai-consumption/` (carpeta suya: no la
edites ni la crees).

**Por qué dos etapas.** Esas páginas **todavía no existen en tu repo**. Si importás componentes que no están,
el build y `admin.routes.spec.ts` fallan. Por eso la etapa 1 usa el placeholder compartido
(`loadPlaceholder`) que ya usa el equipo para rutas pendientes, y la etapa 2 cambia solo esa línea.

**Contexto.**
- Los endpoints son `/api/llm/admin/consumption/**` y están publicados en el OpenAPI 3.7.0 del repo
  `2026-P4-BE/tpi-llm`; mientras no tengas el backend, trabajá contra los ejemplos de
  `docs/contracts/examples/consumo-ia/`. Como referencia visual de las pantallas sirve la demo
  `labs/html/consumo-ia-demo` de ese repo (`scripts/up.sh local consumo-ia-demo`).
- Dinero siempre como cadena decimal; nunca `number`.
- Angular: standalone, signals, `OnPush`, `inject()`, control flow nativo, `@2026-p4-fe/ui`.
- Convención ya existente en `admin.routes.ts`: cada dueño solo cambia el `loadComponent` de su línea.

### Etapa 1 — hoy (no depende de Tema 07)

**Cambio 1 — `src/app/features/admin/admin.routes.ts`.** Dentro de `children` del shell
(`path: ''` con `BackofficeShellComponent`), antes de los redirects legacy, agregá:

```ts
// ai-consumption (Tema 07, consumo y costo de IA; ADMIN-only). Placeholder hasta que Tema 07 entregue sus páginas.
{
  path: 'ai-consumption',
  canMatch: [permissionGuard('editGlobalConfig')],
  loadComponent: loadPlaceholder,
  data: { sectionTitle: 'Consumo de IA' },
},
{
  path: 'ai-consumption/providers',
  canMatch: [permissionGuard('editGlobalConfig')],
  loadComponent: loadPlaceholder,
  data: { sectionTitle: 'Consumo de IA: proveedores' },
},
{
  path: 'ai-consumption/domains',
  canMatch: [permissionGuard('editGlobalConfig')],
  loadComponent: loadPlaceholder,
  data: { sectionTitle: 'Consumo de IA: dominios' },
},
{
  path: 'ai-consumption/timeseries',
  canMatch: [permissionGuard('editGlobalConfig')],
  loadComponent: loadPlaceholder,
  data: { sectionTitle: 'Consumo de IA: evolución' },
},
{
  path: 'ai-consumption/users',
  canMatch: [permissionGuard('editGlobalConfig')],
  loadComponent: loadPlaceholder,
  data: { sectionTitle: 'Consumo de IA: usuarios' },
},
```

**Cambio 2 — `src/app/features/admin/slices/07-admin-dashboard-shell/admin-dashboard-home.component.ts`.**
Agregá un ítem al arreglo `navCards` (no cambies los existentes):

```ts
{
  title: 'Consumo de IA',
  description: 'Dólares por proveedor, dominio y usuario, con evolución y proyección del mes.',
  route: '/admin/ai-consumption',
  icon: 'folder', // cualquier GenericIconName vigente; ajustalo si preferís otro
  tone: 'gold',
  badgeText: 'Consumo IA',
  capability: 'editGlobalConfig',
},
```

**Cambio 3 — `src/app/features/admin/admin.routes.spec.ts`.**
- Agregá a `PLACEHOLDER_ROUTES` (path y título, **iguales** a los de `data.sectionTitle`):
  `['ai-consumption', 'Consumo de IA']`, `['ai-consumption/providers', 'Consumo de IA: proveedores']`,
  `['ai-consumption/domains', 'Consumo de IA: dominios']`,
  `['ai-consumption/timeseries', 'Consumo de IA: evolución']`,
  `['ai-consumption/users', 'Consumo de IA: usuarios']`.
- Agregá los mismos 5 paths a `ADMIN_ONLY_PATHS` (el spec comprueba que un ADMIN entra y un GESTOR va a
  `/dashboard`).

**Cambio 4 — `proxy.conf.backoffice-gateway.cjs` (solo desarrollo).** El archivo base
`proxy.conf.json` **no** tiene clave `/api/llm` y su fallback `"/api"` es la última entrada: si solo
agregás `'/api/llm'` con el spread, quedará **después** del fallback y nunca matcheará. Reemplazá el
`module.exports` final por:

```js
const { '/api': apiFallback, ...rest } = base;

module.exports = {
  ...rest,
  '/api/users': toGateway(),
  '/api/backoffice': toGateway(),
  '/api/llm': toGateway(),
  // The /api fallback stays last so it does not shadow the routes above.
  '/api': apiFallback,
};
```

**Definición de terminado de la etapa 1.**
- `npm run lint`, `npm test -- --watch=false --browsers=ChromeHeadless` y
  `npm run build -- --configuration=production` pasan.
- `/admin` muestra la tarjeta "Consumo de IA" solo con `editGlobalConfig`; cada una de las 5 rutas abre el
  placeholder con su título; con un rol sin esa capability la tarjeta no aparece y la ruta redirige.
- Una llamada a `/api/llm/...` por el perfil del Gateway llega al Gateway (no al `/api` genérico).

### Etapa 2 — cuando Tema 07 avise que sus páginas están en `pages/ai-consumption/`

**Cambio 5 — `admin.routes.ts`.** En cada una de las 5 rutas, reemplazá **solo** el `loadComponent`
(conservá `canMatch` y `data`):

| Ruta | `loadComponent` |
|---|---|
| `ai-consumption` | `import('./pages/ai-consumption/pages/summary-page/summary-page.component').then(m => m.AiConsumptionSummaryPageComponent)` |
| `ai-consumption/providers` | `import('./pages/ai-consumption/pages/providers-page/providers-page.component').then(m => m.AiConsumptionProvidersPageComponent)` |
| `ai-consumption/domains` | `import('./pages/ai-consumption/pages/domains-page/domains-page.component').then(m => m.AiConsumptionDomainsPageComponent)` |
| `ai-consumption/timeseries` | `import('./pages/ai-consumption/pages/timeseries-page/timeseries-page.component').then(m => m.AiConsumptionTimeseriesPageComponent)` |
| `ai-consumption/users` | `import('./pages/ai-consumption/pages/users-page/users-page.component').then(m => m.AiConsumptionUsersPageComponent)` |

**Cambio 6 — `admin.routes.spec.ts`.** Mové los 5 paths de `PLACEHOLDER_ROUTES` a `REAL_ROUTE_PATHS`
(siguen en `ADMIN_ONLY_PATHS`). Opcional: agregarlos a `SLICE_SCREENS` con su componente.

**Definición de terminado de la etapa 2.** Lint, tests y build en verde, y cada ruta carga su página real
con datos del endpoint (o de los ejemplos de `docs/contracts/examples/consumo-ia/`).

### Restricciones (valen para las dos etapas)
- No edites `app.routes.ts`, `core/services/permissions.service.ts` ni ningún slice existente.
- No toques `tpi-backoffice`, `tpi-api-gateway` ni `proxy.conf.json`.
- No agregues dependencias ni capabilities.
- No crees ni edites la carpeta `pages/ai-consumption/`: es de Tema 07 y se porta desde `labs/`.
- Cada cambio va en su propio commit con formato Conventional Commits y asunto en inglés.

## 10. Ficha para el Taiga de Backoffice (para pegar; no la creamos en su grupo)

### Historia

**Asunto:** `GXX — Montar las pantallas de consumo y costo de IA de Tema 07 en la zona de administración` (reemplazar `GXX` por el número de grupo de Backoffice)

- **Como:** administrador de la plataforma
- **Quiero:** una tarjeta "Consumo de IA" en el panel de administración que abra las pantallas de consumo por proveedor, dominio, evolución y usuario
- **Para:** controlar cuánto cuesta la IA y quién la consume desde un solo lugar

**Notas:** las pantallas, el servicio HTTP y los modelos son de Tema 07; Backoffice solo monta rutas,
tarjeta, spec y proxy de desarrollo. Los endpoints están publicados en el OpenAPI 3.7.0. Se hace en dos
etapas: primero con el placeholder compartido y, cuando Tema 07 porta sus páginas, se cambia el
`loadComponent`; se prueba con los ejemplos y, cuando esté verificado el Gateway (sección 13), con sesión
real. Solo ADMIN (`editGlobalConfig`).

**Criterios de aceptación**
- [ ] **CA1:** `/admin` muestra la tarjeta "Consumo de IA" solo con `editGlobalConfig`.
- [ ] **CA2:** las cinco rutas de `ai-consumption` cargan dentro del shell (con el placeholder en la etapa 1 y con la página real en la etapa 2) y muestran las notificaciones de error.
- [ ] **CA3:** el spec de rutas incluye los cinco paths (en `PLACEHOLDER_ROUTES` y `ADMIN_ONLY_PATHS` en la etapa 1; en `REAL_ROUTE_PATHS` en la etapa 2) y pasa.
- [ ] **CA4:** en desarrollo, `/api/llm/**` llega al API Gateway con sesión real.
- [ ] **CA5 (negativo):** un rol sin `editGlobalConfig` no ve la tarjeta y la ruta redirige.
- [ ] **CA6 (negativo):** no se modifica ningún slice, capability ni backend existente.

**Prioridad / puntos sugeridos:** Should / 2.

### Tareas (≤ 1 jornada)

| # | Etapa | Asunto | Tipo | Horas | Trazabilidad |
|---|---|---|---|---|---|
| 1 | 1 | Montar las cinco rutas de consumo de IA en `admin.routes.ts` con el placeholder y `permissionGuard('editGlobalConfig')` | frontend | 1 | CA2, CA5 |
| 2 | 1 | Agregar la tarjeta "Consumo de IA" al `AdminDashboardHomeComponent` | frontend | 1 | CA1, CA5 |
| 3 | 1 | Agregar los cinco paths a `PLACEHOLDER_ROUTES` y `ADMIN_ONLY_PATHS` en `admin.routes.spec.ts` | testing | 1 | CA3 |
| 4 | 1 | Enrutar `/api/llm` al Gateway antes del fallback en `proxy.conf.backoffice-gateway.cjs` | configuración | 1 | CA4 |
| 5 | 2 | Cambiar el `loadComponent` de las cinco rutas a las páginas de Tema 07 y mover los paths a `REAL_ROUTE_PATHS` | frontend | 1 | CA2, CA3 |

## 11. Criterios de aceptación del paquete

- [ ] El contrato lista dueños, lista cerrada de cambios, endpoints con DTO snake_case, autenticación y errores.
- [ ] Hay un ejemplo por endpoint, de éxito y de error (403, 409, 422, 503).
- [ ] El brief es copiable y no pide tocar `tpi-backoffice` ni slices ajenos.
- [ ] Ningún endpoint figura como vigente mientras no esté en el OpenAPI.
- [ ] Dinero siempre como cadena decimal en todos los ejemplos.

## 12. Qué se acuerda con Backoffice (tarea G5) y conformidad

Tema 07 propone; Backoffice responde. La tarea queda cerrada cuando esta tabla no tiene filas sin
respuesta y la conformidad de abajo tiene fecha y persona. Depende de G4 (sección 13).

| # | A acordar | Propuesta de Tema 07 | Respuesta de Backoffice |
|---|---|---|---|
| 1 | Ruta base y subrutas (hijas del shell de `/admin`) | `/admin/ai-consumption`, `/providers`, `/domains`, `/timeseries` y `/users` | |
| 2 | Tarjeta del panel: título, descripción, ícono y tono | «Consumo de IA»; «Dólares por proveedor, dominio y usuario, con evolución y proyección del mes.»; ícono `folder` (provisional); tono `gold`; badge «Consumo IA» | |
| 3 | Capability de las cinco rutas | `editGlobalConfig`, ya existente; no se agrega ninguna | |
| 4 | Transporte | Directo al API Gateway (opción recomendada) **o** por `backoffice-service` (opción II, sección 2); depende del riesgo de la sección 13 | |
| 5 | Ubicación de nuestros archivos | `src/app/features/admin/pages/ai-consumption/` (carpeta de Tema 07) | |
| 6 | Proxy de desarrollo | `/api/llm` antes del fallback `/api` en `proxy.conf.backoffice-gateway.cjs` (cambio 4 del brief) | |
| 7 | Entrada del profesor | Ruta `ai-tutor/budget/:courseCohortId` en nuestro módulo; una línea opcional de Tema 02 en su navegación | |
| 8 | Evento de techo mensual | No vigente; solo si Backoffice lo quiere y se aprueba el AsyncAPI | |
| 9 | Cuándo llega la carpeta de páginas | Cuando Tema 07 cierre el slice Angular (hoy solo existe la demo HTML `labs/html/consumo-ia-demo`) | |

**Conformidad de Backoffice (a completar por Backoffice):**

- Fecha: ____________________
- Persona que conforma: ____________________
- Preguntas abiertas: ninguna / ____________________

## 13. Verificación del Gateway (tarea G4) y riesgo de identidad

**Qué exige hoy `llm-service`** (leído del código; se probó solo con una identidad simulada por nginx en la demo
local, no contra el Gateway real): para los endpoints de `/api/llm/admin/consumption/**` y de bolsa/reparto, la
identidad autenticada debe ser un **servicio** con id `backoffice-service` (`llm.gateway.trusted-service`) y el
scope `llm.golden-set.manage`, más el rol `ADMIN` en `X-User-Roles` para los endpoints de administración. Los
headers que la demo inyecta son `X-Principal-Type: service`, `X-Service-Id: backoffice-service`,
`X-Service-Scopes: llm.golden-set.manage`, `X-Delegated-User: <uuid>` y `X-User-Roles: ADMIN`.

**Riesgo:** contra el servicio local se comprobó que un principal de tipo usuario con `X-User-Roles: ADMIN`
responde **401**, y que el servicio `backoffice-service` con ADMIN responde 200. Si una sesión de navegador llega
por el Gateway como principal de tipo usuario, la opción «directo al Gateway» no funciona sin un cambio de
autorización en `llm-service` (requiere aprobación de Tema 07 y revisión de seguridad) y el camino vigente sería la
opción II, por `backoffice-service`. Lo que **no** está verificado es qué identidad inyecta el Gateway real para una
sesión de navegador: podría traducirla a esa identidad de servicio.

**Resuelto (2026-10-17, PR 215).** El 2026-10-17 las cinco pantallas del front desplegado llegaron a `llm-service`
por el Gateway como `X-Principal-Type: user` con `X-User-Roles: ADMIN` y recibieron `401`. Los endpoints de
administración de consumo y `PUT /admin/courses/{id}/ai-budget` aceptan ahora un usuario ADMIN con su sesión del
Gateway (`GoldenSetAuthorization.requireConsumptionAdmin`), además del servicio `backoffice-service` con scope y
ADMIN. Un usuario sin ADMIN recibe `403`; la carga de fondos queda auditada con el UUID del usuario.

**Procedimiento para quien tenga acceso al Gateway** (la tarea mide dos llamadas):

1. Comprobar que `llm-service` figura en `GATEWAY_ALLOWLIST` del entorno (prefijo `/api/llm`).
2. Con sesión ADMIN: `GET /api/llm/admin/consumption/summary` → debe responder 200.
3. Con sesión de alumno: la misma llamada → debe responder 403 (`error: forbidden`).
4. Repetir por el proxy de desarrollo de Backoffice (`proxy.conf.backoffice-gateway.cjs`).
5. Anotar abajo los resultados reales, incluido un 401 si ocurre.

| Llamada | Esperado | Resultado real | Fecha y persona |
|---|---|---|---|
| ADMIN por el Gateway | 200 | | |
| Alumno por el Gateway | 403 | | |
| ADMIN por el proxy de desarrollo | 200 | | |
| `llm-service` en el allowlist | sí | | |
