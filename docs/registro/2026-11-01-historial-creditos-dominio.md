# Dominio funcional en el historial de Créditos del alumno (v1 y v2)

Fecha: 2026-11-01. Épica G03 — Economía de Créditos (cierre interno, sin B8). Responsable: Agostina.
Rama `feature/credits-history-domain`, base `b0e12804c` (merge de la PR #379), actualizada con `develop` en `9f32025c7` (PR #380, #385 y #383).

## Decisión anterior

El historial de profesor (`GET /courses/{course_cohort_id}/ai-consumption/credits/history`) ya devolvía `domain`
por movimiento. El del alumno no: ni `GET /me/ai-consumption/history` (v1) ni
`GET /api/llm/v2/credits/courses/{course}/me/history` (v2), cuyo `Movement` solo tenía id, operación, dimensión,
monto y fecha. Frontend lo reportó como faltante del merge de la economía por partidas.

## Causa

El dato existía: cada operación de IA graba su dominio al reservar, en `gateway_economic_operations.domain`
(FIXED, V146) y `gateway_economic_requests.domain` (PROVIDER_COST, V165), además de `ai_call_log.domain` por
intento físico. Las consultas del alumno no lo proyectaban:

- v1: `CreditHistorySql` no tenía columna de dominio y `CreditReadModel.Movement` no lo transportaba.
- v2: `JdbcCreditEconomyQueries.history` leía `credit_postings` sin resolver a qué hecho del ledger apunta cada
  posting. Además, en modo TRACKING los postings referencian el **nombre de la tabla** del ledger
  (`gateway_economic_operations`, `…_requests`, `…_attempt_balances`, `…_entries`), no `FIXED/REQUEST/ATTEMPT`.

## Regla vigente

- `domain` es el valor persistido por la operación de IA, en la lista cerrada de `AiCallDomain` (snake_case),
  incluido `unattributed` cuando el llamador no lo informó. No se infiere de textos, modelos ni fechas.
- v1: cada rama de `CreditHistorySql` lo toma de la fila del ledger que ya origina el movimiento (operación FIXED,
  intento y solicitud PROVIDER_COST, evento de la operación). Asignaciones, recargas y la apertura consolidada
  devuelven `null`. No hay joins nuevos, así que no cambian conteos, orden ni paginación.
- v2: `POSTING_DOMAIN` resuelve el dominio con búsquedas por clave primaria según `reference_type`, aceptando el
  vocabulario canónico y el de TRACKING, y exigiendo que el hecho pertenezca a la misma cohorte. Referencias sin
  operación de IA (checkpoint, fondos, asignaciones, mercado, sustituciones, apertura) devuelven `null`.
- El campo viaja siempre (también como `null`) aunque la aplicación serialice con `non_null`.
- Nada de esto cambia importes, saldos, FIFO, reservas ni la cantidad de hechos financieros.

## Contratos y migraciones

- OpenAPI principal **4.46.0** (la 4.44.0 es de la PR #380, la 4.44.1 de la #385 y la 4.45.0 de la #383) (aditivo): `StudentCreditMovement.domain` (`string | null`, requerido en la
  respuesta). Ejemplos `student-history.json` y `student-reservations.json` actualizados.
- `credit-economy.openapi.json` **0.2.0** (aditivo, rutas aún apagadas): `Movement.domain` nullable.
- Sin Flyway nuevo, sin cambios de AsyncAPI, permisos ni rutas.

## Documentos corregidos

[creditos-estudiantes.md](../contracts/equipos/creditos-estudiantes.md) (aviso y semántica para frontend),
[economia-creditos-por-partidas-historial.md](../02-arquitectura-y-plataforma/economia-creditos-por-partidas-historial.md)
y [decisiones y pendientes](../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md) (pendientes: granularidad
del v2, diferencias con la vista docente, historial ADMIN).

## Evidencia de prueba

- `CreditResponseMapperTest`: dominio persistido y `null` explícito en el JSON del alumno; el ADMIN no lo recibe.
- `CreditEconomyReadHttpTest`: el `Movement` v2 serializa `domain` con valor y como `null` aun con `non_null`.
- `EconomicLedgerIT` (PostgreSQL): FIXED `evaluator` y PROVIDER_COST `tutor` con liquidación tardía; vistas
  MOVEMENTS, RESERVATIONS y EVENTS; ids sin duplicar; otro alumno con `rag` no aparece; mismo dominio por fila que
  el historial docente; v2 en TRACKING con el mismo conteo de postings que la tabla.
- `CreditProvenanceIT` (PostgreSQL, MANAGED): una operación FIXED repartida entre dos fuentes da dos postings
  v2 con `reference_type=FIXED` y `domain=tutor`, y una sola fila en el historial v1.
- Contrato: `CreditOpenApiContractTest`, `CreditEconomyContractTest`, `ContractCoherenceTest`, `OpenApiContractTest`.
- Gate integral: ver el resumen de la PR.
