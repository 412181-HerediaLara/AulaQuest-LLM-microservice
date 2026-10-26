# Moderador configurable desde el backoffice: diseño

| | |
|---|---|
| **Fecha** | 2026-10-14 |
| **Estado** | Propuesta para revisión |
| **Dueño** | G03 `llm-service` (backend de llm-service y frontend del backoffice) |
| **Depende de** | G02 chat/notificaciones (API de administración del diccionario y de su configuración) |
| **Vista de referencia** | [`17-moderacion-backoffice-configurable-maqueta.html`](17-moderacion-backoffice-configurable-maqueta.html) (maqueta clickeable) |
| **Contrato relacionado** | `chat-service-moderation-contract` (espejo v3; contrato en español con D-8 y D-9) |

## 1. Objetivo

Que un ADMIN pueda cambiar desde el backoffice **cualquier valor operativo del moderador**, sin que ninguno
quede fijo en el código, y que un cambio que descalibre el moderador o rompa la coherencia entre servicios
nunca se aplique a ciegas: el sistema mide el impacto, propone una corrección y el admin decide.

### Criterios de éxito

1. Ningún valor operativo del catálogo (§3) se lee de `application.yml` en tiempo de ejecución. El yml solo
   siembra la versión 1 la primera vez que arranca el servicio.
2. Todo cambio crea una versión con autor, fecha y motivo. Volver atrás es activar una versión anterior.
3. Un cambio que supera la tolerancia de calibración muestra la comparación y una versión recalibrada antes de
   activarse. El admin elige activar la recalibrada, la suya con desvío o descartar.
4. Ningún cambio deja la cadena de tiempos rota (§5.3). Si el admin la rompe, el sistema rechaza el guardado y
   ofrece al menos un ajuste que la repara.
5. La pestaña funciona por el Gateway real con la sesión del ADMIN, sin modo workbench.

### Fuera de alcance

- Las reglas del contrato (§3.3): no son configurables.
- Las credenciales de los proveedores: ya las gestiona la pestaña **LLM → Proveedores** (slice 09); se enlaza.
- La configuración del Gateway: es de otro equipo. Su timeout se registra como un límite externo (§5.3).
- La moderación de otros canales que no sean el chat.

## 2. Contexto actual (verificado en el código, 2026-10-14)

| Pieza | Estado |
|---|---|
| Política de severidad | Versionada en base (`V95__moderation_policy_versions.sql`). Rutas `/api/llm/admin/moderation/policy/{versions,activations,responses,calibrations,versions/{v}/preview}`. Las instancias relen la política activa cada 30 s |
| Corpus y golden | Rutas `/api/llm/admin/moderation/corpus/**` y `/golden/**`. El golden tiene versiones (`V86`), pero el laboratorio lo muestra de solo lectura |
| Proveedores, tiempos, cola, cuotas | En `application.yml` (`llm.moderation.*`) y se leen con `@Value` al arrancar |
| Autorización de política y corpus | `ModerationCorpusAuthorization.requireManager()` usa `requireAdminAndScope(trustedService, scope)`: exige un usuario ADMIN **y** el servicio `backoffice-service` a la vez. Por el Gateway real eso no puede llegar junto (un token de persona no trae identidad de servicio, uno de servicio no trae roles). Hoy solo funciona en workbench |
| Patrón ADMIN por el Gateway | `GoldenSetAuthorization.requireModelAdmin()` → `GatewayUserSupport.requireAdminUserOr(...)`: si llega un usuario, exige rol ADMIN; si llega un servicio, aplica la regla de servicio y scope. Lo usan `ProviderCredentialAdminController` y `CourseModelAssignmentController`. `GoldenSetAuthorization.requireAdmin()` (el de `AiConsumptionController`) **no** sirve de modelo: llama al mismo `requireAdminAndScope` que el corpus |
| Prototipo de UI | `labs/angular/moderacion-demo` (Angular): pestañas Consola, Corpus y Política contra `/api/llm/admin/moderation/**` |
| Backoffice | `2026-PIV-TPI-FE`, `features/admin/slices`. LLM tiene `llm/providers`, `llm/models` y `llm/golden-set/*` |
| Chat | El diccionario está en `chat_moderation_dictionary` (`V23`, `V37`), recarga con `DICTIONARY_UPDATED`; el resto de su configuración está en su `application.yml`. Sus rutas de admin siguen el patrón `/api/notifications/admin/**` |
| Diccionario × corpus | Prueba cruzada con el código real de chat sobre los 160 casos de calibración y golden: llm-service se consulta en 3, ningún caso HIGH llega con aviso y 45 de 96 mensajes inocentes se bloquean localmente. Por eso la pestaña tiene que mostrar el resultado de **punta a punta**, no solo la calidad de la política |

## 3. Qué se configura

### 3.1 llm-service (G03)

| # | Grupo | Valores y límites | Protección |
|---|---|---|---|
| 1 | **Política de severidad** | Umbrales `media` y `alta` por proveedor, con `0 ≤ media < alta ≤ 1` · severidad por categoría del safeguard (`MEDIUM` o `HIGH`) · mapeo de cada categoría del proveedor a una de las 7 públicas · **tolerancia de recalibración** (§4.2) | Recalibrado |
| 2 | **Proveedores** | Por proveedor: `enabled`, posición en el orden, `model`, `call_timeout_ms` (100-5000), breaker (`failure_rate_threshold` 1-100 %, `minimum_calls` 1-100, `open_wait_ms` 1000-600000). Global: `routing_mode` (`PRIORITY` o `ROUND_ROBIN`) | Validado. Cambiar `model` → Recalibrado |
| 3 | **Tiempos y cola** | `total_timeout_ms` (100-10000) · `queue.max_attempts` (1-10) · `queue.retry_delay_ms` y `queue.max_retry_delay_ms` · `queue.call_timeout_ms` (100-30000) · `queue.ttl` (1 h-72 h) · `external.gateway_timeout_ms` (límite externo, §5.3) | Validado contra chat |
| 4 | **Corpus y golden** | Casos de calibración (alta, edición, baja). Golden: cada edición crea una versión nueva; nunca se edita una existente | Recalibrado |
| 5 | **Cuotas y retención** | `calls_per_minute` por proveedor (≥ 1) · `retention.days` (1-365) · `retention.reversed_days` (1-365) | Libre / Validado |

### 3.2 chat (G02)

| # | Grupo | Valores y límites | Protección |
|---|---|---|---|
| 6 | **Diccionario** | Términos (1-255 caracteres, únicos tras normalizar) o regex (compila, ≤ 255 caracteres, sin backtracking catastrófico: se rechaza si tarda > 50 ms contra un texto de 4096 caracteres). Categoría `EXPLICIT` (solo términos ofensivos en todo contexto) o `SUSPECT` (contrato §2, regla 7 (D-8)) | Validado + prueba cruzada contra el corpus (§5.4) |
| 7 | **Moderación en chat** | `llm.timeout_ms` (100-10000) · `llm.max_attempts` (1-5) · `llm.retry_delay_ms` (0-5000) · `hold_ttl` · `cache_llm_allow` (sí/no) · `notice.blocked` y `notice.pending` (1-300 caracteres) | Validado / Libre |

### 3.3 Lo que no se configura

No son valores por defecto: son reglas del contrato y de privacidad.

- Los valores `LOW/MEDIUM/HIGH`, las 7 categorías públicas y la tabla de combinaciones (LOW nunca bloquea;
  PENDING nunca se publica ni se aprueba solo).
- Que solo los SUSPECT llegan a llm-service, y la idempotencia por `message_id`.
- Privacidad: no hay texto en eventos ni en logs, y al alumno nunca se le muestra severidad ni categoría.
  `notice.pending` y `notice.blocked` son texto libre del admin, pero la vista avisa que no deben revelar datos
  de moderación.

## 4. Versiones, protección y recalibración

### 4.1 Modelo de versiones (igual para todo el catálogo)

```
borrador ──(medir)──► medido ──(activar)──► activo ──(se activa otra)──► histórico
     └──(descartar)──► descartado
```

- Una versión es inmutable una vez creada. Editar es crear otra.
- Solo una versión activa por grupo y por servicio.
- La activación registra: `version`, `activated_by` (`X-User-Id`), `activated_at`, `reason` (obligatorio,
  1-500), `mode` (`CALIBRATED`, `WITH_DEVIATION` o `NOT_APPLICABLE`).
- Primer arranque: si no hay ninguna versión, el servicio crea la versión 1 con los valores del yml, autor
  `system`, motivo «semilla inicial». Desde ahí el yml no se vuelve a leer para esos valores.

### 4.2 Tolerancia

Parte de la política (grupo 1), con estos dos valores:

- `max_new_false_positives` (≥ 0): falsos positivos nuevos permitidos contra la versión activa.
- `max_detection_drop_points` (0-100): puntos de detección que se pueden perder, por severidad.

### 4.3 Flujo de recalibración (grupos 1, 2-modelo y 4)

1. El admin guarda un borrador con motivo.
2. `POST .../versions/{v}/measure` corre la vista previa existente (`/policy/versions/{v}/preview`) contra el set
   de calibración y el golden, **con respuestas guardadas** (sin gastar cuota). Devuelve la comparación con la
   activa: falsos positivos, falsos negativos y detección por severidad y categoría.
3. Si el resultado está dentro de la tolerancia, la versión queda `medido` con `within_tolerance = true`.
4. Si no, el servicio llama al calibrador existente (`/policy/calibrations`) partiendo del borrador, crea una
   versión hija `v-r` (`recalibrated_from = v`) y la mide también.
5. El admin elige:
   - activar `v-r` → `mode = CALIBRATED`;
   - activar `v` → `mode = WITH_DEVIATION`, con un segundo motivo obligatorio;
   - descartar `v` (y `v-r`).
6. Si el calibrador no consigue una versión dentro de la tolerancia, igual devuelve la mejor que encontró, marcada
   `within_tolerance = false`, y la vista lo dice.

Si faltan respuestas guardadas para algún caso, la medición informa cuántas faltan y ofrece completarlas
(`/policy/responses/completions`, ya existe, con confirmación de la cantidad de llamadas).

Un **cambio de modelo** no tiene respuestas guardadas del modelo nuevo: la medición siempre empieza pidiendo
completarlas, con la cantidad de llamadas y el tiempo estimado según `calls_per_minute`. Mientras no estén
completas, la versión queda en `borrador` y no se puede activar como `CALIBRATED`; solo `WITH_DEVIATION`.

### 4.4 Validación (grupos 2, 3, 5, 6 y 7)

- Rangos de §3: `400 validation_error` con el campo.
- Reglas entre campos y entre servicios (§5.3): `422 inconsistent_configuration` con `violations[]` y
  `proposals[]`. Cada propuesta es un conjunto de cambios que deja todo consistente, con el servicio dueño de
  cada cambio. El admin elige una propuesta o corrige a mano.
- Deshabilitar todos los proveedores: `422` salvo que el pedido traiga `"manual_review_only": true`. Ese modo
  queda visible en el Resumen.

## 5. Integración

### 5.1 Enfoque elegido: directo por el Gateway

El backoffice llama a cada servicio con la sesión del ADMIN (cookie `fu_at`). El Gateway valida la sesión, borra
los `X-*` recibidos e inyecta `X-User-Id` y `X-User-Roles`. Cada servicio exige `ADMIN`.

Se descartó pasar por `backoffice-service`: es de otro equipo, no está en estos repositorios y obligaría a reenviar
unas 40 rutas. También se descartó «solo eventos», porque no permite validar de forma sincrónica.

```
Backoffice (slice 18-moderation) ──cookie──► API Gateway ──┬─► /api/llm/admin/moderation/**            llm-service
                                                           └─► /api/notifications/admin/moderation/**  chat
llm-service ──llm.events──► chat          chat ──chat.events──► llm-service y todas las instancias de chat
```

### 5.2 Rutas

**llm-service**, base `/api/llm/admin/moderation`, todas con `X-User-Roles ∋ ADMIN`:

| Ruta | Estado |
|---|---|
| `GET/POST /policy/versions` · `POST /policy/activations` · `GET /policy/activations` | Existe. Agregar `mode` y el segundo motivo |
| `GET /policy/versions/{v}/preview` · `POST /policy/calibrations` · `GET /policy/responses` · `POST /policy/responses/completions` | Existe |
| `POST /policy/versions/{v}/measure` | Nuevo (§4.3) |
| `GET/POST/PATCH/DELETE /corpus/cases`, `GET /corpus/{suggestions,export,categories}` | Existe |
| `GET /golden/versions` · `POST /golden/versions` | Escritura nueva (crea una versión) |
| `GET /settings` · `GET/POST /settings/versions` · `POST /settings/activations` | Nuevo: grupos 2, 3 y 5 |
| `POST /settings/versions/{v}/measure` | Nuevo: solo cuando cambia un `model` |
| `GET /status` | Nuevo: versiones activas, PENDING en cola, breakers, coherencia con chat |
| `GET /audit?from&to&group` | Nuevo: historial de activaciones de los grupos 1-5 |
| `GET /api/llm/internal/moderation/corpus/cases?set=` | Nuevo, **ruta de servicio** (no de admin): solo el cliente de tpi-notifications con scope `llm.moderation-corpus.read`, para la prueba cruzada (§5.4) |

**chat (G02)**, base `/api/notifications/admin/moderation`, todas con `ADMIN`:

| Ruta | Para qué |
|---|---|
| `GET/POST /dictionary/versions` · `POST /dictionary/activations` | Diccionario versionado |
| `POST /dictionary/test` | `{ "text": … }` → `{ "normalized", "status": ALLOWED|SUSPECT|BLOCKED_LOCAL, "matched" }`. No guarda el texto |
| `POST /dictionary/versions/{v}/impact` | Cuántos casos del corpus de llm-service pasarían a ser candidatos (§5.4) |
| `GET /settings` · `GET/POST /settings/versions` · `POST /settings/activations` | Grupo 7 |
| `GET /audit` | Historial del diccionario y de la configuración |

Errores: RFC 7807 con `error` y `request_id`, como el resto de los servicios.

### 5.3 Coherencia entre servicios

Reglas (se validan en el servicio que guarda):

| Regla | Dueño de cada lado |
|---|---|
| `provider.call_timeout_ms ≤ total_timeout_ms` (por cada proveedor habilitado) | llm |
| `total_timeout_ms + 200 ms ≤ chat.llm.timeout_ms` | llm ↔ chat |
| `chat.llm.timeout_ms < external.gateway_timeout_ms` | chat ↔ límite externo |
| `chat.llm.max_attempts × chat.llm.timeout_ms + (max_attempts − 1) × retry_delay_ms ≤ 10000` | chat |
| `chat.hold_ttl ≥ queue.ttl + 1 h` | chat ↔ llm |

- Cada servicio mantiene una **proyección** de la configuración activa del otro, a partir del evento de
  activación (§5.4). No se llaman por HTTP para validar.
- `external.gateway_timeout_ms` es un valor de llm-service que el admin carga para que coincida con
  `GATEWAY_TIMEOUT`. La vista avisa que modificarlo no cambia el Gateway.
- Si una propuesta toca a los dos servicios, el front activa primero la versión que **agranda** el margen y
  después la que lo usa. Si la segunda falla, la primera queda activa y la cadena sigue siendo válida.
- Si no hay proyección (el otro servicio todavía no publicó nada), el guardado se permite con una advertencia
  `coherence_unknown`, visible en el Resumen.

### 5.4 Eventos

Sobre según `contratos-kafka` v8 (snake_case), sin texto, con outbox.

| Evento | Tópico | Payload | Consumidores |
|---|---|---|---|
| `MODERATION_SETTINGS_ACTIVATED` | `llm.events` | `version`, `total_timeout_ms`, `provider_timeouts_ms{}`, `queue_ttl`, `queue_max_attempts`, `activated_by`, `reason`, `activated_at` | chat (proyección) |
| `MODERATION_POLICY_ACTIVATED` | `llm.events` | `version`, `mode`, `activated_by`, `reason`, `activated_at` | Auditoría del backoffice (opcional) |
| `MODERATION_CHAT_SETTINGS_ACTIVATED` | `chat.events` | `version`, `timeout_ms`, `max_attempts`, `retry_delay_ms`, `hold_ttl`, `activated_by`, `activated_at` | llm-service (proyección) |
| `DICTIONARY_UPDATED` | `chat.events` | `version`, `activated_by`, `activated_at` | Todas las instancias de chat (grupo por instancia) |

**Prueba cruzada del diccionario (contrato §12.1), sin texto de alumnos.** Para `/dictionary/versions/{v}/impact`,
chat pide a llm-service los casos del corpus con un endpoint de servicio nuevo,
`GET /api/llm/internal/moderation/corpus/cases?set=calibration|golden` (token de servicio de tpi-notifications, scope
`llm.moderation-corpus.read`). Corre su normalizador y su filtro reales sobre cada caso y devuelve:

```json
{ "version": 10,
  "matrix": { "publish": { "allowed": 48, "blocked_local": 45, "suspect": 3 },
              "block_medium": { "allowed": 8, "blocked_local": 32, "suspect": 0 },
              "block_high": { "allowed": 20, "blocked_local": 4, "suspect": 0 } },
  "targets": [ { "indicator": "high_holes", "value": 20, "target": 0, "met": false } ],
  "candidates": 3,
  "cases": [ { "id": "c-015", "set": "calibration", "result": "ALLOWED", "expected": "BLOCK_HIGH" } ] }
```

Solo se devuelven ids de caso, nunca texto. Si alguna meta no se cumple, el flujo es el de §4.3: el admin ve qué
casos fallan y elige entre corregir el borrador o activarlo con desvío y motivo (`mode = WITH_DEVIATION`). Las metas
se miden sobre el set de calibración; el golden solo se informa, para no sobreajustar el diccionario (contrato D-9).
Los textos del corpus son casos escritos por el equipo, no mensajes reales.

**Línea de base (2026-10-14).** Con el diccionario de `V23` + `V37` no se cumple ninguna meta: 20 casos HIGH no
llegan a llm-service, 4 HIGH se bloquean localmente como MEDIUM, 45 de 96 mensajes inocentes se bloquean y
llm-service se consulta en 3 de 160 casos. Detalle en `docs/registro/2026-10-15-moderacion-integracion/huecos-pendientes-moderacion.md` §A.

### 5.5 Propagación

| Servicio | Cómo toma un cambio |
|---|---|
| llm-service | Un `ModerationSettingsProvider` lee la versión activa al arrancar y cada 30 s (mismo mecanismo que la política). Ningún componente toma estos valores con `@Value`: router, resiliencia, cola y retención consultan al provider. Si cambia un timeout o el breaker, se reconstruye el `TimeLimiter`/`CircuitBreaker` de ese proveedor |
| chat | El diccionario recarga con `DICTIONARY_UPDATED` (grupo por instancia). La configuración del grupo 7 se relee al recibir su propio evento o cada 30 s |

### 5.6 Seguridad

- Corregir `ModerationCorpusAuthorization` (y los controladores de política) para aceptar a un usuario ADMIN que
  llega por el Gateway, con el mismo patrón que `GoldenSetAuthorization.requireModelAdmin()`
  (`GatewayUserSupport.requireAdminUserOr`). Se puede seguir aceptando `backoffice-service` como
  delegado (`admin-delegating-services`).
- El autor sale siempre de `X-User-Id`, nunca del cuerpo.
- `POST /dictionary/test` no registra el texto en logs.
- Las rutas internas (§5.4) aceptan solo el servicio y el scope indicados.

## 6. La vista

Ruta `/backoffice/llm/moderation`, menú LLM, solo ADMIN (mismo guard que `llm/providers`). Slice nuevo
`features/admin/slices/18-moderation` en `2026-PIV-TPI-FE`, con componentes del UI-KIT (`tpi-ui`).
Las pestañas Política y Corpus se portan de `labs/angular/moderacion-demo`.

| Pestaña | Contenido | Servicio |
|---|---|---|
| Resumen | Versiones activas, proveedores habilitados, PENDING en cola, calidad de la política activa, **detección de punta a punta** (diccionario × llm-service), metas de la prueba cruzada y chequeos de coherencia (§5.3) | llm `/status` + chat `/settings` y `/dictionary/versions/{activa}/impact` |
| Política | Editor de umbrales, severidad y mapeo, más la tolerancia. «Guardar borrador» y «Medir y activar». Diálogo con la comparación activa / borrador / recalibrada y las tres opciones | llm |
| Proveedores | Tabla con orden, habilitado, timeout y modelo, más el modo de ruteo, el breaker y el ritmo. Enlace a LLM → Proveedores para las keys | llm |
| Tiempos y cola | Cadena de tiempos visual (llm / chat / Gateway) con el error marcado y los botones de los ajustes propuestos. Campos de la cola y retención de chat | llm + chat |
| Corpus y golden | Lista con filtros y alta, edición y baja. Editar el golden crea una versión y dispara la medición | llm |
| Diccionario | Probador de texto, lista de términos y regex, matriz de la prueba cruzada del borrador contra la activa (con los casos que fallan cada meta) y activación | chat |
| Chat | Timeout, reintentos, caché, textos de aviso | chat |
| Historial | Activaciones de los dos servicios, juntas y en orden, con su modo (`calibrada`, `con desvío`) y el botón «volver a esta» | llm `/audit` + chat `/audit` |

Estados obligatorios en cada pestaña: carga, vacío, error del servicio (RFC 7807 en pantalla, con `request_id`),
servicio caído (el resto de las pestañas sigue funcionando) y sin permisos.

## 7. Datos nuevos

Todas las migraciones necesitan aprobación explícita antes de escribirse (`AGENTS.md` §3).

**llm-service** (desde la próxima migración libre; al 2026-10-17 la última es `V152`):

- `moderation_settings_version` (`version`, `payload jsonb`, `reason`, `created_by`, `created_at`,
  `recalibrated_from`).
- `moderation_settings_activation` (`version`, `mode`, `reason`, `deviation_reason`, `activated_by`,
  `activated_at`).
- Columnas `mode`, `deviation_reason` y `recalibrated_from` en la activación y en las versiones de política
  existentes; tolerancia dentro del `payload` de la política.
- `chat_settings_projection` (última configuración activa de chat, una fila).

**chat** (desde `V38`, a cargo de G02; deben coordinarse con las migraciones del documento de soluciones):

- `chat_moderation_dictionary_version` + activación. `chat_moderation_dictionary` pasa a referenciar la versión.
- `chat_moderation_settings_version` + activación.
- `llm_settings_projection`.

## 8. Pruebas

| Nivel | Qué se prueba |
|---|---|
| Unitarias (llm) | Validador de rangos y de cadena (§5.3) con todas sus reglas y propuestas; flujo de medición: dentro de tolerancia, fuera con recalibrada válida y fuera sin solución; semilla desde el yml solo en el primer arranque |
| Integración (llm, Testcontainers) | Activar settings cambia el timeout efectivo del router en ≤ 30 s; evento publicado por el outbox; proyección de chat actualizada desde `chat.events` |
| Autorización | ADMIN por el Gateway: 200. Sin ADMIN: 403. Sin identidad: 401. Workbench no es necesario |
| Frontend | Specs de cada pestaña: estados de carga, vacío y error; diálogo de recalibración con las tres opciones; cadena de tiempos que marca el error y aplica una propuesta |
| Punta a punta | Bajar `total_timeout_ms` por encima del de chat → 422 con propuestas → aplicar una → la cadena queda válida. Cambiar un umbral que agrega falsos positivos → aparece la recalibrada → activarla. Activar un diccionario → todas las instancias de chat recargan |
| Prueba cruzada | El impacto de un diccionario reproduce la línea de base de §5.4 con el diccionario de `V23` + `V37` (mismo resultado que el arnés `scripts/moderacion/prueba-cruzada-java/`). Un borrador que no cumple una meta muestra los casos que fallan y solo se activa con desvío y motivo. El endpoint de corpus rechaza a cualquier llamador que no sea el cliente de tpi-notifications con el scope |

Cobertura mínima del 90 % en llm-service, como exige el repo.

## 9. Plan por fases

| Fase | Contenido | Depende de |
|---|---|---|
| 1 | Autorización ADMIN directa (§5.6) y slice 18 con Política y Corpus portados del laboratorio | — |
| 2 | Settings versionados de llm-service (grupos 2, 3 y 5), provider en tiempo de ejecución, `/status` y `/audit` | Fase 1 y la aprobación de las migraciones |
| 3 | Medición y recalibración con elección (§4.3), tolerancia, golden editable | Fase 1 |
| 4 | Chat: API del diccionario y de settings, eventos y proyecciones. Pestañas Diccionario, Chat, Tiempos e Historial | G02 acepta la API (§10) |
| 5 | Validación cruzada completa (§5.3) y pruebas de punta a punta | Fases 2 y 4 |

Las fases 1 a 3 no dependen de G02 y ya dejan configurable todo lo de llm-service.

## 10. Riesgos y preguntas abiertas

| # | Tema | Qué hacer |
|---|---|---|
| R1 | G02 tiene que exponer la API de administración del diccionario y de su configuración (§5.2) | Llevar esta spec a G02. Sin eso, las fases 4 y 5 no avanzan |
| R2 | El código de chat dice que el backoffice ya publica `DICTIONARY-UPDATED`: puede existir otra pantalla de diccionario | Confirmar con el equipo de backoffice antes de la fase 4 para no duplicar |
| R3 | El ritmo del safeguard gratuito (~2/min) limita cuántas respuestas guardadas se pueden completar | La medición usa solo respuestas guardadas; completar faltantes pide confirmación de la cantidad de llamadas |
| R4 | `external.gateway_timeout_ms` puede quedar distinto de `GATEWAY_TIMEOUT` real | Advertencia en la vista; si el Gateway expone su configuración algún día, reemplazarlo por una lectura |
| R5 | Pasar a base lo que hoy está en yml toca componentes con `@Value` en todo el módulo de moderación | Hacerlo por grupo, con pruebas de regresión del router y de la cola |
| R6 | Pasar los términos ambiguos a SUSPECT (contrato D-8) multiplica los candidatos: en el corpus pasan de 3 a 77 de 160 solo con D6, y a unos 105 si además se agregan los disparadores de amenaza e insultos faltantes; el safeguard gratuito sostiene unas 2 llamadas por minuto | Medir PENDING a 20 candidatos por minuto en la prueba conjunta antes de activar; evaluar clave paga o más peso de omni para exámenes |
| R7 | Ajustar el diccionario mirando el golden lo sobreajusta y el golden deja de servir de examen | Metas sobre el set de calibración; el golden solo se informa (contrato D-9) |
| R8 | La calibración de la política se hizo con casos que hoy no llegan a llm-service | Recalibrar después de corregir el diccionario y reportar las dos métricas: sobre lo que llega y de punta a punta |
