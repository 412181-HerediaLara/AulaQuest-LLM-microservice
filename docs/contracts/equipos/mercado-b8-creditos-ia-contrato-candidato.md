# Mercado ↔ LLM — Contrato técnico candidato v1 de Créditos de IA (B8)

> **PROPUESTO — DESHABILITADO.**
> Respuesta de G03 / `llm-service` a la propuesta Mercado v0.1 (2026-11-02). Las rutas existen solo
> como código apagado (`llm.credits.market.enabled` ausente = sin beans).
>
> **Actualización 2026-11-10 (#416, opción B):** el verificador monetario de producción
> (`AccountingHoldVerifier`) consulta el hold en Accounting con la identidad propia de `llm-service`,
> y el docente aprovisiona el cupo de su oferta con `POST /api/llm/v2/credits/courses/{course}/market/pools`.
> Con el flag encendido, los defaults ya son la identidad y los scopes publicados en `tpi-system-compose`.
> **Sigue faltando, y solo lo puede decidir G03:** activar la economía `MANAGED` en las cohortes que
> vendan créditos (ADR-031). Sin eso, el link y el aprovisionamiento responden que la cohorte no está gestionada.

**Fecha:** 2026-11-02 · **Contrato:** `b8-candidate-2` · **Rama de incremento:**
`feature/g03-b8-cierre-interno`. B8 base ya integrado en `origin/develop`:
`6a8bd7ffc`, merge PR #386. Las menciones históricas «sin push/sin PR» de los adjuntos
no describen ese baseline. La publicación de la rama no habilita el canal ni aprueba el contrato.

Revisión 2 reemplaza al candidato 1: igualdad exacta del paquete autorizado por G03,
rechazo seguro de caps sin definición y formato decimal de oferta. La semántica cambia;
por eso responde una versión nueva aunque conserve nombres y rutas. **Aprobación funcional
G03 no equivale a ratificación HTTP, monetaria o M2M.**

## 1. Alcance aceptado y fronteras

G03 acepta la dirección funcional de Mercado v0.1: paquetes fijos, compra directa, sin subastas en
v1, Mercado orquestador, LLM autoridad económica, Accounting autoridad monetaria, secuencia
**reserva → hold → débito → acreditación → finalización** y las siete operaciones.

| LLM decide | Mercado decide | Mercado acuerda con Accounting |
|---|---|---|
| Financiación, cupo vendible, reserva, acreditación, deuda previa, protección, congelación | Oferta, precio en monedas, catálogo, orden, saga, recuperación comercial | Hold, débito, prueba monetaria, TTL, compensación |

El precio en monedas **nunca** viaja a LLM ni modifica `CREDITS_V1` (USD 1 = 100.000 créditos).

## 2. Identificadores y tipos

| Campo | Tipo en LLM | Origen / regla |
|---|---|---|
| `order_id` | UUID (texto canónico) | `order_ref` externo de Mercado. Identidad estable de toda la compra. LLM lo guarda como `order_reference` junto con el servicio llamador. |
| `offer_id` | string decimal de Long positivo (1–9223372036854775807), sin ceros iniciales | Confirmado por Mercado como propuesta de frontera y aceptado G03. Identidad igual a la del cupo. Republicar con otro ID exige otro cupo; estabilidad al reactivar pendiente. |
| `capacity_pool_id` | UUID opaco | Emitido por LLM (`credit_market_caps.id`). |
| `reservation_id` | UUID opaco | Emitido por LLM (`credit_market_orders.id`). Opcional en los comandos posteriores: si se perdió, se recupera por `order_id`. |
| `organization_id` | UUID | Obligatorio en todo cuerpo de comando (ausente → 400 `invalid_request`). Debe ser igual a la organización del token técnico firmado (`X-Organization-Id` inyectado por el Gateway); distinto → 403 `context_mismatch`. |
| `cohort_id` | UUID | Mercado confirmó que su `course_id` identifica la cohorte lógica. LLM exige UUID; falta garantía de formato de Cursos. |
| `student_id` | UUID | Usuario de Identity. Mercado verifica pertenencia del comprador a la cohorte; LLM no consulta matrícula (pendiente acordar si debe hacerlo). |
| `credits_quantity` | entero positivo, múltiplo de 10, máximo 9999999999990 | Una orden nueva compra **exactamente un paquete** autorizado por G03: igualdad con `package_credits`, no múltiplo. Paquete de 5000: 5000 válido, 7000 y 10000 rechazados. Dos paquetes requieren dos órdenes con `order_ref` distintos. |
| `hold_id` | string opaco ≤ 120 | Emitido por Accounting. **Es un puntero, nunca una prueba.** |

## 3. Transporte y seguridad

- HTTP request/response, JSON `snake_case`, solo a través del API Gateway. Prefijo propuesto
  `/api/llm/internal/v1/credit-market`. Ningún tópico Kafka.
- Cabeceras obligatorias: `X-Request-Id`, `traceparent` (W3C). Sin ellas → 400.
- **Lo que existe:** el Gateway inyecta `X-Principal-Type=service`, `X-Service-Id`,
  `X-Service-Scopes` y `X-Organization-Id` (DEC-08); LLM no valida JWT.
- **Lo que implementa LLM:** acepta solo `X-Principal-Type=service`, sin usuario delegado, con
  `X-Service-Id` en una lista aprobada y la autoridad requerida en los scopes. La lista y los
  nombres de autoridad son configuración (`llm.credits.market.allowed-services`,
  `llm.credits.market.purchase-authority`, `llm.credits.market.pool-authority`); sus defaults son
  los publicados en el registro de `tpi-system-compose` y un valor vacío sigue siendo 403.
- **Capacidades separadas (nombres candidatos acordados con Mercado):**
  `llm.credit-purchase.manage` (reservar, consultar orden, acreditar, cancelar) y
  `llm.credit-pool.manage` (vincular, consultar y cerrar cupo). La una no habilita la otra.
- **Capacidad de reposición (2026-11-16, PENDIENTE DE ACUERDO):** la operación 8 compromete
  capacidad de la cohorte, así que no entra en `llm.credit-pool.manage`. Usa su propia autoridad,
  `llm.credits.market.replenish-authority`, **vacía por defecto** (toda llamada 403). Nombre
  candidato: `llm.credit-pool.replenish`. Para habilitarla hace falta acordarla con Mercado,
  publicarla en `tpi-system-compose` (LLM la ofrece, `market-service` la necesita) y configurarla.
- **Registro (Identity/Gateway):** `tpi-system-compose` ya publica que `llm-service` ofrece ambos
  scopes y que `market-service` los necesita (con `organization_assert` hacia `llm-service`). LLM a
  su vez necesita `accounting.account.read` hacia `accounting-service` para el verificador (§4.5).
- Usuarios humanos, delegados, workbench y endpoints ADMIN/docente quedan siempre excluidos.

### 3.1 Configuración de habilitación

El canal se habilita solo por configuración, sin cambio de código. Ausente o `false` mantiene el
comportamiento actual (sin beans); encendido pero con la lista o alguna autoridad vacía, toda
llamada responde 403.

| Variable de entorno | Propiedad Spring | Default |
|---|---|---|
| `LLM_CREDITS_MARKET_ENABLED` | `llm.credits.market.enabled` | `false` |
| `LLM_CREDITS_MARKET_ALLOWED_SERVICES` | `llm.credits.market.allowed-services` | `market-service` |
| `LLM_CREDITS_MARKET_PURCHASE_AUTHORITY` | `llm.credits.market.purchase-authority` | `llm.credit-purchase.manage` |
| `LLM_CREDITS_MARKET_POOL_AUTHORITY` | `llm.credits.market.pool-authority` | `llm.credit-pool.manage` |
| `LLM_CREDITS_MARKET_REPLENISH_AUTHORITY` | `llm.credits.market.replenish-authority` | *(vacío: deniega)* |
| `LLM_CREDITS_MARKET_ACCOUNTING_BASE_URL` | `llm.credits.market.accounting.base-url` | `${app.gateway-url}` |
| `LLM_CREDITS_MARKET_ACCOUNTING_AUDIENCE` | `llm.credits.market.accounting.audience` | `accounting-service` |
| `LLM_CREDITS_MARKET_ACCOUNTING_SCOPE` | `llm.credits.market.accounting.scope` | `accounting.account.read` |
| `LLM_CREDITS_MARKET_ACCOUNTING_TIMEOUT_MS` | `llm.credits.market.accounting.timeout-ms` | `2000` |

Mapeo ruta → autoridad exigida:

| Método y ruta | Autoridad |
|---|---|
| `POST /pools/link` | `llm.credit-pool.manage` |
| `GET /pools/{capacity_pool_id}` | `llm.credit-pool.manage` |
| `POST /pools/{capacity_pool_id}/closure-requests` | `llm.credit-pool.manage` |
| `PUT /orders/{order_id}/reservation` | `llm.credit-purchase.manage` |
| `GET /orders/{order_id}` | `llm.credit-purchase.manage` |
| `POST /orders/{order_id}/delivery` | `llm.credit-purchase.manage` |
| `POST /orders/{order_id}/cancellation` | `llm.credit-purchase.manage` |
| `POST /pools/{capacity_pool_id}/replenishments` | `llm.credits.market.replenish-authority` (candidato `llm.credit-pool.replenish`) + docente verificado |

## 4. Operaciones

| # | Operación | Método y ruta propuestos | Capacidad |
|---|---|---|---|
| 1 | Vincular cupo | `POST /pools/link` | cupos |
| 2 | Consultar cupo | `GET /pools/{capacity_pool_id}?cohort_id=` | cupos |
| 3 | Reservar | `PUT /orders/{order_id}/reservation` | compra |
| 4 | Consultar por orden | `GET /orders/{order_id}?cohort_id=` | compra |
| 5 | Acreditar | `POST /orders/{order_id}/delivery` | compra |
| 6 | Cancelar reserva | `POST /orders/{order_id}/cancellation` | compra |
| 7 | Solicitar cierre | `POST /pools/{capacity_pool_id}/closure-requests` | cupos |
| 8 | Reponer cupo (2026-11-16) | `POST /pools/{capacity_pool_id}/replenishments` | reposición |

Todas las respuestas llevan `contract_version: "b8-candidate-2"` y cantidades en **créditos
enteros** (`credits_policy: "CREDITS_V1"`), redondeadas hacia abajo para no sobrestimar capacidad.

### 4.1 Vincular cupo (decisión: vincular, no crear)

`POST /pools/link` es una **consulta inocua por oferta**: no crea ni modifica nada.
Comprueba que `credits_quantity == package_credits` ya autorizado en PostgreSQL y
responde el valor almacenado. Cupo sin definición → 409 `package_not_configured`;
valor distinto → 409 `package_mismatch`. Nunca guarda el primer valor de Mercado.

**Mercado no crea cupos.** Un actor G03 facultado aprovisiona el cupo sobre el núcleo
(`MarketCapacityPort.configureCap`, comando humano con contexto financiero, versión optimista y
financiación elegible) usando el `offer_id` de Mercado. Mercado solo lo **vincula** y lee.
Motivo verificable: crear un cupo compromete financiación real que solo una persona autorizada
puede apartar; dar ese poder a una identidad comercial sería entregarle autoridad económica.
El comando interno `MarketCapacityPort.bindPackage(PackageBinding)` define el tamaño
sobre un cupo DIRECT existente, con contexto humano G03 previamente autorizado, evidencia,
Idempotency-Key y versión. Journal `market.cap.package` y lock de cohorte compartido con
reserva/cierre. No es una ruta Mercado ni una nueva API humana. La definición es única e
inmutable: replays iguales no cambian el cupo; otra cantidad produce conflicto sin efectos.
La primera definición requiere OPEN y versión vigente; no reinterpreta órdenes antiguas,
aun si contienen otra cantidad. No crea fondos, no aumenta capacidad, no transfiere ofertas.

**Ruta humana de aprovisionamiento (2026-11-10):** el docente de la cohorte lo hace con
`POST /api/llm/v2/credits/courses/{course}/market/pools` (`credit-economy.openapi.json` 0.3.0),
con `llm.budget.write` efectivo y membresía docente con escritura, como un pedido de fondos. Cuerpo
`{ "offer_id": "1234", "package_credits": 5000, "packages": 20 }`: compone `configureCap` (cupo de
`packages × package_credits` sacado de la capacidad propia de la cohorte, sin crear créditos) y
`bindPackage`. Repetirlo devuelve el mismo cupo; otro paquete, capacidad insuficiente o cohorte no
`MANAGED` → 409. Flujo: el docente publica la oferta en Mercado (queda inactiva con 409
`MARKET_OFFER_INACTIVE` y su `offer_id`), aprovisiona el cupo con ese id y la reactiva.

```http
POST /api/llm/internal/v1/credit-market/pools/link
{ "organization_id": "c577a9d8-f534-4f84-80ef-402d543af742",
  "cohort_id": "8d1c2a7e-5b1f-4c36-9b7e-2f0e7a0c9a11",
  "offer_id": "1234", "credits_quantity": 5000 }
```
```json
{ "contract_version": "b8-candidate-2", "capacity_pool_id": "3f0b…", "state": "OPEN", "version": 2,
  "credits_policy": "CREDITS_V1", "allocated_credits": 10000, "available_credits": 10000,
  "reserved_credits": 0, "restricted_credits": 0, "delivered_credits": 0,
  "package_credits": 5000, "packages_available": 2 }
```
Errores: 404 `capacity_pool_not_found` (no hay cupo aprovisionado para esa oferta), 404
`context_not_found` (cohorte inexistente, no gestionada o de otra organización; no se distingue),
400 `invalid_request` (cantidad no múltiplo de 10, etc.).

### 4.2 Consultar cupo

Mismo cuerpo de respuesta sin `package_*`. Significado de cada monto:

| Campo | Significado |
|---|---|
| `allocated_credits` | Capacidad que el cupo todavía tiene comprometida (incluye reservada y restringida). |
| `available_credits` | Reservable ahora: solo respaldo activo y aprobado, y solo si `state=OPEN`. |
| `reserved_credits` | Retenido por órdenes `RESERVED` o `RECONCILIATION_REQUIRED`. |
| `restricted_credits` | Parte del cupo cuyo respaldo está congelado o en revisión. Mercado debe suspender ventas nuevas afectadas. |
| `delivered_credits` | Histórico entregado; no es otro saldo. |

`state`: `OPEN`, `CLOSING` (cierre solicitado), `CLOSED` (cierre efectivo).

### 4.3 Reservar

```http
PUT /api/llm/internal/v1/credit-market/orders/2a736bb0-4d28-4b29-8cbd-b71c4c0c3301/reservation
{ "organization_id": "c577a9d8-…", "cohort_id": "8d1c2a7e-…", "offer_id": "1234",
  "capacity_pool_id": "3f0b…", "student_id": "5e2d…", "credits_quantity": 5000 }
```
```json
{ "contract_version": "b8-candidate-2", "order_id": "2a736bb0-…", "reservation_id": "9a41…",
  "capacity_pool_id": "3f0b…", "organization_id": "c577a9d8-…", "cohort_id": "8d1c2a7e-…",
  "student_id": "5e2d…", "credits_quantity": 5000, "reservation_status": "RESERVED",
  "delivery_status": "NOT_DELIVERED", "version": 1 }
```
- Atómica y durable bajo el lock de cohorte del núcleo: dos compradores del último paquete nunca
  obtienen ambos `RESERVED`.
- Capacidad insuficiente **no es un error**: 200 con `reservation_status: "REJECTED"` y
  `rejection_code: "INSUFFICIENT_CAPACITY"`. Es durable: el mismo `order_id` siempre devolverá
  `REJECTED`; para reintentar se crea otra orden. Mercado **no debe cobrar** una orden `REJECTED`.
- Cupo en `CLOSING`/`CLOSED` → 409 `capacity_pool_closed`. `offer_id` que no corresponde al
  `capacity_pool_id` → 404 `capacity_pool_not_found`.
- Cupo sin paquete autorizado → 409 `package_not_configured`; cantidad distinta → 409
  `package_mismatch`, antes de registrar orden/comando/postings. La validación del núcleo
  ocurre bajo el lock, también ante una carrera con definición/cierre.
- Caps históricos quedan con NULL en V211, sin backfill supuesto. No venden órdenes nuevas.
  Replays, consulta, cancelación y entrega conservan la cantidad original sin exigir igualdad
  retroactiva. G03 puede definir un paquete para ventas futuras sin reescribir compromisos.
- **No hay TTL ni vencimiento automático** de reservas en LLM.

### 4.4 Consultar por orden

`GET /orders/{order_id}?cohort_id=` devuelve la misma forma que 4.3 y, cuando está entregada,
el bloque `delivery` (§6). Funciona aunque Mercado nunca haya recibido `reservation_id`. Aislada por
**organización firmada + servicio llamador + cohorte**: otro servicio, otra organización u otra
cohorte reciben 404, sin distinguir si la orden existe.

`reservation_status`: `RESERVED`, `REJECTED`, `CANCELLED`, `DELIVERED`,
`RECONCILIATION_REQUIRED` (estado del núcleo; ninguna operación B8 lo produce hoy, pero un
consumidor debe tratarlo como reserva viva no cancelable sin conciliación).

### 4.5 Acreditar

```http
POST /orders/{order_id}/delivery
{ "organization_id": "…", "cohort_id": "…", "reservation_id": "9a41…", "hold_id": "accounting-hold-ref" }
```
LLM pregunta **a la autoridad monetaria** (puerto `MonetaryDebitVerificationPort`) por ese hold y
acredita solo si la respuesta es `COMMITTED` **y** vincula la misma organización, cohorte, alumno,
orden, `offer_id`, cantidad de créditos y hold que LLM ya tiene ligados a la reserva, con
`order_type=DIRECT_PURCHASE` (opción B de #416). La oferta sale del cupo y la cantidad de la orden
durable, nunca del cuerpo: un débito por un paquete menor o por otra oferta con el mismo `order_id`
no acredita. El precio en monedas no viaja a LLM y LLM no lo compara.

El adaptador `AccountingHoldVerifier` lee `GET /api/accounting/holds/{hold_id}` por el Gateway con
token propio de `llm-service` (audience `accounting-service`, scope `accounting.account.read`,
organización de la orden en el token: un hold de otra organización es 404). Mapea `PENDING → HELD`,
`COMMITTED`, `RELEASED`; un `PENDING` vencido sigue `HELD` hasta que Accounting lo libere (Accounting
garantiza que ya no lo confirma). Las identidades se comparan como UUID, no por escritura.

| Respuesta de la autoridad | Resultado |
|---|---|
| `COMMITTED` y vínculo exacto | 200 `DELIVERED` (una sola vez) |
| `HELD` (retenido, no debitado) | 422 `payment_held`, `retryable: true` |
| `RELEASED` (liberado/rechazado/vencido) | 422 `payment_released` |
| Evidencia completa pero contradictoria (otro tenant, cohorte, alumno, orden, oferta, cantidad u hold; otro `order_type`; `hold_id` que no es UUID, sin consultar a Accounting) | 422 `payment_evidence_mismatch` |
| Evidencia incompleta o ilegible (falta algún campo, estado desconocido), 4xx/5xx, timeout o sin token de servicio | 503 `payment_unverifiable`, `retryable: true` |

Respaldo congelado o en revisión → 409 `delivery_blocked`, `retryable: true` (§7). Orden
cancelada/rechazada → 409 `order_state_conflict`. Mismo `order_id` con otro `hold_id` después de
entregar, o `reservation_id` distinto → 409 `idempotency_conflict`. Reintento idéntico → 200 con
el mismo resultado durable, sin segunda acreditación.

### 4.6 Cancelar reserva

Mismo cuerpo; `hold_id` opcional (ausente = "nunca conocí el hold"). LLM libera la reserva **solo**
si la autoridad confirma un estado **terminal sin débito** (`RELEASED`) para esa orden. Sin
`hold_id`, el adaptador busca el único hold de la orden con
`GET /api/accounting/holds?course_id=&student_id=&order_id=` y lo verifica completo; si no existe
(404) la respuesta es 503 `payment_unverifiable`: una búsqueda vacía no prueba ausencia.

| Situación | Resultado |
|---|---|
| `RELEASED` | 200 `CANCELLED`; capacidad vuelve al cupo, una sola vez |
| `HELD` | 422 `payment_held` (liberar el hold primero) |
| `COMMITTED` | 409 `payment_committed`: hay que acreditar, no cancelar |
| Sin respuesta, o ningún hold para la orden en Accounting | 503 `payment_unverifiable` |
| Orden ya entregada | 409 `already_delivered` |
| Orden ya `CANCELLED` o `REJECTED` | 200 con el estado actual, sin efecto |

Cancelación y acreditación concurrentes se serializan con el lock por orden del núcleo; dado que
`COMMITTED` y `RELEASED` son terminales y excluyentes en Accounting, no pueden ganar ambas.

### 4.7 Solicitar cierre

`POST /pools/{capacity_pool_id}/closure-requests` con `organization_id` y `cohort_id`.
Repetible y monótono (nunca reabre):

1. Pasa `OPEN → CLOSING`: desde ese instante ninguna reserva nueva (serializado con las reservas).
2. Libera solo la capacidad **libre y con respaldo activo** del cupo; nunca reservas ni entregas.
3. Pasa a `CLOSED` cuando no quedan capacidad comprometida ni órdenes `RESERVED`/`RECONCILIATION_REQUIRED`.

Respuesta: forma de §4.2 + `released_credits` (liberado por esta solicitud) y
`commitments_pending`. Mercado repite la solicitud tras resolver cada orden pendiente hasta ver
`CLOSED`. Capacidad congelada del cupo no se libera hasta reactivarse o sustituirse.

Sobre la capacidad de un cupo, B8 hace dos cosas: liberar el remanente libre **al cerrar** y
**reponer** un cupo abierto con paquetes nuevos (operación 8, §4.8). Lo que sigue cerrado hasta un
acuerdo comercial es **reducir un cupo abierto** sin detener las ventas (el núcleo rechaza hoy esa
reducción en `requireCapRelease`, y la reposición no pasa por ahí). Son operaciones distintas, no
una contradicción.

### 4.8 Reponer cupo (operación 8, 2026-11-16)

**Problema que resuelve.** Mercado puede subir `total_stock` de una oferta con
`PATCH …/catalog/manage/{offerId}`, pero eso no compromete Créditos en LLM: las unidades nuevas no
tienen respaldo y cada compra termina `REJECTED`. La reposición agrega capacidad respaldada al
**mismo** cupo de la **misma** oferta. No crea otro cupo ni otra oferta, así que Mercado conserva
su único `capacity_pool_id` por oferta y las órdenes históricas no cambian de cupo.

**Quién decide.** Comprometer capacidad de la cohorte es una decisión del docente. Hay dos
entradas al mismo caso de uso:

- **Docente directo:** `POST /api/llm/v2/credits/courses/{course}/market/pools/{capacity_pool_id}/replenishments`
  (`credit-economy.openapi.json` 0.9.0): sesión docente, `llm.budget.write` y membresía con
  escritura. El frontend puede llamarla y después pedirle a Mercado que suba el stock.
- **Mercado reenvía al docente (esta operación):** Mercado ya autenticó al docente en su propio
  flujo. Llama con su identidad de servicio y declara en `requested_by` quién lo pidió. LLM **no**
  confía en esa declaración: verifica en Identity que ese usuario tenga `llm.budget.write` en la
  organización firmada y en Cursos que tenga membresía con escritura en la cohorte. Si no, 403
  `requester_not_authorized` sin efectos. No se usa `X-Delegated-User` ni se suplanta una sesión.

**Request.**

```http
POST /api/llm/internal/v1/credit-market/pools/{capacity_pool_id}/replenishments
X-Request-Id: …   traceparent: …   (inyectados como en el resto del canal)
{ "organization_id": "c577a9d8-…", "cohort_id": "8d1c2a7e-…",
  "offer_id": "1234", "package_credits": 20000,
  "additional_packages": 10, "expected_version": 3,
  "replenishment_id": "5b0e…", "requested_by": "7f3a…",
  "evidence": "Reposición de stock" }
```

| Campo | Regla |
|---|---|
| `capacity_pool_id` (ruta) | El cupo que la oferta ya tiene vinculado. |
| `organization_id` | Igual a la organización firmada; si no, 403 `context_mismatch`. |
| `cohort_id` | Cohorte del cupo; debe estar `MANAGED`. |
| `offer_id` | La oferta del cupo. Otra oferta de la misma cohorte: 409 `offer_mismatch`. |
| `package_credits` | El paquete que vende la oferta; debe ser el del cupo (inmutable). Distinto: 409 `package_mismatch`. |
| `additional_packages` | **Delta positivo** (1..100000), nunca un total. 0, negativo, decimal o ausente: 400. |
| `expected_version` | `version` leída en `GET /pools/{id}`. Solo la cambian reposiciones, cierres y la definición del paquete; **las compras y entregas no**. |
| `replenishment_id` | Identidad estable de ese aumento de stock en Mercado (UUID). Es la clave idempotente. |
| `requested_by` | UUID del docente que lo pidió en Mercado. |
| `evidence` | Opcional (≤200). Por defecto `market-replenishment:{replenishment_id}`. Forma parte de la identidad: en un reintento, mandarla igual. |

**Qué hace LLM**, en una sola transacción bajo el lock de la cohorte (el mismo que toman reservas,
entregas, cierres y cambios de respaldo):

1. Verifica servicio, autoridad de reposición, organización y docente.
2. Exige cohorte `MANAGED`, cupo `DIRECT` de esa organización y cohorte, misma oferta, paquete
   igual, estado `OPEN` y versión igual a `expected_version`.
3. Compromete exactamente `additional_packages × package_credits` Créditos **libres y usables**
   de la cohorte: solo respaldo `ACTIVE` y `APPROVED`. Nunca usa respaldo congelado o en revisión,
   aportes docentes `PENDING` ni capacidad ya comprometida en alumnos, otros cupos o reservas. Es
   la misma regla que el aprovisionamiento inicial.
4. Registra un único comando `market.cap.replenish` (auditoría: servicio, docente, request id,
   traceparent) y sube la versión del cupo en uno.

Si algo falla, no queda nada: ni comando, ni lotes, ni cambio de versión ni reserva parcial.

**Response 200.**

```json
{ "contract_version": "b8-candidate-2", "replenishment_id": "5b0e…", "command_id": "9c1d…",
  "capacity_pool_id": "3f0b…", "offer_id": "1234",
  "added_packages": 10, "added_credits": 200000, "package_credits": 20000,
  "resulting_version": 4,
  "pool": { "contract_version": "b8-candidate-2", "capacity_pool_id": "3f0b…", "state": "OPEN",
            "version": 4, "credits_policy": "CREDITS_V1", "allocated_credits": 200000,
            "available_credits": 200000, "reserved_credits": 0, "restricted_credits": 0,
            "delivered_credits": 200000, "package_credits": 20000, "packages_available": 10 } }
```

`replenishment_id` repite el del pedido. `command_id` es el comando durable de LLM (auditoría) y es el
mismo en cada replay. `resulting_version` es la versión que produjo esta
reposición. `pool` es el cupo actual: en un replay puede reflejar cambios posteriores.

**Ejemplo (el de la consigna).** Cohorte con 1.000.000 de Créditos. Oferta `1234` con 10 paquetes
de 20.000: el cupo compromete 200.000. Después de 10 entregas: `available_credits=0`,
`packages_available=0`, `state=OPEN`, `delivered_credits=200.000`. Reponer 10 compromete 200.000
más (la cohorte baja de 800.000 a 600.000 libres) y deja `packages_available=10` en el mismo cupo.
Reponer 20 compromete 400.000. Con 100.000 libres, pedir 10 (200.000) da 409
`insufficient_cohort_capacity` y no cambia nada.

**Errores.**

| HTTP | `code` | `retryable` | Qué hacer |
|---|---|---|---|
| 400 | `invalid_request` | no | Corregir el cuerpo. |
| 403 | `caller_not_authorized`, `context_mismatch` | no | Configuración o identidad técnica. |
| 403 | `requester_not_authorized` | no | El docente no tiene `llm.budget.write` en la organización o no es docente con escritura de la cohorte; no subir stock. |
| 503 | `requester_unverifiable` | sí | Identity o Cursos no respondieron al verificar al docente; nada se escribió: reintentar el mismo cuerpo. |
| 404 | `capacity_pool_not_found` | no | Cupo inexistente, de otra cohorte/organización o de subasta. |
| 404 | `context_not_found` | no | Cohorte inexistente, de otra organización o no `MANAGED`. |
| 409 | `capacity_pool_closed` | no | `CLOSING`/`CLOSED`: no se repone; hace falta oferta nueva. |
| 409 | `capacity_pool_version_conflict` | no | Releer `GET /pools/{id}` y decidir de nuevo con un `replenishment_id` nuevo. |
| 409 | `offer_mismatch`, `package_not_configured`, `package_mismatch` | no | Vínculo o paquete equivocado. |
| 409 | `idempotency_conflict` | no | Mismo `replenishment_id` con otro cuerpo. |
| 409 | `insufficient_cohort_capacity` | sí | La cohorte no tiene capacidad libre; reintentar después de que G03 sume fondos. |
| 409 | `cohort_capacity_restricted` | sí | Solo alcanzaría con respaldo congelado o en revisión; esperar a G03. |
| 500 / 503 | `credit_market_internal_error` / `credit_market_unavailable` | — | Resultado desconocido: reintentar **el mismo cuerpo**. |

**Idempotencia y resultado incierto.** La identidad es `replenishment_id` + servicio, dentro de la
organización. El mismo cuerpo devuelve la misma reposición aunque el cupo haya cambiado después: no
compromete dos veces. El mismo `replenishment_id` con otro cuerpo **o con otro `requested_by`** es
409 `idempotency_conflict`, sin efectos. Ante timeout o 5xx, Mercado **no** sube el
stock: repite exactamente el mismo pedido hasta obtener 200 o un 4xx. Un `replenishment_id` nuevo
para el mismo intento podría reponer dos veces.

**Concurrencia.** Dos reposiciones con la misma `expected_version` tienen un solo ganador; la otra
recibe `capacity_pool_version_conflict`. Una reposición compite sin conflicto con reservas y
entregas del mismo cupo: las órdenes conservan su cupo, su monto y su reserva, y la capacidad nueva
se suma a la que queda. Contra un cierre gana el primero: si cierra antes, la reposición recibe
`capacity_pool_closed`; si repone antes, el cierre libera también lo agregado. Nunca se reabre un
cupo.

**Qué hace Mercado después.**

1. Persistir la respuesta (`command_id`, `resulting_version`, `added_packages`) junto a su `replenishment_id`.
2. Subir `total_stock` de la oferta exactamente en `added_packages`, una sola vez por
   `replenishment_id` de Mercado (si el PATCH se reintenta, que sea idempotente del lado de
   Mercado).
3. No subir stock ante un 4xx ni con resultado incierto.

**Qué no debe hacer Mercado.** No crear otro cupo ni otra oferta para reponer. No cambiar
`capacity_pool_id` de la oferta ni de órdenes históricas. No reenviar reservas ni entregas viejas.
No mandar un total en `additional_packages`. No reponer para "recuperar" stock tras retirar
derechos (§12 y runbook).

**Orden recomendado.** Primero la reposición en LLM y después el PATCH de stock en Mercado. Si el
PATCH falla, el cupo queda con capacidad de sobra, no faltante: es seguro y se corrige reintentando
el PATCH (o cerrando la oferta). El orden inverso deja stock sin respaldo y compras `REJECTED`.

## 5. Idempotencia, reintentos y recuperación

- La identidad es `order_id` + servicio llamador + organización. LLM deriva internamente la clave
  de cada acción desde `order_id`: un reintento no puede abrir un segundo comando.
- Mismos parámetros → mismo resultado durable. Parámetros distintos (cantidad, alumno, cupo,
  cohorte, hold tras entregar) → 409 `idempotency_conflict` **sin mutación**.
- **Timeout o 5xx = resultado desconocido.** Mercado consulta `GET /orders/{order_id}` antes de
  cualquier acción incompatible. Como la reserva es idempotente por `order_id`, ante un 404 también
  es seguro repetir el mismo `PUT` (no puede duplicar).
- 500 `credit_market_internal_error` y 503 `credit_market_unavailable` significan "no sé qué
  pasó": nunca se presentan como conflicto de cliente.
- Reinicio de LLM: todo estado vive en PostgreSQL; ninguna acción depende de memoria.

## 6. Compra con deuda previa

LLM no rechaza por deuda. Al acreditar, el núcleo B7 aplica primero la compra a la deuda real del
alumno y protege solo el remanente. El bloque `delivery` es la **posición actual** (se recalcula en
cada lectura; no es una foto del instante de entrega):

```json
"delivery": { "credits_delivered": 5000, "credits_applied": 2000, "credits_in_use": 0,
              "credits_remaining": 3000, "backing_restricted": false }
```

| Campo | Significado |
|---|---|
| `credits_delivered` | Paquete entregado (siempre `credits_quantity`). |
| `credits_applied` | Ya consumido o aplicado a deuda que el alumno tenía. |
| `credits_in_use` | Retenido por operaciones de IA en curso. |
| `credits_remaining` | Remanente protegido que el alumno todavía puede usar. |
| `backing_restricted` | Parte del respaldo está congelada o en revisión (derecho protegido, uso suspendido). |

Mercado no debe mostrar `credits_quantity` como saldo libre.

## 7. Garantía real de la reserva (verificada con PostgreSQL)

Una reserva `RESERVED` **no tiene garantía absoluta de entrega**. Garantías probadas:

| Evento entre reserva y entrega | Comportamiento real | Prueba |
|---|---|---|
| Nada | Se entrega exactamente una vez | `committedDebitDeliversExactlyOnceAcrossReplayConcurrencyAndRestart` |
| Cierre del cupo | La reserva sobrevive y se puede entregar; el cupo solo pasa a `CLOSED` después | `closureStopsSalesKeepsCommitmentsAndBecomesEffectiveOnlyWhenResolved`, `closureRacingDeliveryNeverReleasesOrDeliversTheSameCapacityTwice` |
| Congelación de la fuente | **Entrega bloqueada** (`delivery_blocked`), reserva retenida, nada se libera | `frozenBackingBlocksDeliveryKeepsTheReservationAndReactivationDeliversIt` |
| Reactivación aprobada | Se entrega con normalidad | ídem |
| Sustitución institucional del respaldo | La reserva se traslada al nuevo respaldo y se entrega | `institutionalSubstitutionOfFrozenBackingMakesTheReservationDeliverable` |
| Congelación y solicitud de cierre | El cierre no libera la capacidad congelada: queda `CLOSING` hasta reactivar o sustituir el respaldo | `closureKeepsFrozenFreeCapacityUntilItsBackingIsReactivated` |
| Paso del tiempo | Nada: no existe TTL ni vencimiento | (sin vencimiento en el código) |
| Congelación **después** de entregar | Derechos protegidos (`credits_remaining` intacto, `backing_restricted: true`); se normaliza al sustituir | `deliveredRightsStayProtectedWhenFrozenAndRecoverAfterSubstitution` |

**Cuándo puede quedar no entregable:** solo si la fuente queda congelada o en revisión y G03 no la
reactiva ni la sustituye. No hay liberación automática, así que la reserva nunca "desaparece"; pero
la espera puede ser indefinida. Por eso el bloqueo del §9 sobre compensación es real.

**Recomendación a Mercado:** antes de pedir `HOLD_CONFIRM`, consultar el cupo/orden; si
`restricted_credits > 0` o la entrega previa respondió `delivery_blocked`, no confirmar el débito y
cancelar (con hold liberado). Esto reduce, pero no elimina, la ventana entre débito y entrega.

## 8. Errores (RFC 7807)

Cuerpo `ProblemDetail` con `code` estable en minúsculas, `retryable` y `request_id`; nunca mensajes
internos, SQL ni stack traces.

| HTTP | `code` | `retryable` |
|---|---|---|
| 400 | `invalid_request` | no |
| 403 | `caller_not_authorized`, `context_mismatch`, `requester_not_authorized` (operación 8) | no |
| 503 | `requester_unverifiable` (operación 8) | sí |
| 404 | `context_not_found`, `capacity_pool_not_found`, `order_not_found` | no |
| 409 | `capacity_pool_closed`, `package_not_configured`, `package_mismatch`, `idempotency_conflict`, `order_state_conflict`, `already_delivered`, `payment_committed` | no |
| 409 | `capacity_pool_version_conflict`, `offer_mismatch` (operación 8) | no |
| 409 | `insufficient_cohort_capacity`, `cohort_capacity_restricted` (operación 8) | sí |
| 409 | `delivery_blocked` | sí |
| 422 | `payment_held` (sí), `payment_released`, `payment_evidence_mismatch` (no) | — |
| 503 | `payment_unverifiable` | sí |
| 503 | `credit_market_unavailable` (resultado desconocido) | sí |
| 500 | `credit_market_internal_error` (resultado desconocido) | no |

Un 404 `order_not_found` mientras una reserva propia podría estar en vuelo no prueba ausencia:
repetir el mismo `PUT` (idempotente) es la forma segura de resolverlo.

## 9. Bloqueos que solo otros equipos pueden cerrar

| # | Tema | Equipo | Pregunta precisa |
|---|---|---|---|
| 0 | Activación `MANAGED` | G03 | **Abierto.** El canal y el aprovisionamiento exigen la cohorte en `MANAGED` con `transition_reference`, y no existe comando de producción que la active (ADR-031). G03 decide cómo y cuándo se activa por cohorte. |
| 1 | Prueba de `COMMITTED` | Accounting + Mercado + seguridad | **Resuelto (2026-11-10).** `GET /holds/{holdId}` devuelve los nueve datos de la opción B (tpi-accounting#436); la terminalidad la ratificó Accounting en tpi-accounting#434. Implementado en `AccountingHoldVerifier`. Falta solo el alta de `accounting.account.read` para `llm-service` en `tpi-system-compose`. |
| 2 | Hold sin ID | Accounting | **Resuelto.** `GET /holds?course_id&student_id&order_id` (tpi-accounting#436), usado por el adaptador. |
| 3 | Entrega imposible tras débito | Accounting + Mercado | Liberar un hold no revierte un `COMMITTED`. ¿Qué compensación real existe (reversión de hold confirmado / crédito de monedas) y quién la dispara si `delivery_blocked` persiste más allá de un umbral? La cobertura de `COINS_REVERSAL` para compras directas no fue verificada por Mercado. |
| 4 | TTL | Accounting + Mercado | Mercado informa DIRECT_PURCHASE: 300 s por defecto, configurable 60–86400. Ratificar semántica terminal y recuperación al expirar; LLM no vence reservas y requiere cancelación explícita con RELEASED verificable. |
| 5 | Identidad M2M | Identity/Gateway | **Publicado** en el registro de `tpi-system-compose`: `market-service` necesita `llm.credit-purchase.manage` y `llm.credit-pool.manage`; son los defaults de LLM. |
| 6 | `course_id` vs `cohort_id` | Cursos + Mercado | Semántica de cohorte confirmada por Mercado; falta garantía de UUID por Cursos. |
| 7 | Estabilidad de `offer_id` | Mercado | Formato decimal positivo aceptado; ¿reactivar/republicar conserva el ID? Un ID nuevo nunca hereda cupo automáticamente. |
| 8 | Reposición relayada | Mercado + Identity/Gateway | **Abierto (2026-11-16).** (a) ¿Mercado acepta reenviar al docente (`requested_by`) en lugar de que el frontend llame la ruta docente? (b) Nombre del scope (candidato `llm.credit-pool.replenish`) y su alta en `tpi-system-compose`. (c) Que el PATCH de `total_stock` sea idempotente por `replenishment_id` del lado de Mercado. Sin (b), la operación 8 responde 403 y solo funciona la ruta docente. |

## 10. Estado

| Estado | Contenido |
|---|---|
| **Implementado en LLM** (rama local, apagado) | Puertos, adaptadores, ocho operaciones (la 8, reposición, desde 2026-11-16), autorización fail-closed, errores tipados, pruebas PostgreSQL. |
| **Decisión G03 implementada en este incremento** | Paquete inmutable en `credit_market_caps.package_credits`, binding interno G03 y reserva de exactamente una unidad. V211 aditiva autorizada, sin alterar V201–V210. |
| **Reposición (2026-11-16)** | Operación 8 y ruta docente, sobre las tablas existentes (`credit_market_caps`, `credit_lots`, `credit_postings`, `credit_commands`), sin migración. Probado con PostgreSQL en `CreditMarketReplenishmentIT`. Reemplaza la regla del piloto "un stock distinto requiere oferta nueva": ahora solo otro paquete o un cupo cerrado la requieren. |
| **Procedimiento G03** | Recuperar con reactivación o sustitución B7 autorizada y reintentar entrega/cierre. Sin respaldo recuperable ni compensación ratificada, queda CLOSING o RESERVED sin efectos destructivos. Ver runbook. |
| **Rendimiento aislado** | Script `scripts/benchmark-b8-order.cjs`: SQL exacto del adaptador, PostgreSQL 16 efímero y datos sintéticos. Planes y límites en el informe de rendimiento B8. No acredita SLA productivo. |
| **Contrato acordado** | Ninguno. Este documento es candidato. |
| **Verificador monetario** | `AccountingHoldVerifier` (2026-11-10), probado contra un servidor HTTP con la forma real de `CoinHoldStatusResponse` y, en `CreditMarketChannelIT`, sobre PostgreSQL: débito correcto entrega una vez; otro alumno u orden → mismatch; `PENDING` → held; Accounting caído → 503; cancelación sin `hold_id` resuelta por orden. |
| **E2E validado** | No. Ninguna prueba usa el Accounting desplegado; falta además la activación `MANAGED` (§9 #0). |
| **Habilitación productiva** | No. Requiere §9, aprobación de contrato, procedimiento operativo autorizado y ratificado, pruebas conjuntas y decisión explícita. |

## 11. Versionado

`contract_version` identifica el candidato. Campos opcionales nuevos no cambian el significado de
los existentes. Cambios de significado, campos obligatorios nuevos o estados incompatibles exigen
una versión nueva y coordinación. Al ratificarse, este contrato pasará a OpenAPI versionado; hoy no
se publica en `docs/contracts/*.openapi.json` a propósito. El espejo
[`mercado-b8-credit-market.candidate.openapi.json`](mercado-b8-credit-market.candidate.openapi.json)
está marcado `x-contract-status: candidate-not-approved` y existe solo para que
`ContractCoherenceTest` compare los DTOs con este contrato.

## 12. Acuerdos, unidades y referencias del incremento

La respuesta de Mercado del 2026-11-02 se refiere a una iteración anterior; **no aprueba**
Accounting ni Identity. Mercado informó que puede preparar la saga apagada, no que ya la integró.
Matrícula y cabeceras X-Request-Id/traceparent están confirmadas por Mercado como responsabilidad.

Accounting expone desde tpi-accounting#436 `GET /api/accounting/holds/{holdId}` y la búsqueda por
orden con `hold_id`, `order_id`, `order_type`, `status`, `organization_id`, `student_id`,
`course_id`, `offer_id` y `credits_quantity`; Mercado manda `offer_id` y `credits_quantity` al crear
el hold desde tpi-market#369. Con eso se implementó el adaptador real, sin degradar controles: la
evidencia incompleta sigue siendo 503. USD del ledger, Créditos IA y monedas son tres unidades
distintas. LLM no convierte monedas a créditos ni toma paid=true como prueba.

Ver [matriz/devolución a Mercado](mercado-b8-devolucion-candidate-2.md),
[runbook G03](../../06-operacion-calidad-y-pruebas/runbook-b8-recuperacion.md) e
[inventario y evidencia](../../registro/2026-11-02-b8-cierre-interno.md).
