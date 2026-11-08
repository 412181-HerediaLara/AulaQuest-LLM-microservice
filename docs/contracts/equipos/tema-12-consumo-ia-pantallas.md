# Contrato de integración — `llm-service` (Tema 07) ↔ Backoffice (Tema 12): pantallas de consumo y costo de IA

> Cierre 4.13.1: las APIs informativas y financieras existentes conservan sus DTO.
> La aclaración de RAG es exclusivamente M2M estudiantil, no habilita rutas ADMIN
> a otros roles. Los ejemplos de errores y separación USER/sistema están en el
> [runbook del Gateway](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-02/runbook-ai-gateway.md#errores-para-consumidores-7919--contrato-común-270).
> practical_grader existe desde V177: los clientes con lista fija de diez dominios
> deben admitir ese dominio institucional, sin cargarlo al alumno. Esto requiere
> coordinación frontend; no se atribuye aceptación a la conformidad anterior.

> **Estado: contrato informativo acordado con Back Office** (consumo, proveedores, dominios y evolución
> incorporados en 3.6.0; usuarios, bolsa y reparto en 3.7.0; autorización humana en 3.20.0).
> La ampliación docente 4.4.0 de esta rama sigue pendiente de integración/aceptación frontend.
> Los endpoints están en el
> [OpenAPI vigente](../llm-service.openapi.yaml), que prevalece sobre este texto. Los ejemplos de
> [`../examples/consumo-ia/`](../examples/consumo-ia/README.md) siguen sirviendo para armar y probar las
> pantallas sin backend. Los puntos 🔴/🟡 que siguen abiertos los confirma Tema 12 (sección 8).

## 0. Quién es dueño de qué

### Ampliación docente aditiva — 2026-10-21

[Contrato docente y guía de pricing](docentes-ia-consumo.md): tres lecturas nuevas de consumo por
cohorte, autorización humana corregida de bolsa/reparto y validación de prioridades. OpenAPI 4.4.0.
Las pantallas administrativas aceptadas no cambian; los reportes docentes requieren integración y
aceptación frontend nueva. No se acredita E2E ni carga de tarifas en un servidor.

### Ampliación financiera aditiva — 2026-10-20 (pendiente de integración FE)

La conformidad previa de las seis pantallas cubre los contratos **informativos**, no acredita
consumo de estos recursos nuevos ni una E2E desplegada. OpenAPI 4.1.0 añade, bajo `/api/llm`:

| Operación | Identidad | Resultado |
|---|---|---|
| GET `/me/ai-economic-balance?course_cohort_id=<UUID>` | Alumno autenticado o delegación M2M vigente, inscripción activa | Saldo propio; no crea crédito |
| GET `/courses/{course_cohort_id}/ai-budget/students/{student_id}/balance` | ADMIN o docente gestor de esa cohorte, comprobado con Courses | Saldo financiero auditado |
| POST `/courses/{course_cohort_id}/ai-budget/students/{student_id}/top-ups` | ADMIN o docente con escritura real en esa cohorte | Incremento idempotente, auditado y limitado por bolsa |
| GET `/courses/{course_cohort_id}/ai-budget/students/{student_id}/credits?limit=20&cursor=<UUID>` | ADMIN o docente gestor de esa cohorte | Historia paginada, máximo 100, cursor de esa cuenta |

Recarga: `{"amount_usd":"0.2500","reason":"Ampliación autorizada para práctica"}` y
`Idempotency-Key` UUID. No es el PUT absoluto: repetir clave/contenido conserva el crédito;
cambiar alumno, cohorte, motivo o importe genera 409. ADMIN no sustituye inscripción activa
del alumno. Caída de Courses/auditoría/persistencia falla cerrado (503), no concede crédito.

Saldo devuelve cadenas de ocho decimales: `allocated_usd`, `historical_debit_usd`,
`settled_usd`, `reserved_usd`, `available_usd`; también `initialization_status`, `enforcement`,
`allocation_version` y `queried_at`. Disponible puede ser negativo por evidencia tardía;
no redondear antes de compararlo. `PENDING_POOL` no es saldo gratuito. Historia incluye
delta, total resultante, actor/origen, motivo y fecha; `next_cursor` puede exigir una última
página vacía. Asignaciones anteriores aparecen como diferencias entre versiones históricas.

Errores RFC 7807: 401/403 identidad/pertenencia; 422 importe, UUID o cursor inválido;
409 `idempotency_conflict` o `budget_exceeded`; 503 dependencia indispensable. Tutor añade
429 `ai_balance_exhausted`, 503 `ai_pricing_unavailable` y conflicto económico controlado;
no convertirlos en éxito pedagógico. Replay conserva un rechazo: usar clave nueva tras recarga.

El frontend existente no necesita cambiar para seguir mostrando informes. Franco/Lucho deben
acordar cómo representar reservas/deuda y los nuevos rechazos antes de activar el recorrido
integrado. No se reabren S1, C1 ni Kafka. El acceso global por usuario y su flag de privacidad
no se amplían: estos son recursos propios o de una cohorte autorizada, con controles separados.
Backend local puede validarse sin FE, pero sanitización de headers, autenticación y despliegue
se prueban con Gateway real en entorno autorizado. No se inventan hosts ni tokens en ejemplos.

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
| Autenticación | Consumo administrativo: ADMIN humano autenticado por Gateway o M2M histórico. El navegador no aporta identidad `X-*`. No generalizar a `/admin/gateway/usage` ni `/calls`: siguen M2M. Las rutas de reparto requieren servicio/delegado y membresía de Courses; no habilitan al ADMIN por herencia. Matriz exacta en §9. |
| Trazabilidad | `traceparent` y `X-Request-Id` en cada request. El servicio devuelve `X-Request-Id`; `traceparent` se acepta y se registra (logs y auditoría) pero **no** se devuelve en la respuesta (comprobado contra el servicio local). |
| Idempotencia | `Idempotency-Key` (UUID) obligatorio en los `PUT`/`POST` marcados abajo: misma clave + mismo payload → mismo resultado, sin duplicar; misma clave + payload distinto → `409`. |
| Errores | RFC 7807 (`application/problem+json`): `type` con la forma `urn:tpi:llm:problem:<slug>`, más `title`, `status`, `detail`, `instance` y la extensión `error` (slug en snake_case). `400` cuerpo inválido, `401`, `403`, `404`, `409`, `422`, `503`. |
| Nombres de cable | `snake_case` en cuerpos, query y extensiones; enums en MAYÚSCULAS; path params como en el resto del contrato. |
| **Dinero** | **Siempre cadena decimal exacta, nunca número JSON:** `"0.10"`, `"16.7500"`. Moneda implícita USD (campos `*_usd`). Hasta 4 decimales; en el servidor `NUMERIC(12,4)` / `BigDecimal`. El cliente **no** hace aritmética con `number`: para mostrar usa la cadena; para graficar convierte solo en el momento de dibujar. |
| Filtros | `include_non_ai=false` por defecto. `from`/`to` solo en summary/domains/detalle/timeseries; días UTC inclusivos. Providers/credentials/users no tienen filtro temporal. En summary, el mes se elige por min(to, hoy UTC), no por from; si ya terminó se mide entero. Un valor inválido → `422`. |
| Cursos sin IA | Se excluye el snapshot explícito `course_ai_enabled=false`, salvo `include_non_ai=true`. SQL NULL no significa FALSE: permanece incluido, igual que el consumo sin curso. La atribución de dominio depende del dato persistido. |
| Estimado | `estimated=true` es una advertencia histórica del DTO, no un desglose de calidad. Los subtotales suman costos conocidos/calculables, incluidos estimados; NULL no se convierte en costo cero conocido. La calidad está en SQL, no publicada como campos C1. |
| Privacidad | Ningún endpoint devuelve prompts, respuestas, soluciones ni historial. La vista por usuario es solo ADMIN, auditada y separada del panel agregado. |

## 2. Qué hace Tema 12 (lista cerrada)

**Estado informado por Lucho:** pantallas, proxy `/api/llm` y rutas bajo `/admin/ai-consumption`
implementados. Capability/tarjeta del menú y entorno integrado por confirmar por Back Office.
La lista siguiente conserva el montaje original; no significa que falten las pantallas.

No hay una entrega Angular pendiente de Tema 07 ni un port de páginas a cargo de Francisco.
Back Office mantiene su slice, rutas, proxy y permisos visuales. LLM mantiene las APIs y sus tests.
No se verificó el repositorio frontend en esta sesión: su estado se toma de la coordinación
informada por Lucho y debe acreditarse con el checklist integrado de §10.

Infra debe confirmar la ruta `/api/llm/**`, la inclusión de llm-service en el allowlist,
la validación del token y la sanitización de headers en el Gateway del entorno elegido.
No basta con una demo nginx ni con los headers de los fixtures locales.

### 2.1 Backend y decisiones S1/C1 (sin cambio de contrato)

Todos los paths llevan prefijo `/api/llm`. Esto acredita código, no despliegue ni frontend.

| Endpoint/función | Fuente / seguridad vigente | Consumidor / acción |
|---|---|---|
| GET /admin/consumption/summary, providers, domains, timeseries | ai_call_log, precios/fondos; ADMIN humano o M2M histórico | FE directo Gateway; subtotales físicos, no cargos |
| PUT /admin/consumption/providers/{provider_key}/funds | Fondo declarado por proveedor; append-only, misma guarda | FE ADMIN; no sumar fondos por key a esta bolsa |
| GET /admin/consumption/credentials | Consumo/fondos por credencial GLOBAL y COURSE; misma guarda | FE; USER no se lista |
| PUT /admin/consumption/credentials/{credential_id}/funds | Credencial GLOBAL activa; ADMIN | Mantener monto, motivo e idempotencia; no es saldo autorizante |
| GET /admin/consumption/users | ADMIN, flag privacidad OFF, auditoría previa, página máx. 100 | FE; rol de membresía de Cursos, sin nombres/contenido; no habilitar flag sin aprobación |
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

Subnavegación informada bajo `/admin/ai-consumption/`. Los nombres de componentes de esta
tabla son el diseño histórico de referencia, no una inspección del slice actual de Back Office:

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

Todos con `traceparent` y `X-Request-Id`. Los filtros aplicables a cada lectura se enumeran en §9. Ejemplos completos en [`../examples/consumo-ia/`](../examples/consumo-ia/README.md).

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
  "balance": { "funded_usd": "60.0000", "consumed_usd": "18.2500", "remaining_usd": "41.7500", "undeclared_providers": 0 },
  "estimated": true
}
```

`balance.undeclared_providers` cuenta los proveedores con uso en el período cuyo
`last_funds_update` es null (respeta `include_non_ai`). Tres casos para la pantalla:

| Valor | Significado |
|---|---|
| `0` | Todos los proveedores con uso declararon fondos, aunque haya sido 0 USD |
| `1..N` | Hay N proveedores sin ninguna declaración: `funded_usd` los cuenta como 0 y `remaining_usd` puede ser negativo |
| sin proveedores con uso | `0` (no hay nada que declarar) |

Es aditivo: el detalle `/providers` no trae este campo.

### 4.2 Proveedores

- `GET /api/llm/admin/consumption/providers` (ADMIN) → lista; **omite proveedores sin uso**.
  El backend actual devuelve `live_status: DECLARED_ONLY` y `live_credit: null`.
  El DTO admite LIVE, pero no acredita una consulta de saldo al proveedor.
- `PUT /api/llm/admin/consumption/providers/{provider_key}/funds` (ADMIN, `Idempotency-Key`):
  cuerpo `{ "amount_usd": "20.0000", "reason": "Recarga octubre" }` → `200` con el ítem actualizado.
  `amount_usd` es el **total aportado vigente**; cada llamada agrega una fila append-only con autor y
  motivo. 🟡 Semántica "total vigente vs. incremento" a confirmar (sección 8).

Ítem:

```json
{
  "provider_key": "openrouter", "display_name": "OpenRouter",
  "funded_usd": "20.0000", "consumed_usd": "3.2500", "remaining_usd": "16.7500",
  "live_status": "DECLARED_ONLY",
  "live_credit": null,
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

Corrección del 24/10: la clasificación usa CourseMembershipPort, con el contrato M2M
existente de Cursos por Gateway (course.enrollment.read). El dinero asignado y los
dominios consumidos no deciden el rol. Se filtra antes de contar y paginar; un rol
no reconocido queda fuera de ambas pestañas y una caída de Cursos devuelve 503.
La forma de UsersResponse, sus filtros y permisos no cambia. El flag de privacidad
conserva su valor; esta corrección no habilita la vista.

Corrección del 25/10 (revisión del PR #317): el rol ya no se resuelve con una
consulta de membresía por pareja usuario/cohorte, sino con una lectura del roster
por cohorte candidata (`GET /api/course/course-cohorts/{id}/participants`, páginas
de 100, mismo scope `course.enrollment.read`), reutilizada dentro de la solicitud.
Quien no figura en el roster y los usuarios de una cohorte inactiva (404 de Cursos)
quedan fuera de ambas pestañas con 200; cualquier otra falla de Cursos sigue en 503.
No se modifican contratos ni tablas de otros servicios.

### 4.5.1 Uso del tutor por alumno — `GET /api/llm/courses/{course_cohort_id}/ai-consumption/students`

- Solo docente activo de la cohorte o ADMIN; un alumno recibe 403.
- Query: `from`, `to`, `include_non_ai`, `page` (desde 0) y `size` (por defecto 20, máximo 100;
  más de 100 → 422).
- Por alumno: `student_id`, `calls`, `tokens_in`, `tokens_out`, `last_used_at`. Solo UUID, sin
  nombres ni datos personales.
- Cuenta solo el dominio `tutor` y solo keys de la plataforma (las personales quedan afuera).
- Orden estable: `last_used_at` descendente, luego `student_id` ascendente. `last_used_at` es la
  última llamada **dentro del período pedido**.
- Sin datos: `items` vacío; no se inventan ceros por alumno.
- Paginación con `has_more` y `total_items` (alumnos con uso en todo el período, no solo en la página;
  pedido de Backoffice para el paginador del UI Kit). No incluye costo por alumno: Backoffice confirmó
  que llamadas y tokens alcanzan.
- Cada consulta se audita como `consumption.course.students.queried`.
- Ejemplo: [`course-students-usage.json`](../examples/consumo-ia/course-students-usage.json).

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

## 7. Antecedente de pantalla del profesor (fuera de este incremento)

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
| 3 | Slice informado `features/admin/slices/17-ai-consumption`; capability, tarjeta y evidencia de navegación. | Back Office confirma en §10; no hay port de páginas de Tema 07 |
| 4 | Semántica de `PUT .../funds`: total vigente o incremento. | Implementado como total vigente en el OpenAPI 3.6.0; falta la firma de producto |
| 5 | Lista cerrada de dominios y la etiqueta `unattributed` para llamadas anteriores al registro. | 🟡 A confirmar con PO |
| 6 | Evento de techo mensual: si Tema 12 lo quiere y qué haría al recibirlo. | 🟡 Opcional |
| 7 | Publicación de los endpoints en el OpenAPI (aprobación de Tema 07). | ✅ Publicados en el OpenAPI 3.6.0 y 3.7.0 |

## 9. Matriz operativa verificada — base e66a29a57 (2026-10-18)

Referencia: develop `e66a29a57a185b0319732ec8290093985cac312f`.
#190, #205, #206, #210, #211, #215, #217, #218 y #220 están MERGED.
#220 incorporó el cierre económico; #218 incorporó la selección del motor de evaluación por curso.
No se reimplementan esos incrementos. #194 (Calibración), #216 (RAG), #221
(idempotencia de versiones) y #222 (embeddings remotos) estaban abiertas al consultar GitHub.
#194 también toca este contrato general de Back Office: revisar su delta cuando se integre,
sin copiar su rama ni desarrollar sus eventos o resultados académicos.

Las rutas de OpenAPI son relativas al server `/api/llm`; las siguientes son completas.

Identidades:

- **A:** humano ADMIN recibido del Gateway: principal user + UUID/rol confiables.
- **M:** servicio backoffice-service + scope llm.golden-set.manage + delegado UUID.
- **MA:** M más rol ADMIN; se conserva la guarda histórica, no se le elimina ese requisito.
- **D:** M más membresía/permiso de mutación vigente en Courses.
- **H:** solo ADMIN humano (políticas operativas).
- Falta de identidad: 401; servicio sin scope o rol insuficiente: 403. Delegado ausente/inválido: 403.
  No construir M/MA desde el navegador ni pedir a Back Office que falsifique esos headers.

| Método y ruta completa | Identidad | Parámetros/cuerpo | DTO real | Fuente / semántica | Flags | Error y escenario | Dependencia |
|---|---|---|---|---|---|---|---|
| GET /api/llm/admin/consumption/summary | A o MA | from, to, include_non_ai | SummaryResponse | ai_call_log: mes de min(to, hoy UTC), desde día 1; mes pasado entero; techo y saldo informativo por proveedor de todo el histórico | Sin flag de acceso agregado | 200; fechas invertidas 422; from no recorta month; balance sin rango | JWT/ruta Gateway |
| GET /api/llm/admin/consumption/providers | A o MA | include_non_ai | ProvidersResponse / ProviderItemResponse | ai_call_log acumulado + último total declarado por proveedor SIN credential_id; sin llamada de crédito en vivo | Sin flag de acceso | 200, importe string; boolean inválido 422 | Datos persistidos |
| PUT /api/llm/admin/consumption/providers/{provider_key}/funds | A o MA | amount_usd, reason; Idempotency-Key UUID | ProviderItemResponse | ai_provider_funds append-only: total vigente, NO incremento ni autorización monetaria | Ninguno | 200/replay; 409 payload diferente; 422 monto/motivo/clave; 404 proveedor | Entorno de prueba con escritura autorizada |
| GET /api/llm/admin/consumption/domains | A o MA | from, to, include_non_ai | DomainsResponse | SQL por dominio, orden costo desc; calls = intentos físicos (también fallidos) | Ninguno | 200; 422 fecha/filtro | Datos/rango UTC |
| GET /api/llm/admin/consumption/domains/{domain} | A o MA | from, to, include_non_ai | DomainDetailResponse | SQL por modelo/proveedor, percentiles, errores y subtotales | Ninguno | 200 vacío válido; dominio inexistente 404 | Dominio del contrato |
| GET /api/llm/admin/consumption/timeseries | A o MA | granularity=day/week/month obligatorio; domain, from, to, include_non_ai | TimeseriesResponse | SQL persistido; huecos temporales se completan sin inventar hechos | Ninguno | 200; 422 granularidad/rango >12 meses; 404 dominio | Fechas UTC |
| GET /api/llm/admin/consumption/users | A o MA | role=PROFESSOR/STUDENT obligatorio; course_cohort_id; page=0, size=20 (1..100); include_non_ai | UsersResponse | SQL: UUID, asignaciones vigentes y consumo físico; rol de membresía de Cursos por Gateway | user-view-enabled=false → 404 | 404 esperado OFF; 200 paginado/auditado ON; 422 filtro; 403 no ADMIN | Demo sintética acordada por LLM 2026-10-19; activación operativa §10.7; datos reales requieren aprobación específica |
| GET /api/llm/admin/consumption/credentials | A o MA | include_non_ai; opcionales `page` (0-based), `size` (1–100), `q` (hasta 200 chars), `sort` (`key`, `funded`, `consumed`, `remaining`, `periodSpent`, `lastMovement` con `-asc`/`-desc`) | `CredentialsResponse` con `items` y, al usar cualquier parámetro nuevo, `page: {number,size,total_items,total_pages}` | GLOBAL y COURSE ACTIVE de la organización; costo por credential_id, fondos declarados por key; no lista USER. Orden estable por proveedor/nombre, o el sort indicado con ese desempate. Sin parámetros nuevos conserva la respuesta completa legacy. | Ninguno | 200, búsqueda/paginación/orden por key; 422 filtro o paginación inválida | Configuración Picco, sin secretos |
| PUT /api/llm/admin/consumption/credentials/{credential_id}/funds | A o MA | amount_usd, reason; Idempotency-Key UUID | CredentialItem | Mismo libro de fondos con credential_id: no sumar esta bolsa a la del proveedor | Ninguno | 200/replay; 409 cambio; 404 key no GLOBAL/activa; 422 monto/clave | Key GLOBAL de prueba |
| PUT /api/llm/admin/courses/{course_cohort_id}/ai-budget | A o MA | total_usd, reason; sin Idempotency-Key | CourseBudgetResponse | course_ai_budget versionado; repetir total no crea versión; mínimo asignado/comprometido, no cargo | Protección compromisos opt-in OFF; no cambia permiso | 200; 422 UUID/total inválido/inferior al mínimo | Usar cohorte dedicada real: este PUT no consulta su existencia en Courses |
| GET /api/llm/courses/{course_cohort_id}/ai-budget | D (lectura docente) | include_non_ai | CourseBudgetResponse | Bolsa/asignaciones y consumo SQL de esa cohorte | Ninguno | 200; 403 membresía; 503 Courses | No existe GET /admin/courses/.../ai-budget |
| GET /api/llm/courses/{course_cohort_id}/ai-budget/students | D (lectura docente) | include_non_ai | StudentBudgetListResponse | Asignaciones vigentes/consumo, UUID, sin paginación pública | Ninguno | 200; 403/503 Courses | Fuera del panel ADMIN directo |
| PUT /api/llm/courses/{course_cohort_id}/ai-budget/students/{student_id} | D | allocated_usd, reason; Idempotency-Key UUID | AssignmentResponse | Reemplaza total; lock cohorte + fingerprint incluye cohorte; no cargo | Protección opt-in | 200/replay; 409 capacidad/conflicto; 422 monto; 403 miembro | Docente/alumno del curso |
| POST /api/llm/courses/{course_cohort_id}/ai-budget/students/bulk | D | student_ids, allocated_usd, reason; Idempotency-Key UUID | BulkAssignmentResponse | Todo o nada, orden determinista; sin replay entre cohortes | Protección opt-in | 200/replay; 409/422/403; no operación parcial | Datos Courses |
| GET /api/llm/me/ai-budget | M con alumno delegado (TutorGatewayAuthorization.require) | course_cohort_id obligatorio | MyBudgetResponse | Solo presupuesto propio del alumno resuelto | Ninguno | 200; 401/403/422 | No endpoint administrativo ni permiso humano ADMIN heredado |
| GET /api/llm/admin/gateway/usage | M | Sin filtros | GatewayUsageSummaryResponse | Contadores/budgets en memoria JVM; NO consulta ai_call_log | Sin S1 | M 200; humano ADMIN 401 actualmente | S1 no autorizada; FE humano no compatible |
| GET /api/llm/admin/gateway/calls | M | limit=50; clamp 1..200 | lista GatewayCallRecordResponse | Buffer local de esa instancia; sin historial/página/fechas | Sin S1 | M 200; humano ADMIN 401; limit no entero 400 | Reinicio/balanceador cambian contenido |
| GET /api/llm/admin/gateway/budget-policies | H | Ninguno | lista BudgetPolicyResponse | gateway_budget_policy persistente, autoridad operativa #177 | Ninguno | ADMIN 200; no ADMIN 403 | No sustituye bolsa/ledger |
| PUT /api/llm/admin/gateway/budget-policies/{functionKey} | H | max_calls, max_tokens, max_cost_usd, reason; X-Request-Id y traceparent requeridos | BudgetPolicyResponse | Nueva versión/auditoría de cuota operativa | Ninguno | 200; validación 400/422 según contrato | F5 decide autoridad, no modificar para probar consumo |

Listas agregadas de dominios/proveedores/keys no tienen paginación pública: son catálogos/agregados,
no descarga de cada intento. No prometer paginación inexistente. Usuarios tiene tope 100;
calls es buffer acotado (máximo 200). Nunca solicitar un historial completo a ese buffer.
Los filtros desconocidos que Spring no utiliza no constituyen filtros efectivos.

### 9.1 Frontera de confianza: qué prueban nuestros tests

DEC-08 y GatewayIdentityFilter: LLM **no verifica firma, emisor, audiencia ni expiración del JWT**.
Confía en headers de identidad sanitizados/injectados por el Gateway y en que el puerto privado
no es accesible desde clientes. Un ADMIN X-* fabricado que alcance directamente ese puerto
sería confiado por diseño: nuestras pruebas no lo presentan como un rechazo ni como seguridad E2E.
trust-unsigned-bearer y workbench permanecen OFF. Bearer malformado o sin firma, sin identidad
del Gateway, no obtiene acceso local. La prueba real del Gateway debe rechazar el token inválido
aunque el cliente intente aportar X-User-Roles: ADMIN, X-Service-Id o X-Delegated-User.

S1 continúa sin aprobación: FE humano no puede integrar usage/calls hoy. No se debe convertir
su identidad a servicio desde el navegador. C1 tampoco está publicada: no añadir campos a DTO.
No afectan a summary/providers/domains/timeseries/credentials ni al PUT de bolsa ya autorizado.

## 10. Guía E2E con Franco y Lucho

### 10.1 Precondiciones y responsabilidades

**Actualización 2026-10-19:** el equipo LLM acordó habilitar la vista individual para ADMIN
en integración/demo del TPI con datos de prueba. No es autorización de despliegue ni aprobación
institucional para datos reales. El default global sigue OFF; consultar el
[registro de decisión](../../registro/2026-10-10-decision-vista-por-usuario-consumo-ia.md)
y el procedimiento acotado de §10.7 antes de configurar el entorno.

**Conformidad técnica final de Back Office, registrada el 2026-10-19:** según la confirmación
definitiva recibida y comunicada por el solicitante del equipo LLM, Back Office verificó los
DTO/parámetros de su frontend y declaró compatibles sus seis pantallas con las ocho operaciones
de abajo. No tiene cambios de código frontend pendientes para este alcance. No se aportó aquí
un enlace externo a su acta/hilo: se registra la comunicación recibida sin inventar referencias,
firmas ni una inspección independiente del repositorio FE.

El transporte acordado es FE → API Gateway → llm-service por /api/llm. No se requieren nuevos
endpoints ni cambios OpenAPI. S1 (usage/calls), C1 (campos nuevos), reporte financiero frontend
por credencial GLOBAL y Kafka para este panel quedan fuera del acuerdo. Fondos y presupuestos
conservan su semántica informativa; la vista individual forma parte de la demo con controles
ADMIN/auditoría y el alcance de datos documentado en §10.7.

| Operación acordada, prefijo /api/llm | Condición de contrato preservada |
|---|---|
| GET /admin/consumption/summary | Resumen mensual, saldo informativo y advertencias existentes |
| GET /admin/consumption/providers | Acumulado por proveedor, no suma adicional de fondos por key |
| PUT /admin/consumption/providers/{provider_key}/funds | amount_usd total vigente, reason e Idempotency-Key UUID |
| GET /admin/consumption/domains | Agregados físicos por dominio, filtros del contrato |
| GET /admin/consumption/domains/{domain} | Detalle/modelos, no contenido de llamadas |
| GET /admin/consumption/timeseries | granularity obligatorio y fechas UTC |
| GET /admin/consumption/users | role obligatorio, paginación, flag global, ADMIN y auditoría |
| PUT /admin/courses/{course_cohort_id}/ai-budget | total_usd/reason, informativo/versionado; no exige Idempotency-Key |

Esta conformidad acredita **compatibilidad de código declarada por Back Office**, no E2E real,
despliegue, disponibilidad del servidor, datos autorizados ni configuración aplicada. No existe
un bloqueo de implementación FE declarado para estas ocho operaciones. Los reportes por key,
usage/calls y otros escenarios históricos de este documento no son requisitos de aceptación
de las seis pantallas; no hay que desarrollarlos ni probarlos para cerrar este acuerdo.

1. **LLM/Franco:** confirmar el SHA e imagen realmente desplegados y su contrato/migraciones;
   una versión posterior compatible es válida. No se exige desplegar un SHA histórico de
   este registro ni la misma historia Git si la versión candidata preserva las ocho rutas,
   DTO, autorización y flag. Acceso al diagnóstico sin secretos y flags observación/cobro/
   protección/recuperación registrados. Cobro comercial permanece OFF.
   Observación OFF no impide consultar hechos existentes; ON requiere coordinación de entorno.
2. **Lucho/Back Office:** sesión ADMIN y otra STUDENT/PROFESSOR, slice
   features/admin/slices/17-ai-consumption, proxy /api/llm, menú/capability confirmados.
   El FE llama al Gateway, no a backoffice-service.
3. **Infra:** URL HTTPS del Gateway y URL del proxy aprobadas; token válido para ese entorno,
   allowlist/ruta LLM, headers sanitizados, puerto LLM privado, CORS/cookies según cliente.
   Registrar versiones del Gateway y FE: no inventar host, claim ni scope humano.
4. **Datos:** cohorte dedicada reconocida por Courses, usuarios/proveedores y consumos sintéticos
   preparados. No exigir reporte por key ni varias credenciales para este panel; no solicitar secretos.
   Para consultas pueden utilizarse hechos existentes identificados por request_id.
5. **Persistencia:** confirmar cadena de Flyway del entorno en solo lectura. El servidor de Picco
   que aplicó históricamente V146–V149 diferentes **no tiene compatibilidad acreditada**.
   No desplegar allí por inferencia; no repair, outOfOrder, edición de historial ni renumeración.
6. Ninguna prueba local/Testcontainers acredita pago real o factura del proveedor.
   No invocar proveedores pagos en esta preparación. No sembrar SQL en bases persistentes.
   Escrituras administrativas mañana solo en entorno/datos de prueba y con acuerdo del operador;
   no bajar bolsas existentes para “limpiar”.

**Checklist mínimo para la primera ejecución real** (a completar, no ejecutado desde esta PR):

- [ ] LLM/operador registran SHA e imagen realmente desplegados; comparan los contratos y la
  lista de migraciones de esa versión candidata, incluso si es posterior al HEAD de este registro.
- [ ] Operador verifica disponibilidad del servicio e historial Flyway compatible con esa imagen,
  incluidos checksums/errores pendientes. No inferir compatibilidad de un servidor por el merge
  de código, no forzar un número de versión viejo y no usar repair/outOfOrder.
- [ ] Gateway/Infra verifican ruta /api/llm/** por Gateway/Nginx y proxy, JWT válido, identidad
  ADMIN y sanitización de headers aportados por clientes; puerto privado no expuesto.
- [ ] LLM/operador confirman dataset sintético aislado o autorización expresa de los datos y
  que el flag global no permita devolver personas/consumos reales fuera de ese alcance.
- [ ] Operador aplica en configuración persistente autorizada
  LLM_CONSUMPTION_USER_VIEW_ENABLED=true, recrea cuando corresponda y comprueba el valor
  efectivo y HTTP. Sin cambios de .env o despliegue ejecutados por esta PR.
- [ ] LLM comprueba auditoría obligatoria de users con request_id/traceparent; se prueban ADMIN
  200 y no ADMIN 403. La caída de auditoría se valida localmente, no provocando fallos del servidor.
- [ ] Back Office envía Idempotency-Key UUID en fondos; repetir misma clave/cuerpo no duplica,
  cambiar cuerpo con esa clave produce conflicto. El PUT de bolsa no exige ese header.
- [ ] LLM/Back Office validan total_usd/reason y presupuesto INFORMATIVE, sin activar cargos,
  tarifas, aperturas o una nueva autoridad presupuestaria.
- [ ] Back Office y LLM registran resultado de cada una de las **seis pantallas** y las ocho
  operaciones (incluidos errores y parámetros), con sus nombres reales del FE, HTTP,
  correlación y evidencia sanitizada. No se inventan nombres de pantallas desde LLM.
- [ ] Se adjunta esa evidencia integrada y se distinguen NO EJECUTADO/BLOQUEADO/PASS/FAIL;
  la conformidad de DTO no se marca como E2E aprobado.

### 10.2 Comandos seguros de consulta (PowerShell 7)

Ingresar la URL real del Gateway o del proxy, sin /api/llm al final. Nunca usar un puerto privado
de llm-service para representar esta prueba. No activar transcript, verbose, trace ni exportar HAR
con credenciales. El token se ingresa oculto, no queda como literal en el historial.

```powershell
$gatewayBase = Read-Host 'URL base aprobada del Gateway (o proxy)'
$gatewayUri = [Uri]$gatewayBase
if ($gatewayUri.Scheme -ne 'https' -and -not $gatewayUri.IsLoopback) {
    throw 'Usar HTTPS salvo proxy local aprobado'
}
$secureToken = Read-Host 'Token temporal ADMIN del entorno de prueba' -AsSecureString
$tokenPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureToken)
try {
    $accessToken = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($tokenPointer)
    $requestId = [Guid]::NewGuid().ToString()
    $traceId = [Guid]::NewGuid().ToString('N')
    $spanId = [Guid]::NewGuid().ToString('N').Substring(0,16)
    $headers = @{
        Authorization = "Bearer $accessToken"
        'X-Request-Id' = $requestId
        traceparent = "00-$traceId-$spanId-01"
    }
    $response = Invoke-WebRequest -Method Get -SkipHttpErrorCheck -Headers $headers -Uri (
        $gatewayBase.TrimEnd('/') + '/api/llm/admin/consumption/summary'
    )
    # Registrar status/request-id, no headers completos ni token.
    [pscustomobject]@{
        Status = [int]$response.StatusCode
        RequestId = $response.Headers['X-Request-Id']
        Body = $response.Content
    }
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($tokenPointer)
    Remove-Variable accessToken, headers, secureToken -ErrorAction SilentlyContinue
}
```

Repetir con cada ruta GET de la matriz y con el proxy local real. Para timeseries usar
`?granularity=day&from=AAAA-MM-DD&to=AAAA-MM-DD`; usuarios debe responder 404 si privacidad sigue OFF.
No habilitarla para “hacer verde” la prueba. Si fue aprobada su activación, usar cohorte acotada,
size=1/page=0 y luego page=1; no guardar datos personales en evidencia pública.

El script no envía headers de rol/servicio. Para la prueba negativa de spoofing, Infra ejecuta
la misma consulta por el Gateway con token ausente/inválido y headers fabricados, registra solo
el resultado (401/403 según su política) y verifica que no se convierta en ADMIN/servicio.
Las firmas/claims y la limpieza de headers no pueden certificarse con MockMvc/TestRestTemplate.

### 10.3 Secuencia y resultados esperados

| Paso | Datos/acción | Esperado | Ejecuta | Local / integrado |
|---|---|---|---|---|
| 1 | ADMIN → summary/providers/domains/timeseries/credentials | 200, snake_case, dinero string, sin secretos | Franco + Lucho | HTTP local automatizado; JWT real pendiente |
| 2 | STUDENT y PROFESSOR mismos GET | 403, sin resultado administrativo | Lucho + Infra | Autorización local cubierta; transporte pendiente |
| 3 | Token ausente, expirado, firma inválida; intento X-* falso | Gateway rechaza, nunca privilegios | Infra | Solo integrado para validación JWT/header |
| 4 | ADMIN por proxy /api/llm y navegación de las pantallas | Mismo contrato; errores visibles, sin CORS/redirect inesperado | Lucho | Integrado pendiente |
| 5 | Dominio/fecha con conocido + parcial + desconocido + estimado | Subtotal conocido/calculable, tokens parciales, NULL preservado en SQL | Franco | Fixture PostgreSQL local; datos integrados a identificar |
| 6 | Failover con dos intentos identificados | Dos calls físicas, no dos operaciones/cargos; mismo gateway_operation_id | LLM/Picco | Fake provider local, sin facturación real |
| 7 | Dos GLOBAL mismo proveedor; COURSE y USER de prueba | GLOBAL separadas en credentials; COURSE/USER no listadas como fondos GLOBAL; provider independiente | Picco + Franco | SQL/HTTP local; configuración desplegada pendiente |
| 8 | PUT bolsa dedicada con total/reason aprobados; repetir mismo total | 200, versión no duplicada; no hay GET administrativo equivalente | Franco | Local cubierto; escritura integrada requiere permiso |
| 9 | Monto inválido y total inferior a asignaciones, cohorte ajena | 422/403 según ruta; sin escritura parcial | Franco | Local cubierto, no provocar cambios sobre datos reales |
| 10 | Reparto idempotente/mismo UUID en otra cohorte y carrera por bolsa | Replay legítimo sin duplicado; conflicto cruzado; nunca sobreasignación | LLM + Courses | PostgreSQL local; no necesario forzar carrera en servidor |
| 11 | users OFF; ON en demo sintética acordada con activación operativa autorizada | 404 OFF; 200 auditado/paginado ON; alumno nunca obtiene vista | LLM + operador del entorno de prueba | Datos reales fuera del acuerdo; ambos modos cubiertos localmente |
| 12 | usage/calls con ADMIN humano | 401 actual; dependencia S1 registrada, no bug nuevo del panel agregado | Lucho | Local cubierto; no habilitar S1 |
| 13 | usage/calls M2M legítimo, limit 0/201 | 200; clamp 1/200; buffer de una JVM, no reporte persistido | Infra + Franco | Local cubierto; token M2M real externo |
| 14 | Fechas invertidas, granularity ausente, size>100 | 422 ProblemDetail; no usar 500 como validación | Lucho | Tests existentes + UI integrada pendiente |

### 10.4 Comprobación SQL de solo lectura

Solo sobre la BD propia LLM, por un operador autorizado. Parámetros `:request_id` y
`:course_id` se vinculan en su cliente; no interpolar entradas del navegador en SQL.
No copiar filas con datos de usuario a tickets públicos. No ejecutar en bases de otros temas.

```sql
SELECT request_id, gateway_operation_id, attempt_sequence, provider, model,
       credential_id, credential_scope, course_cohort_id, course_ai_enabled,
       outcome, attempt_state, usage_quality, input_tokens, output_tokens,
       cost_quality, cost_usd
FROM llm.ai_call_log
WHERE request_id = :request_id
ORDER BY occurred_at, attempt_sequence, id;

SELECT gateway_operation_id, count(*) AS physical_attempts,
       sum(cost_usd) AS known_subtotal,
       count(*) FILTER (WHERE cost_usd IS NULL) AS unknown_costs
FROM llm.ai_call_log
WHERE request_id = :request_id
GROUP BY gateway_operation_id;

SELECT provider_key, credential_id, amount_usd, created_at
FROM llm.ai_provider_funds
ORDER BY created_at DESC LIMIT 20;

SELECT course_cohort_id, total_usd, version
FROM llm.course_ai_budget WHERE course_cohort_id = :course_id
ORDER BY version DESC LIMIT 1;

SELECT action, actor_service, actor_user_id, resource_type, resource_id, request_id
FROM llm.audit_events WHERE request_id = :request_id;

SELECT state, count(*)
FROM llm.gateway_economic_operations
WHERE request_id = :request_id GROUP BY state;

SELECT version, description, success
FROM llm.flyway_schema_history ORDER BY installed_rank DESC LIMIT 15;
```

Sin policy/cobro habilitado, los hechos observados no crean una operación lógica nueva.
EXPOSED no significa devolución ni confirmación. No reconciliar manualmente para cerrar esta prueba.
El historial Flyway sirve para comparar evidencia con responsables, no para “corregirlo”.

### 10.5 Diagnóstico por frontera

| Síntoma | Comprobación / dueño |
|---|---|
| 401 antes de LLM / sin correlación visible en LLM | Sesión, expiración, audience, ruta/allowlist del Gateway: Infra |
| 401 en usage/calls con humano ADMIN | Restricción S1 vigente; no falta la corrección #215 |
| 401/403 con M2M | Servicio, scope, delegado y rol donde corresponda; Infra/seguridad, no falsificar headers |
| 403 humano en consumo | Rol inyectado y principal; comparar con #215 desplegada, no permisos del menú solamente |
| 404 users | Revisar privacy flag antes de diagnosticar ruta faltante |
| 404 ruta general | Proxy/base /api/llm duplicada, ruta Gateway, versión desplegada |
| 422 / 409 en bolsa/fondos | Leer ProblemDetail, minimum/available e idempotencia; no reintentar con claves nuevas para eludir conflicto |
| 503 | Courses/DB/Vault según logs correlacionados; no cambiar roles para resolverlo |
| 200 vacío/costo cero agregado | Fechas UTC, observación, snapshot NO_AI, filas NULL, instancia/rango; no inferir consumo gratuito |
| usage/calls difiere de domains | Buffer JVM vs SQL, reinicio/réplicas/filtros; no sumar ambas fuentes |
| API directa funciona, UI falla | Proxy, cliente HTTP, DTO strings, guard/capability y errores de FE: Back Office |
| Eventos de score/calibración o alertas | #194/equipo correspondiente; fuera del cierre de consumo HTTP |

### 10.6 Registro de evidencia (sin secretos)

```text
Fecha/hora UTC:
Entorno / base aprobada:
SHA LLM / Gateway / FE:
Ejecutan (LLM / Back Office / Infra):
Flags económicos y privacidad:
Escenario / ruta / rol (sin token):
Request-id:
HTTP esperado / real:
Subtotal / calls esperadas / reales (sin datos personales):
SQL de control (agregado) / evidencia sanitizada:
Resultado: PASS | FAIL | BLOQUEADO | NO EJECUTADO
Incidencia, frontera y dueño:
```

Al finalizar la sesión actual **todos los pasos con Gateway/FE real permanecen NO EJECUTADOS**.
Completar mañana con Franco/Lucho/Infra; ningún verde local sustituye esa evidencia.

### 10.7 Vista por usuario: integración/demo del TPI

Este procedimiento se documenta, **no se ejecuta desde esta tarea**. Solo un operador con
autorización específica para el entorno no productivo puede aplicarlo. No modifica el default
global ni publica datos reales. Fuente: acuerdo del equipo LLM del 2026-10-19 registrado arriba.

**Precondiciones:** imagen/commit desplegado identificados, Gateway validando la sesión e
inyectando ADMIN, puerto LLM privado, auditoría PostgreSQL disponible y cohorte/identidades/
consumos sintéticos. No enviar X-User-Roles ni X-Service-Id desde el navegador. El rol del
reporte se deriva de actividad/asignaciones; un usuario de prueba con solo RAG no aparece.
El flag habilita la vista en toda la instancia: no limita por cohorte ni anonimiza. Como la
consulta admite omitir course_cohort_id, no alcanza con un filtro de FE para aislar datos.
No aplicar este acuerdo a una instancia cuya vista pueda devolver personas/consumos reales;
usar un entorno/dataset sintético aislado o resolver antes la aprobación de datos reales.

**Configuración persistente por el operador:**

1. En el archivo de variables o configuración persistente que ya utilice ese despliegue,
   fijar `LLM_CONSUMPTION_USER_VIEW_ENABLED=true`. No crear otro archivo de secretos ni
   versionar el archivo real. Una variable temporal en una consola no asegura persistencia
   para la próxima recreación. En esta tarea no se modifica ningún .env.
2. La cadena ya existe: compose.server.yaml transmite esa variable a llm-service;
   application.yml la resuelve como `llm.consumption.user-view-enabled`; el servicio la
   captura al construir su bean. Si no se informa, ambos defaults son false.
3. Recrear únicamente llm-service con el mismo proyecto, imagen fijada y archivos/opciones
   del despliegue aprobado. Un `docker restart` no incorpora un cambio de environment.
   No usar `down`, borrar volúmenes, cambiar imágenes ni habilitar otros flags para esta prueba.

Ejemplo PowerShell para el operador, **solo después de su autorización operativa**, desde el
checkout desplegado. Indicar el archivo real ya utilizado (su contenido no se imprime).
Si hay project-name/overrides adicionales en ese despliegue, conservarlos en ambos comandos.
No ejecutar contra un servidor cuya cadena Flyway no tenga compatibilidad acreditada.

```powershell
$deploymentEnvFile = Read-Host 'Ruta del archivo persistente ya usado en el entorno de prueba'
docker compose --env-file "$deploymentEnvFile" -f compose.server.yaml up -d --no-deps --force-recreate llm-service
if ($LASTEXITCODE -ne 0) { throw 'No se pudo recrear llm-service; revisar con el operador' }
docker compose --env-file "$deploymentEnvFile" -f compose.server.yaml exec -T llm-service printenv LLM_CONSUMPTION_USER_VIEW_ENABLED
```

El segundo comando imprime **solo este flag**, esperado `true`. No usar `docker inspect` o
`docker compose config` sin filtrado para una evidencia: pueden mostrar secretos. Revisar
también posibles overrides de configuración de mayor prioridad y comprobar el comportamiento
HTTP; la variable presente en el contenedor por sí sola no prueba autorización ni auditoría.
Si la imagen no dispone de printenv, usar la consulta HTTP como comprobación funcional y un
método aprobado que lea exclusivamente esta variable, nunca un volcado completo del entorno.

**Confirmación funcional por el Gateway real**, con la identidad y trazabilidad de §10.2:

| Caso | Esperado |
|---|---|
| Flag ON, ADMIN, `GET /api/llm/admin/consumption/users?role=STUDENT&page=0&size=1&course_cohort_id=<UUID de prueba>` | 200; items/course_pools/page, dinero string; puede estar vacío si no hay hechos atribuibles |
| Misma consulta `role=PROFESSOR` | 200; docentes según la membresía que devuelve Cursos para los usuarios del fixture |
| Page 0 y 1 con suficiente fixture; filtros de curso/include_non_ai | Páginas coherentes, sin mezcla de cohortes; size máximo 100 |
| STUDENT o PROFESSOR no ADMIN, con flag ON | 403, sin datos ni nueva auditoría de consulta autorizada |
| Sin identidad confiable | Rechazo 401; el Gateway valida JWT/sanitiza headers, no lo acredita un fixture local |
| Parámetros inválidos (role ausente, size=101, UUID inválido) | 422; no devolver filas |
| Fallo al escribir auditoría | Sin información; probado por inyección de fallo local, no se provoca caída de BD en el servidor |
| Tras desactivar, misma solicitud ADMIN válida | 404: vista deshabilitada, no endpoint inexistente |

Cada consulta autorizada y válida con flag ON se audita **antes** de leer los datos mediante
`consumption.users.queried`, con actor, filtros y request_id/traceparent; nunca guarda el resultado.
El operador puede comprobar solo lectura con un request_id de prueba, sin copiar UUID reales:

```sql
SELECT action, actor_user_id, request_id, traceparent
FROM llm.audit_events
WHERE action = 'consumption.users.queried' AND request_id = :request_id;
```

Registrar entorno, commit/imagen, flag y HTTP con la plantilla de §10.6, sin token ni datos
personales reales. La prueba HTTP sobre Gateway/FE real sigue pendiente hasta ejecutarla allí.

**Desactivación reversible:** el operador fija `LLM_CONSUMPTION_USER_VIEW_ENABLED=false` en
la misma configuración persistente, recrea solo llm-service y verifica `false` y 404 con ADMIN.
No basta con recargar la pantalla ni reiniciar una JVM que conserva el environment anterior.
No se borran consumos ni auditorías, no cambia ADMIN y las pantallas agregadas siguen disponibles.
Si los profesores piden cambios, desactivar primero y revisar el acuerdo; no extenderlo a datos
reales por inferencia. Los flags económicos/cobros no se activan para habilitar esta vista.

## 11. Fixtures y cobertura reproducible local

No existe un endpoint de seed ni se crea uno. Se amplían suites existentes, con PostgreSQL/Kafka
efímeros y red/proveedores ficticios. Las credenciales del fixture no sirven en servicios reales.

| Fixture/suite existente | Qué acredita |
|---|---|
| GatewayIdentityRealHttpIT | Tomcat HTTP real: ADMIN consumo, STUDENT/PROFESSOR 403, Bearer solo no autentica, servicio no confiable 401, privacidad OFF 404, M2M usage/calls intacto y humano 401; cinco hechos sintéticos de una operación, fallo/ganador, parcial/estimado/desconocido, replay, GLOBAL/COURSE/USER, subtotal 0.0650 |
| AiConsumptionControllerIT | Suite existente de agregados/dominios y forma de respuesta frente a ejemplos del contrato |
| AiCredentialFundsControllerIT | Dos GLOBAL del mismo proveedor, COURSE/USER fuera del listado, total proveedor 100 separado de 10/20 por key; replay sin fila extra |
| AiConsumptionErrorsIT / UserConsumptionControllerIT | Roles/401/403/404/422/503, privacidad ON, paginación/filtros, auditoría sin resultado personal |
| CourseBudgetControllerIT / AllocationReplayIsolationIT / EconomicLedgerIT | Versiones, límites, atomicidad, concurrencia, protección opt-in y cohorte en idempotencia |
| GatewayPhysicalAccountingIT / EconomicLedgerIT | Flags OFF/ON, failover, Vault antes de envío, UNKNOWN, multikey/USER, fencing/recovery y no duplicado |
| AiConsumptionRepositoryIT | NULL/uso parcial, desempate determinista y filtro de snapshot IA |

Comando focal de los dos archivos ampliados, desde la raíz del worktree, con Docker y Java 21:

```powershell
.\mvnw.cmd -B -pl app -am test-compile failsafe:integration-test failsafe:verify '-Dit.test=GatewayIdentityRealHttpIT,AiCredentialFundsControllerIT' '-Dfailsafe.failIfNoSpecifiedTests=false'
```

La ejecución focal no es el gate de cobertura global. El gate oficial se registra al final
en la evidencia de EP-02; no se cambian SQL históricos, contratos, permisos ni flags productivos.

## 12. Estado de Taiga y límites de cierre — fotografía histórica 2026-10-18

La tabla siguiente conserva la fotografía anterior: no es el estado actual del backlog ni de
las decisiones económicas. El plan auditado del 2026-10-21 encontró 13 US abiertas y 34 tareas
no cerradas; #252 ya incorporó presupuesto individual/Tutor. Ver el apartado 14 y la matriz
vigente de EP-02. Los acuerdos funcionales de Facu posteriores sustituyen los pendientes
comerciales históricos que figuran abajo; F5/F7 y despliegue se mantienen separados.

Lectura MCP 2026-10-18, proyecto 1804026, épica #170. Francisco: usuario 855555.
No se modifica el tablero; los estados administrativos pueden estar desactualizados respecto de merges.

| US / tareas | Estado real | Evidencia y resultado propio | Pendiente / dueño externo |
|---|---|---|---|
| #7903; #7914–#7919 | US In progress; 7914/7916/7919 New; 7915/7917/7918 In progress | Ledger/balance/tests mergeados; se consolida evidencia de integración | Pagador/tarifa/agotamiento/429 no aprobados: Producto/Facu; no cerrar integral |
| #9837; #9846/9847/9849/9853/9856 | Done; tareas Closed | Registro físico durable mergeado, regresión de APIs agregadas | E2E real no se deduce de Done |
| #9838; #9857/9858/9860/9861/9866 | Done; tareas Closed | Tokens/costos/calidad y subtotales existentes, fixtures ampliados | C1 pendiente con Franco/Lucho |
| #9839; #9862–#9865 | Done; tareas Closed | Ledger canónico mergeado, no segundo ledger | Cobro comercial no habilitable sin política |
| #9840; #9867–#9871 | Done; tareas Closed | Resiliencia/failover conservados | No atribuirnos funcionalidades Picco |
| #9841; #9872/9873/9877 | In progress (US y esas tareas); 9874/9875/9876/9885 Closed | Pruebas/evidencia/documentación listas para revisión local | Descripciones viejas V142–V144 no son esquema actual; operador confirma persistente |
| #9842; #9880/9882 | US In progress; 9880 In progress; 9882 New; 9878/9879/9881 Closed | #190/#211/#220 MERGED: cierre técnico comprobable | Revisar coordinación migraciones; no reabrir PR histórica |
| #9843; #9883/9884/9887 | US In progress; 9883/9884 New; 9887 In progress; 9886 Closed | Puente Tutor OFF, guía de integración y límites precisos | Negocio/contexto aprobado y rollout: Producto/Facu |
| #9844; #9888/9890/9891 | US In progress; esas tareas New; 9889/9892 Closed | Atribución y reportes probados; guía para testing conjunto | Picco F7, autoridad F5/#177 y controles externos; no cerrar US completa |
| #8172; #8179–#8185 | US/tareas New, sin asignar | Delegación Back Office de calibración/modelos es otro alcance; se documenta frontera | Validación de su allowlist/contrato corresponde a sus dueños; no cerrar por pruebas de consumo |
| #10086/#10088/#10111/#10113/#10114 | New, sin asignar | Código Picco ya mergeado en varios recorridos; se reutiliza | Ownership Picco; 10114 requiere evidencia integrada, no solo tests locales |

No interpretar textos antiguos “UNCERTAIN”, V142 económica o #190 Draft como fuente de código:
los estados vigentes son HELD/EXPOSED/CONFIRMED/RELEASED y la correlación ampliada está en V157.

## 13. Preguntas para la sesión integrada

- **Franco/Lucho:** confirmar versión del cliente/slice, capability y tarjeta; qué GET concretos
  fallan y con qué request-id; usar strings monetarios y distinguir período de summary.
  La demo sintética de usuarios ya fue acordada por LLM (2026-10-19); confirmar con el operador
  su activación específica. Con el flag OFF, 404 sigue siendo esperado. Datos reales requieren
  otra aprobación; no se infiere de esta demo.
- **Seguridad/Infra:** ¿se garantiza puerto privado, JWT validado y X-* sanitizados también en proxy?
  ¿Qué versiones/ruta/base del Gateway están desplegadas? S1 no se utiliza en la integración
  acordada; reabrirla en el futuro requeriría otra aprobación explícita.
- **Picco:** identificar keys GLOBAL de prueba sin compartir secretos y evidencia de cadena Flyway
  del entorno. Sus fondos declarados no son créditos verificados en vivo.
- **Producto/Facu/F5:** pagador individual, costo proveedor sin margen, deuda tardía y agotamiento
  ya tienen decisiones registradas. Restan valores y activación operativa concretos, evidencia de
  aperturas históricas y autoridad F5; no impiden probar los reportes físicos.
- **Franco/Lucho:** C1 fue descartada de esta integración; se conservan las advertencias y DTO
  existentes. Una propuesta futura de calidad/NULL o resumen lógico requeriría otro acuerdo.
- **Otros módulos:** LLM_BUDGET_ALERT no tiene consumidor confirmado; score events y calibración
  institucional/por curso, cliente #194 y consumer Kafka OFF deben coordinarse en sus incrementos.
  No desarrollar pantallas, alertas ni contratos académicos desde este bloque.

## 14. Contratos financieros existentes y ampliación multidominio — 2026-10-21

La conformidad de Back Office cubre seis pantallas y ocho operaciones informativas, FE → Gateway
→ LLM mediante /api/llm. S1, C1, reporte GLOBAL por key y Kafka no son requisitos de ese panel.
Esa conformidad no acredita aceptación de las APIs financieras ni E2E/despliegue de esta rama.

Las cuatro APIs financieras ya existen desde #252; esta ampliación no agrega otras:

| Método y ruta bajo /api/llm | Uso y autorización |
|---|---|
| GET /me/ai-economic-balance?course_cohort_id={cohort} | Saldo propio, identidad y membresía comprobadas |
| GET /courses/{cohort}/ai-budget/students/{student}/balance | ADMIN o docente de la cohorte, según el contrato vigente |
| POST /courses/{cohort}/ai-budget/students/{student}/top-ups | Incremento autorizado, auditoría y UUID Idempotency-Key obligatorios |
| GET /courses/{cohort}/ai-budget/students/{student}/credits | Historial paginado de créditos, con el control vigente |

No confundir POST top-ups (incremento) con PUT de asignación (total absoluto), ni available_usd
financiero con remaining_usd informativo. Los importes financieros se representan con ocho
decimales; la entrada administrativa mantiene su precisión/rango existentes. Un costo desconocido
retiene capacidad y no se transforma en cero ni en tarifa fallback confiable.

Ejemplo de recarga, con UUID reales del entorno sintético y una clave nueva por comando:

```http
POST /api/llm/courses/{course_cohort_id}/ai-budget/students/{student_id}/top-ups
Authorization: Bearer <token-administrativo-no-publicar>
Idempotency-Key: <uuid-del-comando>
X-Request-Id: <correlacion>
traceparent: <contexto-w3c>
Content-Type: application/json

{"amount_usd":"0.2500","reason":"Ampliación de práctica sintética"}
```

El cliente no debe fabricar headers de identidad X-User-*/X-Service-*; los resuelve/sanitiza
el Gateway. Repetir el mismo comando/clave devuelve el resultado original sin otra recarga;
reutilizarla con otro destino o contenido es conflicto. Consultar luego balance y credits.
Probar también docente ajeno, alumno que intenta recargarse y fallo de auditoría sin escritura.

### Errores de admisión financiera (#7919)

Ejemplo de forma real del ProblemDetail del servicio; no significa que el guard RAG estudiantil
ya esté integrado o desplegado:

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json

{
  "type":"urn:tpi:llm:problem:ai-balance-exhausted",
  "title":"Operación económica de IA no disponible",
  "status":429,
  "detail":"No se autorizó una nueva operación de IA",
  "instance":"/api/llm/rag/chat",
  "error":"ai_balance_exhausted"
}
```

| error | HTTP | Interpretación y acción |
|---|---|---|
| ai_balance_exhausted | 429 | Sin capacidad para otra operación; no es rate limit ni se garantiza renovación por tiempo. Consultar saldo y gestionar recarga autorizada |
| operation_unavailable | 409 | Identidad/claim cerrado, en curso o replay no seguro. Conservar la identidad original y diagnosticar; no reenviar con otra clave para evadir el fencing |
| ai_pricing_unavailable | 503 | Sin precio/destino/cotas verificables. Corregir configuración, sin asumir precio cero |
| dependency_unavailable | 503 | No pudo completarse una dependencia durable. No interpretar timeout como rollback o ausencia de consumo |

No se inventa Retry-After para agotamiento monetario. No ocultar estos errores como abstención o
respuesta pedagógica exitosa. El agente conserva ruta construida sin contrato Tema 11 acordado;
su [adenda](tema-11-adenda-agente-borrador.md) documenta la extensión opt-in y la coordinación pendiente.

### Checklist integrado pendiente

- Confirmar SHA candidato realmente desplegado y contratos presentes, no exigir un SHA histórico.
- Validar cadena Flyway, incluida la divergencia histórica del servidor de Picco; no hacer repair.
- Actualizar todos los escritores antes de habilitar nuevos flujos financieros.
- Verificar ruta /api/llm, autenticación, sanitización, scopes y membresías de Courses reales.
- Usar cohortes, usuarios, importes y proveedores sintéticos; precios/destinos verificados para una prueba pagada autorizada.
- Conservar privacidad de usuarios OFF salvo demo específicamente autorizada y auditada.
- Probar los cuatro contratos financieros y los rechazos con Franco/Lucho; su frontend no se modifica desde este repositorio.
- Coordinar #230 antes de RAG_CHAT HTTP y contrato del agente antes de activarlo con chat-service.
- Registrar evidencias por request-id, respuesta y consulta SQL de solo lectura, sin tokens ni claves.

Las IT locales no acreditan estos pasos de plataforma.
