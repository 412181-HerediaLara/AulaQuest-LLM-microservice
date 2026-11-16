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

- Migración **V234** `gateway_exposure_resolutions` (aditiva, sin backfill). `develop` ya aplicó
  V225 y Flyway no corre fuera de orden, así que tiene que ser posterior. En ese momento, V226–V231
  y V233 estaban reservadas por las ramas `feature/modos-por-funcion-*`, y V232 quedaba libre por si
  era de esa misma serie; tras integrar V234/V235, esa secuencia se renumeró a V236–V243 y la migración M3 se
  difirió. La tabla no tiene `organization_id` (hereda de `gateway_economic_accounts`), así que el
  trigger de V223 no la alcanza.
- OpenAPI 4.72.0 (aditivo): una ruta nueva. Ninguna ruta existente cambia.

## Aprobación (CLAUDE.md §3)

- **Pedido y aprobación del alcance** (migración Flyway posterior a V220 y punto de entrada
  administrativo en `/api/llm/**`): `412785-Tejerina-Ridder` (G03), 2026-11-09, al pedir de forma
  explícita implementar el mecanismo "incluyendo una migración Flyway posterior a V220 si realmente
  hace falta" y reutilizando los mecanismos administrativos existentes. Cubre la tabla
  `gateway_economic_exposure_resolutions` y la ruta nueva.

## Decisiones de diseño

- **Sin asiento en `entries`:** `gateway_economic_entries` registra solo consumo. La retención vive
  en `attempt_balances.held_usd`, que leen directo `credit_canonical_facts` (V203) y las posiciones
  de V165. Un asiento de 0 afirmaría un consumo nulo, que es justo lo que la decisión no dice.
- **Evidencia sin el flag de interrupción, también en `VALID`:** perder el usage de un éxito
  dejaría la operación EXPOSED. La demora está acotada por el timeout de la transacción del ledger
  (2 s); las escrituras previas al despacho siguen fallando si el hilo fue interrumpido.
- **Pertenencia antes del lock:** organización y cohorte se validan sin lock, así una operación
  ajena nunca bloquea otra cohorte. Otra cohorte u organización responde 404, también cuando reusa
  una `Idempotency-Key` existente.
- **`Idempotency-Key` única global:** el replay se busca por clave antes de conocer la cuenta, y con
  UUID aleatorios una colisión entre organizaciones es despreciable.
- **Cohorte fuera de la tabla:** se deriva de la cuenta (inmutable) y viaja en la auditoría; AGENTS
  §2 la exige en chunks, evaluaciones, eventos y trabajos de cola, no en esta decisión.
- **`X-Organization-Id` no es parámetro del contrato:** lo escribe el Gateway, como en el resto del
  contrato.

## Pendientes

- Resolver la operación histórica `c2e883fb…` con este mecanismo una vez desplegado.
- Ajustar el timeout del clasificador (propuesta 2000 ms dentro de los 6000 ms del Tutor) para
  reducir la frecuencia de estas retenciones.
