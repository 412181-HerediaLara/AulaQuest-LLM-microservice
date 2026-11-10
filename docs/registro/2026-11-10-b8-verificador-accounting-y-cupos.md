# B8 — Verificador monetario contra Accounting y cupos del docente

Fecha: 2026-11-10. Rama `feature/b8-accounting-verifier-market-pools`, base `origin/develop` `113352406`.
Origen: tpi-llm#416 (opción B acordada con Mercado y Accounting), tpi-accounting#434/#436, tpi-market#369.
Contrato: [mercado-b8-creditos-ia-contrato-candidato.md](../contracts/equipos/mercado-b8-creditos-ia-contrato-candidato.md).

## Qué cambia

- `AccountingHoldVerifier`: adaptador de producción de `MonetaryDebitVerificationPort`. Lee el hold
  por `GET /api/accounting/holds/{hold_id}` (o por orden cuando no hay `hold_id`) por el Gateway, con
  token propio de `llm-service` (audience `accounting-service`, scope `accounting.account.read`,
  organización de la orden). Mapea `PENDING → HELD`. Evidencia incompleta, ilegible, cualquier error
  HTTP, timeout o falta de token → `UNVERIFIABLE` (503). Otro `order_type` o un `hold_id` que no es
  UUID → contradicción (422 `payment_evidence_mismatch`), sin reintento.
- `MonetaryDebitVerificationPort.Claim`/`Verification` suman la cohorte: el vínculo exacto compara
  organización, cohorte, alumno, orden, oferta, créditos y hold.
- `POST /api/llm/v2/credits/courses/{course}/market/pools`: el docente (`llm.budget.write` +
  membresía con escritura) reserva parte de la capacidad de la cohorte como cupo de una oferta de
  Mercado y fija su paquete. Compone `configureCap` y `bindPackage`; no crea créditos. Contrato
  `credit-economy.openapi.json` 0.3.0 y `llm-service.openapi.yaml` 4.69.0 (aditivos).
- Defaults de `llm.credits.market.*` alineados con el registro de `tpi-system-compose`
  (`market-service`, `llm.credit-purchase.manage`, `llm.credit-pool.manage`).

## Qué no cambia

Sin migraciones, sin dependencias nuevas, sin tocar el ledger ni las rutas B8 existentes. Todo
sigue detrás de `llm.credits.market.enabled=false`. Las rutas de fondos v2 siguen con su propio flag.

## Pendiente fuera de este incremento

- **G03:** activar `MANAGED` en las cohortes que vendan créditos (ADR-031). Sin eso el link y el
  aprovisionamiento rechazan la cohorte.
- **tpi-system-compose:** `llm-service` necesita `accounting.account.read` (`needs` y
  `organization_assert` hacia `accounting-service`); sin eso toda verificación es 503.
- **tpi-llm#434:** cierre definitivo de una orden pagada sin entrega (compensación).
