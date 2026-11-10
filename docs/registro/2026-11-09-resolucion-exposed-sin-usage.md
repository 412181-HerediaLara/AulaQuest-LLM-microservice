# 2026-11-09 — Resolución administrativa de retenciones PROVIDER_COST EXPOSED sin usage

## Contexto

En la primera prueba económica real de Créditos V1 (cohorte Aso prueba, 2026-11-09 19:13Z) el
clasificador Moderator despachó a Groq y terminó por timeout (1520 ms, límite 1500) sin `usage`.
La operación `c2e883fb-0510-45e0-946a-2c50fb591c01` quedó `EXPOSED`, su intento `OBSERVED`, y
998,4 Créditos del alumno retenidos sin cierre posible:

- `GatewayEconomicRecoveryWorker` nunca resuelve dinero EXPOSED y no selecciona intentos `OBSERVED`.
- `ProviderCostSettlement` solo cierra con ambos conteos.
- `EconomicRecovery.reconcile` solo acepta operaciones `FIXED`.

Con ~3,7 % de timeouts del clasificador (14 días, 11/297), estas retenciones agotan saldos sin
consumo confirmado. Al registrar el timeout aparecía además `DataAccessResourceFailureException`
("I/O error occurred while sending to the backend") porque el hilo cancelado seguía interrumpido.

## Decisión

1. Resolución **explícita, administrativa y auditable**, nunca automática:
   `POST /api/llm/courses/{course_cohort_id}/ai-budget/exposures/{operation_id}/resolutions`,
   solo ADMIN humano (`llm.budget-admin.write`) de la organización dueña de la cohorte, con
   `Idempotency-Key`. Única decisión: `INSTITUTIONAL_LOSS`.
2. La resolución **libera la retención como pérdida/riesgo asumido por la institución**: no crea
   consumo para el alumno ni afirma que el proveedor no facturó. El intento físico, sus eventos y su
   incertidumbre se conservan; la decisión queda una sola vez con actor, motivo, evidencia y
   correlación, y se audita en la misma transacción.
3. Con usage conocido corresponde liquidar la evidencia (camino existente), no esta resolución.
   Una evidencia tardía posterior a la resolución queda como hecho físico, sin débito.
4. La escritura de evidencia física corre sin el flag de interrupción del hilo cancelado.

## Cambios de persistencia y contrato

- Migración **V224** `gateway_exposure_resolutions` (aditiva, sin backfill). Se numeró V224 porque
  V221–V223 eran de `feature/llm-org-institucional-politicas`, que ya entró a `develop` (PR #454):
  V224 aplica justo después. La tabla no tiene `organization_id` (hereda de
  `gateway_economic_accounts`), así que el trigger de V223 no la alcanza.
- OpenAPI 4.67.0 (aditivo): una ruta nueva. Ninguna ruta existente cambia.

## Aprobación (CLAUDE.md §3)

- **Pedido y aprobación del alcance** (migración Flyway posterior a V220 y punto de entrada
  administrativo en `/api/llm/**`): `412785-Tejerina-Ridder` (G03), 2026-11-09, al pedir de forma
  explícita implementar el mecanismo "incluyendo una migración Flyway posterior a V220 si realmente
  hace falta" y reutilizando los mecanismos administrativos existentes.
- **Aprobación de merge**: pendiente de la review de la PR #457 contra `develop`.

## Revisión de la PR #457 (412139-Chachagua)

- **Aprobación (alto):** es la de la sección anterior, y cubre la tabla
  `gateway_economic_exposure_resolutions` y la ruta nueva. La migración es V224 (la descripción
  de la PR decía V221).
- **Sin asiento en `entries` (medio):** `gateway_economic_entries` registra solo consumo. La
  retención vive en `attempt_balances.held_usd` y la leen directo `credit_canonical_facts` (V203) y
  las posiciones de V165. Un asiento de 0 afirmaría un consumo nulo, que es justo lo que la decisión
  no dice. El IT verifica que la vista canónica cierra en 0/0 y, en MANAGED, `credit_facts_match`.
- **Interrupción en toda escritura de evidencia (medio):** se mantiene también para `VALID`,
  porque perder el usage de un éxito dejaría la operación EXPOSED. La demora está acotada por el
  timeout de la transacción del ledger (2 s). Queda documentado y con test del caso exitoso.
- **Clave de idempotencia (bajo):** una clave de otra organización o cohorte responde 404, no 409.
- **Lock (bajo):** la pertenencia se valida sin lock; una operación ajena nunca bloquea otra cohorte.
- **Trigger (bajo):** `WHEN (NEW.delta_usd > 0)` evita invocarlo fuera de los débitos.
- **Contrato (bajo):** el 400 incluye cuerpo ausente o malformado. `X-Organization-Id` no se
  declara como parámetro porque lo escribe el Gateway, como en el resto del contrato.
  `released_credits` es exacto: el redondeo solo afecta al campo de Créditos enteros, que no se expone.
- **Cohorte en la tabla (bajo):** no se agrega. Se deriva de la cuenta (inmutable) y viaja en la
  auditoría; §2 la exige en chunks, evaluaciones, eventos y trabajos de cola.

## Pendientes

- Resolver la operación histórica `c2e883fb…` con este mecanismo una vez desplegado.
- Ajustar el timeout del clasificador (propuesta 2000 ms dentro de los 6000 ms del Tutor) para
  reducir la frecuencia de estas retenciones.
- `feature/ai-policy-levels` también usaba V221: al integrarse tiene que renumerar después de V224.
