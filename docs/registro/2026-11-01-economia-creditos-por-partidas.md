# Economía de Créditos por partidas — financiación independiente, procedencia FIFO y Mercado interno

Fecha: 2026-11-01 (decisiones del 2026-10-31). Épica G03 — Economía de Créditos. Responsable: equipo G03.
Rama `feature/g03-credit-economy`, base `012ae25c21278385f266e10d261b59fa5e18c6e4`. Decisión: [ADR-031](../00-gobierno-y-evolucion/adr/ADR-031-economia-creditos-por-partidas.md).
Continuidad y evidencia: [economia-creditos-por-partidas.md](../02-arquitectura-y-plataforma/economia-creditos-por-partidas.md).

## Decisión anterior

La bolsa de IA de una cohorte era un único total absoluto fijado por ADMIN (`PUT /admin/courses/{id}/ai-budget`),
repartido por el docente y debitado por el ledger USD. No existía procedencia de los fondos, aportes docentes,
derechos comprados ni capacidad reservada para Mercado.

## Regla vigente

- Una sola bolsa por cohorte. ADMIN fija **su** contribución con un comando nuevo; los aportes docentes
  aprobados conservan identidad propia. El ledger USD sigue siendo canónico (`CREDITS_V1` = 100.000 Créditos/USD);
  no hay otra wallet.
- Las fuentes se reparten en partidas FIFO con antigüedad durable. Reservas y consumos se atribuyen a partidas;
  la congelación restringe solo el remanente de la fuente afectada.
- Una compra interna transfiere capacidad de un cupo, cubre deuda y reservas previas sin otro débito y protege
  solo el remanente no consumido.
- `PUT /admin/courses/{id}/ai-budget` conserva el total absoluto; en una cohorte MANAGED con aportes docentes,
  cambiar el total responde `409 economic_contract_upgrade_required` sin escribir.
- Las rutas `/api/llm/v2/credits/courses/{course}/**` existen solo con `llm.credits.http-enabled=true` (ausente) y
  exigen capacidades de Identity que todavía no están dadas de alta. No hay endpoint de activación de MANAGED.

## Contratos y migraciones

- OpenAPI **4.43.0** (sobre la 4.42.0 de develop; se preparó como 4.36.0, 4.39.0 y 4.40.0 en sincronizaciones previas), aditivo: 409 documentado en el PUT, `MARKET_PURCHASE` en `AiBudgetCredit.source`,
  referencias a [`credit-economy.openapi.json`](../contracts/credit-economy.openapi.json). AsyncAPI sin cambios.
- Flyway **V201–V207**, aditivas (tablas de fuentes, partidas, journal, comandos, cupos y órdenes; vistas y
  triggers de conciliación). Ninguna migración anterior cambia. Al desplegarse se aplican, pero ninguna cohorte
  se incorpora sola: el corte a TRACKING es un comando explícito.

## Documentos corregidos

[creditos-estudiantes.md](../contracts/equipos/creditos-estudiantes.md) y
[handoff-integracion-creditos.md](../contracts/equipos/handoff-integracion-creditos.md) (aviso a consumidores),
[credit-economy-authorization.md](../contracts/credit-economy-authorization.md),
[requisitos a otros micros, sección D](../contracts/requisitos-a-otros-micros.md) (B8) y
[decisiones y pendientes](../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md).

## Pendiente

B8 (integración real con Mercado y Accounting) bloqueado: no existe oferta de Créditos de IA en Mercado, ni
compensación de un cobro sin entrega en Accounting, ni identidad técnica Mercado→LLM. Antes de activar: grants de
Identity, transición frontend por cohorte y rollout autorizado sobre bases persistentes.

## Evidencia de prueba

Gate integral del 2026-11-01 (`verify -Dintegration=true`, exit 0): 9.524 unitarias y 1.919 de integración sin
fallos, Checkstyle/PMD en verde, JaCoCo 96,24 % (dominio 92,54 %, RAG 98,39 %). Logs y conteos en el documento
de continuidad.
