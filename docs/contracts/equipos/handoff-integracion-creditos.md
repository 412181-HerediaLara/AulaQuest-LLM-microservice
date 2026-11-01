# Handoff de integración — Créditos

Para rechazos económicos, capacidad del proveedor, pendientes y reintentos seguros,
consultar también [manejo general de errores de IA](manejo-errores-ia.md).
Un saldo visible no sustituye la admisión del backend; un 5xx no implica gasto cero.

## Para quién y estado

Para la persona y su agente que implementen las pantallas. El equipo frontend decide en qué módulo viven; este backend no impone Back Office, Usuarios ni una arquitectura Angular.

Las lecturas de Créditos para STUDENT, ADMIN y PROFESSOR son contratos anteriores. Esta rama `feature/s03/llm-s03-creditos-escritura` agrega comandos de asignación y recarga en Créditos; **no asumir merge, despliegue, flags activos ni E2E**. Consultar la evidencia de calidad del incremento antes de publicar.

El [contrato canónico](creditos-estudiantes.md) y OpenAPI 4.28.0 son la referencia técnica. No modificar endpoints monetarios anteriores ni migrar cálculos al navegador.

> **OpenAPI 4.36.0 (economía por partidas, no habilitada):** el PUT ADMIN de la bolsa puede
> responder `409 economic_contract_upgrade_required` y el historial de asignaciones admite el
> origen `MARKET_PURCHASE`. Ver
> [transición a la economía por partidas](creditos-estudiantes.md#transición-a-la-economía-por-partidas--openapi-4360-2026-11-01).

## Administración de Créditos — Asignaciones y recargas

Hay tres comandos nuevos de escritura, todos bajo `/api/llm`, para ADMIN o PROFESSOR con `can_write` confirmado por Courses. STUDENT y docentes lectores no pueden utilizarlos. El frontend debe enviar `Idempotency-Key: <UUID>` estable para un intento y reutilizarlo solo al reintentar **el mismo** comando. El body usa una cadena `credits` positiva y múltiplo de 10: la precisión de la escritura monetaria canónica no permite menos de 10 Créditos. No calcular USD en frontend ni redondear un monto rechazado.

| Vista o acción | Método y ruta | Efecto |
|---|---|---|
| Fijar asignación individual | `PUT /courses/{course_cohort_id}/ai-budget/students/{student_id}/credit-allocation` | Reemplaza el total asignado |
| Repartir a varios | `POST /courses/{course_cohort_id}/ai-budget/students/bulk/credit-allocation` | Mismo total para cada alumno; atómico |
| Ampliar asignación | `POST /courses/{course_cohort_id}/ai-budget/students/{student_id}/top-ups/credits` | Suma al total vigente |

Ejemplo de asignación: `{"credits":"50000","reason":"Reparto autorizado"}`. La respuesta completa y la respuesta masiva están en el [contrato canónico](creditos-estudiantes.md#administración-de-créditos--asignaciones-y-recargas). Incluyen `course_cohort_id`, `unit:"CREDITS"`, `policy_version:"CREDITS_V1"`, `allocated:{"credits":"50000","exact_credits":"50000.000"}` y `course_pool` con `total`, `allocated` y `available` del mismo tipo. El bulk recibe `student_ids` (máximo 500) y devuelve `items` y `course_pool`. La bolsa no representa saldo individual de consumo.

Respuesta individual completa:

```json
{"course_cohort_id":"c0a80101-0000-4000-8000-000000000001","student_id":"7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10","unit":"CREDITS","policy_version":"CREDITS_V1","allocated":{"credits":"50000","exact_credits":"50000.000"},"course_pool":{"total":{"credits":"100000","exact_credits":"100000.000"},"allocated":{"credits":"50000","exact_credits":"50000.000"},"available":{"credits":"50000","exact_credits":"50000.000"}}}
```

Para el bulk, body `{"student_ids":["7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10"],"credits":"50000","reason":"Reparto autorizado"}`. Respuesta:

```json
{"course_cohort_id":"c0a80101-0000-4000-8000-000000000001","unit":"CREDITS","policy_version":"CREDITS_V1","items":[{"student_id":"7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10","allocated":{"credits":"50000","exact_credits":"50000.000"}}],"course_pool":{"total":{"credits":"100000","exact_credits":"100000.000"},"allocated":{"credits":"50000","exact_credits":"50000.000"},"available":{"credits":"50000","exact_credits":"50000.000"}}}
```

Ejemplo de recarga: `{"credits":"25000","reason":"Ampliación autorizada"}`. Respuesta sintética completa:

```json
{"id":"22222222-2222-4222-8222-222222222222","source":"PROFESSOR_TOP_UP","course_cohort_id":"c0a80101-0000-4000-8000-000000000001","student_id":"7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10","unit":"CREDITS","policy_version":"CREDITS_V1","delta":{"credits":"25000","exact_credits":"25000.000"},"allocated":{"credits":"75000","exact_credits":"75000.000"},"reason":"Ampliación autorizada","created_at":"2026-10-25T10:00:00Z"}
```

En `200`, refrescar el GET de saldo CREDITS_V1 correspondiente: el comando informa la asignación, no el saldo después de cargos/reservas concurrentes. Replay idéntico conserva la operación; clave con otro importe/alumno/motivo devuelve `409 idempotency_conflict`. Bolsa insuficiente devuelve `409 budget_exceeded` con `available_credits` (múltiplo de 10, el mayor importe que todavía entra en esa operación: en el bulk hay que repartirlo entre los alumnos, y un `"0"` indica que no entra ninguno); importe cero, fraccionario, no representable o por debajo de un mínimo, `422 invalid_amount` (este último puede incluir `minimum_credits`, siempre múltiplo de 10 y utilizable para reintentar). Identidad/permisos `401/403`; Courses o almacenamiento no disponibles `503`. Mostrar estados de carga y error sin repetir con una clave nueva tras un timeout ambiguo. Mantener las pantallas USD anteriores si tienen consumidores; la ruta histórica `GET .../credits` sigue siendo una historia USD. Probar en integración: ADMIN, docente escritor/lector/ajeno, STUDENT, recarga repetida, bulk atómico y saldo actualizado. No asumir E2E desplegada por estas pruebas locales.

## Modelo funcional

Créditos es la unidad visible CREDITS, política CREDITS_V1. La equivalencia oficial fija es 100.000 créditos por USD; no es una cotización de tokens. Backend ya calcula todos los valores. El ledger monetario sigue controlando reservas, cargos, ajustes y bloqueo sin margen añadido.

En la pantalla del alumno **no mostrar USD ni llamar a las APIs monetarias históricas**. No son “tokens de plataforma” ni “Créditos IA”. Los tokens de entrada/salida aparecen únicamente como estadísticas físicas diferenciadas.

| Rol | Disponible en este incremento | No asumir |
|---|---|---|
| STUDENT | Saldo, movimientos, reservas y tokens propios en su cohorte; sin USD | Saldo de otro alumno o administración de recargas |
| ADMIN | Política completa; cuenta, historial, eventos y detalle físico con USD/créditos | Otro CRUD de precios ni aprobación de tarifas no registrada |
| PROFESSOR | APIs actuales más créditos, USD, alumnos e historial de sus cohortes autorizadas | Rutas ADMIN, cohortes ajenas o costo físico como cargo estudiantil |

La ampliación docente en créditos y USD fue autorizada durante esta implementación; su contrato y ejemplos están al final de este handoff. Las rutas anteriores no cambian.

## Solicitudes e identidad

Prefijo real /api/llm por Gateway; utilizar el host del entorno configurado, no inventar hosts ni puertos.
La sesión autenticada y los headers sanitizados pertenecen a Gateway. El navegador no envía un servicio M2M, rol o usuario fabricados. Propagar correlación según el cliente actual; no imprimir tokens.

| Método/ruta después del prefijo | Parámetros |
|---|---|
| GET /me/ai-consumption | course_cohort_id; from/to opcionales |
| GET /me/ai-consumption/history | course_cohort_id; view MOVEMENTS o RESERVATIONS; from/to; cursor; limit |
| GET /admin/consumption/credit-policy | ninguno |
| GET /admin/consumption/credits | course_cohort_id, student_id; from/to |
| GET /admin/consumption/credits/history | course_cohort_id, student_id; view MOVEMENTS/RESERVATIONS/EVENTS; fechas, cursor, limit, attempt_id, operation_id |
| GET /admin/consumption/calls | fechas, cursor, limit; filtros course_cohort_id, attributed_user_id, financial_student_id, domain, provider, model, deployment_id, attempt_id, operation_id |

STUDENT nunca envía student_id. Backend verifica inscripción activa mediante Courses en cada lectura propia. ADMIN no requiere pertenencia docente, pero sus lecturas personales se auditan obligatoriamente.

Fechas YYYY-MM-DD inclusivas UTC, máximo366 días. Resumen y llamadas sin fechas usan el mes actual hasta hoy. Historial sin fechas recorre todo lo disponible. limit por defecto20, máximo100. Mantener cuenta/vista/filtros al usar next_cursor. Codificarlo como querystring, no interpretarlo.

## Resumen STUDENT completo

```http
GET /api/llm/me/ai-consumption?course_cohort_id=11111111-1111-4111-8111-111111111111&from=2026-10-01&to=2026-10-23
```

```json
{
  "course_cohort_id": "11111111-1111-4111-8111-111111111111",
  "as_of": "2026-10-23T14:00:00Z",
  "policy": {
    "unit": "CREDITS",
    "version": "CREDITS_V1",
    "factor": "100000",
    "exact_scale": 3,
    "rounding": {
      "available": "FLOOR",
      "amounts": "DOWN",
      "debt": "CEILING"
    },
    "explanation": "Los créditos representan tu presupuesto de asistencia, no tokens físicos. Las reservas protegen saldo antes de conocer el consumo definitivo. La evidencia posterior puede producir ajustes y deuda excepcional. Los enteros son una representación: consultá el detalle exacto. Las operaciones institucionales excluidas no descuentan tu presupuesto."
  },
  "balance": {
    "allocated": {
      "credits": "50000",
      "exact_credits": "50000.000"
    },
    "consumed": {
      "credits": "6000",
      "exact_credits": "6000.000"
    },
    "reserved": {
      "credits": "2000",
      "exact_credits": "2000.000"
    },
    "available": {
      "credits": "42000",
      "exact_credits": "42000.000"
    },
    "debt": {
      "credits": "0",
      "exact_credits": "0.000"
    },
    "commitment_shortfall": {
      "credits": "0",
      "exact_credits": "0.000"
    }
  },
  "recorded_totals": {
    "historical_consumption": {
      "credits": "0",
      "exact_credits": "0.000"
    },
    "settled_consumption": {
      "credits": "6000",
      "exact_credits": "6000.000"
    },
    "top_ups": {
      "credits": "0",
      "exact_credits": "0.000"
    },
    "settlement_adjustments": {
      "credits": "0",
      "exact_credits": "0.000"
    }
  },
  "financial_quality": {
    "has_estimated_settlements": false,
    "has_partial_settlements": false,
    "pending_attempts": 1,
    "adjustment_breakdown_available": true,
    "historical_coverage": "HISTORICAL_DEBIT_CONSOLIDATED_WHEN_PRESENT"
  },
  "availability": {
    "scope": "SYSTEM_PAID_ASSISTANCE",
    "budget_mode": "ENFORCE",
    "initialization_status": "READY",
    "status": "CHECK_ON_REQUEST"
  },
  "physical_usage": {
    "from": "2026-10-01",
    "to": "2026-10-23",
    "recorded_attempts": 2,
    "tokens_in": 1000,
    "tokens_out": null,
    "tokens_total": null,
    "known_tokens_in": 1000,
    "known_tokens_out": 500,
    "known_tokens_total": 1500,
    "has_estimates": false,
    "has_legacy_usage": false,
    "partial_attempts": 1,
    "unknown_attempts": 0,
    "pending_attempts": 1
  }
}
```

El período afecta physical_usage, **no el saldo actual**. as_of es el instante observado. Si tokens_out o tokens_total son null, mostrar “incompleto/pendiente” y el subtotal conocido explícitamente, no “0 tokens”.

balance contiene assigned/consumed/reserved/disponible bajo nombres exactos allocated, consumed, reserved, available, debt y commitment_shortfall. recorded_totals es explicativo: top_ups ya está incluido en allocated; settlement_adjustments ya está incluido en consumed. No sumar otra vez.

Los valores son strings. Usar credits para el entero principal y exact_credits para el detalle. No convertir a number para operar cantidades arbitrarias ni derivar el entero desde exact_credits.

## Historial completo de ejemplo

```http
GET /api/llm/me/ai-consumption/history?course_cohort_id=11111111-1111-4111-8111-111111111111&view=MOVEMENTS&limit=20
```

```json
{
  "course_cohort_id": "11111111-1111-4111-8111-111111111111",
  "view": "MOVEMENTS",
  "as_of": "2026-10-23T14:00:00Z",
  "policy": {
    "unit": "CREDITS",
    "version": "CREDITS_V1",
    "factor": "100000",
    "exact_scale": 3,
    "rounding": {
      "available": "FLOOR",
      "amounts": "DOWN",
      "debt": "CEILING"
    },
    "explanation": "Los créditos representan tu presupuesto de asistencia, no tokens físicos. Las reservas protegen saldo antes de conocer el consumo definitivo. La evidencia posterior puede producir ajustes y deuda excepcional. Los enteros son una representación: consultá el detalle exacto. Las operaciones institucionales excluidas no descuentan tu presupuesto."
  },
  "items": [
    {
      "id": "entry:33333333-3333-4333-8333-333333333333",
      "kind": "ADJUSTMENT",
      "occurred_at": "2026-10-23T13:00:00Z",
      "direction": "CREDIT",
      "posted_delta": {
        "credits": "1000",
        "exact_credits": "1000.000"
      },
      "reservation": null,
      "quality": "CALCULATED",
      "late": true,
      "related_attempt_id": "44444444-4444-4444-8444-444444444444"
    },
    {
      "id": "entry:55555555-5555-4555-8555-555555555555",
      "kind": "CONSUMPTION",
      "occurred_at": "2026-10-23T12:00:00Z",
      "direction": "DEBIT",
      "posted_delta": {
        "credits": "-7000",
        "exact_credits": "-7000.000"
      },
      "reservation": null,
      "quality": "ESTIMATED",
      "late": false,
      "related_attempt_id": "44444444-4444-4444-8444-444444444444"
    },
    {
      "id": "allocation:66666666-6666-4666-8666-666666666666",
      "kind": "INITIAL_ALLOCATION",
      "occurred_at": "2026-10-22T12:00:00Z",
      "direction": "CREDIT",
      "posted_delta": {
        "credits": "50000",
        "exact_credits": "50000.000"
      },
      "reservation": null,
      "quality": "RECORDED",
      "late": false,
      "related_attempt_id": null
    }
  ],
  "coverage": {
    "financial": "CANONICAL_FINANCIAL_RECORDS",
    "physical": "PERSISTED_ATTRIBUTED_ATTEMPTS",
    "reservations": "CURRENT_STATE_NOT_FULL_RELEASE_JOURNAL",
    "pagination": "PER_PAGE_MVCC_NOT_FROZEN_HISTORY"
  },
  "next_cursor": null
}
```

CREDIT devuelve capacidad; DEBIT aumenta consumo; NONE representa importe cero; NOT_POSTED es reserva/evento, no cargo. No mostrar un cero entero como inexistente si exact_credits contiene una fracción.

Para RESERVATIONS, cada elemento tiene posted_delta=null y reservation con original/current_held; released_amount=null significa que el importe histórico no se reconstruye, no que no se haya liberado. Ver [respuesta completa de reservas](../examples/creditos/student-reservations.json).

Mostrar reservation.state sin inferir un cargo: OPEN/CLOSED es el cierre del sobre;
HELD/NO_RETAINED_BALANCE indica si existe retención; una reserva FIXED conserva
HELD/EXPOSED/CONFIRMED/RELEASED. Sin retención no significa necesariamente devolución:
puede haberse liquidado. Si el estado es null, mostrar que no existe evidencia suficiente.

No sumar páginas para reconstruir saldo: hay apertura histórica consolidada, ajustes, reservas y estados mutables. Consultar resumen e historial separadamente; pueden tener as_of distintos. No se garantiza una foto congelada entre páginas; refrescar para nuevas confirmaciones.

## ADMIN: política, saldo y trazabilidad

La política se obtiene de GET /admin/consumption/credit-policy. Esta lectura ADMIN se audita;
si no puede registrarse, responde 503 sin política. Mostrar error y permitir reintento, sin
fabricar una política local como reemplazo:

```json
{
  "unit": "CREDITS",
  "version": "CREDITS_V1",
  "factor": "100000",
  "exact_scale": 3,
  "rounding": {
    "available": "FLOOR",
    "amounts": "DOWN",
    "debt": "CEILING"
  },
  "explanation": "Los créditos representan tu presupuesto de asistencia, no tokens físicos. Las reservas protegen saldo antes de conocer el consumo definitivo. La evidencia posterior puede producir ajustes y deuda excepcional. Los enteros son una representación: consultá el detalle exacto. Las operaciones institucionales excluidas no descuentan tu presupuesto.",
  "source_unit": "USD",
  "target_unit": "CREDITS",
  "formula": "exact_credits = usd * 100000",
  "editable": false,
  "effective_from": null,
  "historical_representation": "DERIVED_WITH_CREDITS_V1"
}
```

El resumen ADMIN tiene la misma estructura y créditos que STUDENT, añade student_id y usd en cada importe. Ejemplo disponible completo: [admin-summary.json](../examples/creditos/admin-summary.json). Un importe administrativo es:

```json
{"usd":"0.49999900","credits":"49999","exact_credits":"49999.900"}
```

El historial añade origin registrado, no payloads arbitrarios. [Ejemplo ADMIN completo](../examples/creditos/admin-history.json). EVENTS muestra transiciones, no un segundo juego de cargos.

El detalle /admin/consumption/calls es persistente. usage es físico; applied_price es el snapshot realmente aplicado; physical_cost puede ser null; financial_link explica la relación con liquidaciones y cargo estudiantil. CALCULATED no equivale a “tarifa verificada”. verification_status NOT_RECORDED no habilita enforcement. El precio actual no sustituye el snapshot histórico.

Una key USER no determina pagador. Puede existir consumo físico personal o institucional sin débito estudiantil. UNLINKED no significa “gratis”. FIXED se expone LOGICAL_ONLY: el cargo lógico no se divide artificialmente por intento. Consultar historial filtrado por attempt_id/operation_id, no hacer joins o sumas en frontend.

## Reglas de presentación

- available: FLOOR, también negativo; -0.100 exacto muestra -1 entero.
- Componentes y movimientos: DOWN, hacia cero; -0.100 puede mostrar 0 con direction DEBIT.
- Deuda/deficit positivos: CEILING; 0.100 muestra 1.
- exact_credits tiene tres decimales; USD ADMIN tiene ocho.
- Componentes redondeados pueden no sumar total. No corregir la diferencia agregando cargos.
- null significa falta de evidencia, no consumo gratuito. No completar con cero.
- debt: consumo contabilizado superior a asignación; commitment_shortfall incluye reservas y no es otra deuda/cargo.
- Las reservas no son consumos y su liberación no es una recarga.
- Un ajuste positivo devuelve saldo; negativo aumenta gasto. Ya integra el consumo neto.

availability.scope es SYSTEM_PAID_ASSISTANCE. status:
NOT_ENFORCED (OFF/OBSERVE aplicable), INITIALIZATION_REQUIRED, PENDING_COURSE_POOL, INSUFFICIENT_BUDGET o CHECK_ON_REQUEST.
El último estado no garantiza que la petición concreta tenga precio/proveedor/capacidad suficientes. Cero visible con residuo exacto puede no equivaler a bloqueo. La operación decide mediante ledger USD, no mediante el botón o entero local.

## Componentes sugeridos, sin imponer arquitectura

1. Selector de cohorte autorizada.
2. Tarjetas de asignado/consumido/reservado/disponible y deuda cuando exista.
3. Mensaje de disponibilidad con explicación, no promesa de invocación.
4. Historial paginado con signo, detalle exacto, tipo y calidad.
5. Vista separada de reservas actuales.
6. Estadísticas de tokens por período con valores incompletos diferenciados.
7. Modal “¿Cómo se calculan mis créditos?”.
8. ADMIN: política y detalle de correspondencia físico/financiero, sin secretos.

## Más información — texto copiable

Los créditos representan tu presupuesto de asistencia. No son los tokens que procesan los modelos. Recibís una asignación según la configuración del curso y un responsable autorizado puede ampliarla.

Cada solicitud puede utilizar distintos modelos. Los tokens de entrada representan lo procesado y los de salida lo generado. Modelos y respaldos pueden consumir cantidades diferentes de créditos.

Antes de usar IA se puede reservar saldo. No es un gasto definitivo: lo no utilizado se libera cuando corresponde. La información pendiente no significa que el consumo sea gratuito.

Una información posterior más precisa puede devolver créditos o aumentar el consumo. Una diferencia tardía excepcional puede dejar saldo negativo y limitar nuevos usos pagos. Moderación y actividades institucionales excluidas no descuentan este presupuesto.

Los saldos principales muestran enteros y el detalle conserva fracciones; podés ver cero aunque quede un residuo pequeño. CREDITS_V1 identifica la conversión oficial fija. El servidor realiza todos los cálculos.

## Carga, vacío y errores

- Carga: conservar el estado observado con su fecha o mostrar skeleton; no reemplazar por ceros inventados.
- Vacío200: colección sin movimientos/llamadas; inicialización pendiente no es fallo ni crea crédito.
- 401/403: pedir autenticación/revisar permiso, sin consultar otra identidad como alternativa.
- 422: indicar parámetro inválido y reiniciar cursor si cambiaron filtros.
- 503: mensaje temporal y reintento explícito; no exponer el cuerpo interno ni conceder acceso.
- Consultar saldo insuficiente devuelve200 con estado; 429 ai_balance_exhausted pertenece a invocar IA.
- ai_pricing_unavailable es503 en invocación. No presentar un fallback sin precio como gratuito ni reintentar gasto automáticamente.

Errores conservan ProblemDetail, code/error/correlación del contrato común. No loguear tokens de autenticación ni datos sensibles.

## Checklist de integración y pruebas

- [ ] Usar únicamente rutas sin USD en STUDENT.
- [ ] Mostrar Créditos, CREDITS_V1 y metadatos backend; no recalcular.
- [ ] Enviar identidad mediante Gateway actual, nunca student_id en /me.
- [ ] Dos alumnos/cohortes: no compartir caché ni datos.
- [ ] Diferenciar saldo actual de estadísticas del período.
- [ ] Probar inicialización, recarga, reserva, liberación y ajustes con ambos signos.
- [ ] Negativo, deuda y fracciones visibles sin ocultar información.
- [ ] Desconocidos/estimados/pending y colecciones vacías.
- [ ] Cursor al cambiar filtros y refresco con escrituras concurrentes.
- [ ] ADMIN/PROFESSOR/STUDENT con permisos negativos.
- [ ] Courses/auditoría caídos: error seguro sin datos.
- [ ] ADMIN físico distinto de cargo; historial sin sumar cargos dos veces.
- [ ] Contratos monetarios existentes continúan.
- [ ] Antes de E2E: SHA desplegado, rutas Gateway, Courses y datos sintéticos confirmados.

La validación local con Testcontainers no acredita E2E desplegada. La integración frontend y aceptación de nuevos contratos deben registrarse aparte.

## Ampliación confirmada — frontend docente de Cursos

Este bloque ya no es una propuesta de presentación pendiente: el equipo autorizó al profesor a ver **Créditos y USD** de sus cohortes. No decide el dueño de la key. No se le abre ninguna ruta ADMIN ni se cambia su permiso para recargar.

### Contratos a consumir

Todas son GET bajo /api/llm/courses/{course_cohort_id}/ai-consumption/credits:

| Vista frontend sugerida | Sufijo | DTO | Parámetros |
|---|---|---|---|
| Panel del curso | base | ProfessorCreditSummary | from/to, granularity day/week/month |
| Tabla de alumnos | /students | ProfessorCreditStudentPage | fechas, granularity, cursor, limit |
| Detalle del alumno | /students/{student_id} | ProfessorCreditStudent | fechas y granularity |
| Movimientos/reservas | /history | ProfessorCreditHistory | student_id opcional, view MOVEMENTS/RESERVATIONS, fechas, cursor, limit |

granularity por defecto day; limit por defecto20/máximo100. Saldo siempre actual; fechas recortan actividad física o historia, no recalculan un saldo de cierre del período. Mantener curso/filtros al continuar un cursor. UUID de ruta no es prueba de autorización.

Se reutilizan los endpoints previos /ai-consumption, /domains, /timeseries y /ai-budget con sus variantes de saldo, asignación, historial de créditos monetarios y recarga. No eliminar sus consumidores. Los reportes previos separan keys personales USER de los totales de plataforma; las nuevas proyecciones declaran **actividad completa de todos los scopes**.

### Seguridad por rol y lectura

| Rol | Recursos nuevos | Autoridad | Exposición |
|---|---|---|---|
| STUDENT | /me/ai-consumption y /history | Identidad propia + Courses | Solo créditos y estadísticas propias, sin USD |
| PROFESSOR | Cuatro lecturas de cohorte anteriores | Courses confirma docente/can_read | Créditos, USD y consumo completo de sus cursos |
| ADMIN | Política, cuenta, historia y llamadas durables; vistas de cohorte | ADMIN vigente, auditoría | USD, snapshots y trazabilidad administrativa acreditable |
| Docente de solo lectura | Mismas lecturas docentes | Courses lectura, sin exigir can_write | No puede modificar asignaciones/recargas |

Para consultar un alumno individual, backend verifica matrícula estudiantil activa en esa cohorte. No basta con seleccionarlo en un componente. Un profesor ajeno o estudiante recibe403. Courses no disponible o auditoría fallida devuelven error seguro; nunca mostrar datos de otra cohorte como alternativa.

### Resumen de curso completo de ejemplo

```http
GET /api/llm/courses/11111111-1111-4111-8111-111111111111/ai-consumption/credits?from=2026-10-01&to=2026-10-23&granularity=day
```

```json
{
  "course_cohort_id": "11111111-1111-4111-8111-111111111111",
  "as_of": "2026-10-23T14:00:00Z",
  "policy": {
    "unit": "CREDITS",
    "version": "CREDITS_V1",
    "factor": "100000",
    "exact_scale": 3,
    "rounding": {
      "available": "FLOOR",
      "amounts": "DOWN",
      "debt": "CEILING"
    },
    "explanation": "Los créditos representan tu presupuesto de asistencia, no tokens físicos. Las reservas protegen saldo antes de conocer el consumo definitivo. La evidencia posterior puede producir ajustes y deuda excepcional. Los enteros son una representación: consultá el detalle exacto. Las operaciones institucionales excluidas no descuentan tu presupuesto."
  },
  "financial": {
    "student_accounts": 1,
    "balance": {
      "allocated": {
        "usd": "0.50000000",
        "credits": "50000",
        "exact_credits": "50000.000"
      },
      "consumed": {
        "usd": "0.06000000",
        "credits": "6000",
        "exact_credits": "6000.000"
      },
      "reserved": {
        "usd": "0.02000000",
        "credits": "2000",
        "exact_credits": "2000.000"
      },
      "available": {
        "usd": "0.42000000",
        "credits": "42000",
        "exact_credits": "42000.000"
      },
      "debt": {
        "usd": "0.00000000",
        "credits": "0",
        "exact_credits": "0.000"
      },
      "commitment_shortfall": {
        "usd": "0.00000000",
        "credits": "0",
        "exact_credits": "0.000"
      }
    },
    "recorded_totals": {
      "historical_consumption": {
        "usd": "0.00000000",
        "credits": "0",
        "exact_credits": "0.000"
      },
      "settled_consumption": {
        "usd": "0.06000000",
        "credits": "6000",
        "exact_credits": "6000.000"
      },
      "top_ups": {
        "usd": "0.00000000",
        "credits": "0",
        "exact_credits": "0.000"
      },
      "settlement_adjustments": {
        "usd": "0.00000000",
        "credits": "0",
        "exact_credits": "0.000"
      }
    },
    "financial_quality": {
      "has_estimated_settlements": false,
      "has_partial_settlements": false,
      "pending_attempts": 1,
      "adjustment_breakdown_available": true,
      "historical_coverage": "HISTORICAL_DEBIT_CONSOLIDATED_WHEN_PRESENT"
    }
  },
  "physical": {
    "totals": {
      "usage": {
        "from": "2026-10-01",
        "to": "2026-10-23",
        "recorded_attempts": 3,
        "tokens_in": null,
        "tokens_out": null,
        "tokens_total": null,
        "known_tokens_in": 1020,
        "known_tokens_out": 501,
        "known_tokens_total": 1521,
        "has_estimates": false,
        "has_legacy_usage": false,
        "partial_attempts": 0,
        "unknown_attempts": 1,
        "pending_attempts": 0
      },
      "costs": {
        "cost_usd": null,
        "known_cost_usd": "0.06010000",
        "reported_attempts": 2,
        "estimated_cost_attempts": 0,
        "unknown_cost_attempts": 1
      }
    },
    "domains": [
      {
        "key": "tutor",
        "totals": {
          "usage": {
            "from": "2026-10-01",
            "to": "2026-10-23",
            "recorded_attempts": 1,
            "tokens_in": 1000,
            "tokens_out": 500,
            "tokens_total": 1500,
            "known_tokens_in": 1000,
            "known_tokens_out": 500,
            "known_tokens_total": 1500,
            "has_estimates": false,
            "has_legacy_usage": false,
            "partial_attempts": 0,
            "unknown_attempts": 0,
            "pending_attempts": 0
          },
          "costs": {
            "cost_usd": "0.06000000",
            "known_cost_usd": "0.06000000",
            "reported_attempts": 1,
            "estimated_cost_attempts": 0,
            "unknown_cost_attempts": 0
          }
        }
      },
      {
        "key": "moderation",
        "totals": {
          "usage": {
            "from": "2026-10-01",
            "to": "2026-10-23",
            "recorded_attempts": 1,
            "tokens_in": 20,
            "tokens_out": 1,
            "tokens_total": 21,
            "known_tokens_in": 20,
            "known_tokens_out": 1,
            "known_tokens_total": 21,
            "has_estimates": false,
            "has_legacy_usage": false,
            "partial_attempts": 0,
            "unknown_attempts": 0,
            "pending_attempts": 0
          },
          "costs": {
            "cost_usd": "0.00010000",
            "known_cost_usd": "0.00010000",
            "reported_attempts": 1,
            "estimated_cost_attempts": 0,
            "unknown_cost_attempts": 0
          }
        }
      },
      {
        "key": "practical_grader",
        "totals": {
          "usage": {
            "from": "2026-10-01",
            "to": "2026-10-23",
            "recorded_attempts": 1,
            "tokens_in": null,
            "tokens_out": null,
            "tokens_total": null,
            "known_tokens_in": 0,
            "known_tokens_out": 0,
            "known_tokens_total": 0,
            "has_estimates": false,
            "has_legacy_usage": false,
            "partial_attempts": 0,
            "unknown_attempts": 1,
            "pending_attempts": 0
          },
          "costs": {
            "cost_usd": null,
            "known_cost_usd": "0.00000000",
            "reported_attempts": 0,
            "estimated_cost_attempts": 0,
            "unknown_cost_attempts": 1
          }
        }
      }
    ],
    "timeseries": [
      {
        "key": "2026-10-23",
        "totals": {
          "usage": {
            "from": "2026-10-01",
            "to": "2026-10-23",
            "recorded_attempts": 3,
            "tokens_in": null,
            "tokens_out": null,
            "tokens_total": null,
            "known_tokens_in": 1020,
            "known_tokens_out": 501,
            "known_tokens_total": 1521,
            "has_estimates": false,
            "has_legacy_usage": false,
            "partial_attempts": 0,
            "unknown_attempts": 1,
            "pending_attempts": 0
          },
          "costs": {
            "cost_usd": null,
            "known_cost_usd": "0.06010000",
            "reported_attempts": 2,
            "estimated_cost_attempts": 0,
            "unknown_cost_attempts": 1
          }
        }
      }
    ]
  }
}
```

financial incluye student_accounts, balance, recorded_totals y financial_quality. student_accounts cuenta identidades financieras registradas, no el padrón completo. Sus créditos se calculan después de agregar USD canónicos. La deuda y el déficit se suman por cuenta antes de convertir: un excedente de otro alumno no borra una deuda.

physical incluye totals, domains y timeseries. Cada total tiene usage (mismos campos de tokens/calidad descritos arriba) y costs:
cost_usd nullable si cualquier costo es desconocido; known_cost_usd subtotal disponible; reported_attempts por uso reportado; estimated_cost_attempts y unknown_cost_attempts. Nunca llamar a known_cost_usd un gasto total exacto si hay desconocidos.

Los dominios vienen del backend: no crear una lista estática en frontend que descarte moderación, práctico, evaluador, authoring o futuros dominios. key puede ser null si falta atribución. La serie devuelve solo períodos registrados; no llenar huecos inventando consumos.

### Alumno individual y listado

El detalle contiene course_cohort_id, student_id, as_of, policy, balance, recorded_totals, financial_quality, availability y physical. Los créditos de la cuenta coinciden con STUDENT/ADMIN para el mismo estado. La estadística física docente incluye todos sus dominios atribuibles, no solamente asistencia.

[Respuesta individual completa](../examples/creditos/professor-student.json) y [listado completo con alumno sin asignación](../examples/creditos/professor-students.json) son fixtures listos para usar. No requieren leer Java.

La tabla pagina candidatos de asignaciones + cuentas + usuarios con consumo atribuido, y Courses confirma a cada alumno. Por eso incluye alumnos con consumo sin presupuesto, pero no promete un padrón completo de estudiantes sin ningún hecho registrado. El frontend de Cursos puede usar su propio padrón autorizado para completar esos ceros, sin atribuirlos a esta API.

La página tiene metadatos, items, unconfirmed_candidates, coverage y next_cursor. Un candidato que Courses no confirma no se expone. Puede haber página vacía y cursor siguiente: continuar hasta next_cursor=null. No usar el tamaño de items como total de matrícula.

El histórico general puede contener cuentas estudiantiles históricas, sin acreditar su matrícula actual. La selección individual requiere matrícula actual; no inferir permisos a partir de esa diferencia.

### Histórico con dominio y reservas

[Historia docente completa](../examples/creditos/professor-history.json) y [reservas completas](../examples/creditos/professor-reservations.json).

Cada fila identifica student_id, domain nullable, id, kind, occurred_at, direction, posted_delta, reservation, quality, late y related_attempt_id. No incluye actores administrativos, request_id, traceparent ni payloads.

domain se obtiene del intento enlazado de la misma cohorte o de la atribución registrada en la operación económica de esa cuenta. Un cargo FIXED conserva su dominio lógico sin repartir el importe entre intentos. Una asignación o apertura consolidada no adquiere dominio por inferencia. MOVEMENTS y RESERVATIONS se muestran separados; EVENTS sigue siendo ADMIN.

### Caso institucional que debe entender la pantalla

Una moderación o evaluación puede tener tokens y costo USD positivo en physical.domains, pero no aparecer como débito del alumno. No calcular créditos descontados convirtiendo ese gasto físico. El cargo estudiantil es únicamente financial.balance.consumed y su historial canónico.

La respuesta de ejemplo distingue el gasto registrado de moderación del consumo financiero de asistencia. Lo desconocido queda null con un subtotal conocido. Una key GLOBAL, COURSE o USER no cambia la autorización ni demuestra por sí sola el pagador.

### Trabajo frontend y aceptación

- [ ] Consumir los cuatro contratos nuevos para el panel docente, sin abrir ADMIN.
- [ ] Usar créditos backend, no sumar enteros redondeados por alumno.
- [ ] Mostrar USD solo en roles autorizados, nunca en STUDENT.
- [ ] Distinguir agregado financiero, cargo individual y costo físico institucional.
- [ ] Dominios dinámicos, estimaciones, desconocidos, reservas y ajustes visibles.
- [ ] Tabla con alumnos sin asignación y estados de padrón/cobertura explícitos.
- [ ] Paginar historia/listado sin asumir snapshot congelado.
- [ ] Docente lector consulta pero no recarga; profesor ajeno y estudiante no acceden.
- [ ] Probar dos cohortes y dos alumnos, GLOBAL/COURSE/USER y ausencia de datos.
- [ ] Verificar saldo STUDENT/PROFESSOR/ADMIN, costos institucionales sin débito y ajuste tardío.
- [ ] Diferenciar implementación local, merge, despliegue y E2E real.

Estos endpoints están implementados en la rama de este incremento; la aceptación frontend, el SHA realmente desplegado, Gateway/Courses y la E2E siguen pendientes hasta obtener evidencia. No tocar flags ni tarifas para adaptar la pantalla.

### Bolsa distribuible y recargas para Profesor y ADMIN (OpenAPI 4.31.0)

`GET /api/llm/courses/{course_cohort_id}/ai-budget/credits` devuelve la bolsa económica real en CREDITS_V1, con `total`, `allocated`, `committed_outside_allocations` y `available` (`credits` visible y `exact_credits`), más `distributable_credits` apto para escritura. Un curso sin presupuesto responde `configured:false`, `version:0` y cero. `available` puede ser negativo; no calcular la bolsa sumando saldos de alumnos. Profesor lector, escritor y ADMIN conservan el acceso del GET USD.

La recarga individual existente es `POST /api/llm/courses/{course_cohort_id}/ai-budget/students/{student_id}/top-ups/credits`. La nueva recarga incremental masiva es `POST /api/llm/courses/{course_cohort_id}/ai-budget/students/bulk/top-ups/credits`, con `Idempotency-Key: <uuid>` y `{"student_ids":["<uuid-A>","<uuid-B>"],"credits":"5000","reason":"Ampliación autorizada"}`. Recibe hasta 500 entradas; duplicados se aplican una vez. Es todo o nada. El `200` incluye `operation_id`, `total_delta`, `items` con los mismos campos que la recarga individual, y `course_pool` resultante. Ejemplo: asignaciones 2000 y 0 pasan a 7000 y 5000; el saldo disponible puede ser menor por consumo o reservas.

Después del `200`, refrescar bolsa, resumen y alumnos. Si la respuesta se pierde o hay timeout/5xx incierto, repetir el mismo POST con la **misma** clave y payload para recuperar los mismos IDs; un payload distinto con esa clave responde `409 idempotency_conflict`. `409 budget_exceeded` significa que ningún asiento del lote se aplicó. No usar la asignación masiva absoluta para simular incrementos.

Para habilitar escrituras en frontend, confirmar primero el SHA backend desplegado y las rutas a través del Gateway. Las migraciones V91/V165 ya son prerrequisitos; este cambio no agrega migraciones, variables ni flags. Hacer lecturas y comprobar permisos de Profesor/ADMIN; probar escrituras y replay solo con cuentas de prueba autorizadas, verificando saldo y auditoría.
