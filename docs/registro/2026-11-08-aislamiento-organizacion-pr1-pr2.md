# Aislamiento por organización, PRs 1 y 2: pantallas, modelos y plata

Fecha: 2026-11-08 (registro escrito el 2026-11-09, junto con el del PR 3). Responsable: DiscaJulieta.
PR 1: `2026-P4-BE/tpi-llm#439` (rama `fix/llm-admin-organization-scope`), mergeado el 2026-11-07
como `7c75d`. PR 2: `2026-P4-BE/tpi-llm#444` (rama `feature/llm-org-modelos-plata`), mergeado el
2026-11-08 como `66dbb`. Sigue el [PR 3](2026-11-09-aislamiento-organizacion-pr3.md). El modelo
completo y vigente está en [arquitectura 22](../02-arquitectura-y-plataforma/22-aislamiento-por-organizacion.md).

## Qué pasaba

- Un ADMIN de UBP veía y podía operar las keys y el consumo de TUP. El fix `e823c` lo cortó en las
  pantallas de "IA" y "Consumo de IA", pero el problema de fondo seguía.
- Había una sola configuración de modelos para toda la plataforma: **UBP podía gastar una key de
  TUP**, por modelo principal o por respaldo.
- Los topes diarios eran compartidos: si una organización los agotaba, dejaba sin IA a las demás.
- Las keys `GLOBAL` y los datos sin curso no tenían organización (`V196` solo la completa cuando hay
  curso).

## Regla vigente

### PR 1: pantallas

- **Keys:** el listado, la edición, la rotación, el borrado, la prueba y la gestión de modelos solo
  operan keys de la organización. `discover-models`, `test-model` y `deployments` responden 404 si
  la key es ajena (antes 409 `LLM_CREDENTIAL_NOT_ACTIVE` si no existía). El nombre de una key es
  único por organización, así que el 409 ya no revela el nombre de una key ajena. El alta de una key
  `GLOBAL` sin organización falla, y el servicio destruye el secreto ya guardado.
- **Consumo y fondos:** los informes, saldos y gastos excluyen las filas sin organización y las de
  otra. Los fondos y top-ups solo listan las keys propias y las personales.
- **Rutas del evaluador (M8, pedido de la revisión):** las seis rutas por id de
  `/admin/evaluator-models/**` responden 404 si el candidato es ajeno; `active` y
  `calibration-target` devuelven cuerpo nulo si el modelo es de otra organización; el listado solo
  muestra candidatos propios.
- **Freno del evaluador (provisorio, reemplazado por el PR 3):** como el evaluador vigente, el
  objetivo y los slots seguían siendo únicos, `activate`, `select-for-calibration` y el alta en un
  slot respondían 409 si lo que estaba en uso era de otra organización. La comprobación y el cambio
  van en el repositorio, bajo un `pg_advisory_xact_lock` y en la misma transacción (`e6495`), y
  alcanzan también a la promoción por calibración. Los eventos SSE llegan solo a la organización que
  activó.
- **`ProviderCostSession.authorize`** dejó de perder la organización.
- **OpenAPI 4.55.0 (aditivo):** los 404 de esas rutas y el 409 del freno.
- **Paso manual previo al despliegue:** asignar a TUP las keys `GLOBAL` sin organización
  (`update llm.provider_credentials set organization_id = '<UUID de TUP>' where scope = 'GLOBAL'
  and organization_id is null`).

### PR 2: modelos y plata

Un commit por punto:

1. **`2b138` Tests de guarda:** `AdminRouteOrganizationCoverageTest` y `TableOrganizationCoverageIT`
   (ver arquitectura 22, secciones 6 y 7).
2. **`6811e` migración `V218`** (nació como V215; se renumeró en el merge `6ed6b` sin cambiar el
   contenido) y **`7f583`**, que pasa el placeholder a los tests que migran con Flyway a mano:
   - `organization_id NOT NULL` en `function_model_config` y sus respaldos,
     `function_fallback_deployments`, `provider_switch_audit`, `evaluator_incidents`,
     `gateway_budget_policies` y `ai_provider_funds`; `function_model_config` pasa a clave
     `(organization_id, function)`.
   - `provider_credentials`: las `COURSE` toman la organización de su curso;
     `CHECK (scope = 'USER' or organization_id is not null)` e índice único de nombre por
     organización. La migración verifica antes que no queden `GLOBAL` sin organización ni nombres
     repetidos y falla con un mensaje claro.
   - Variable `EXISTING_DATA_ORGANIZATION_ID` sin valor por defecto, con test de binding.
3. **`82b09` Organización en cada llamada:** los workers fijan la organización de la fila o de su
   curso con `RowOrganizationScope` (M4); `AiCallScope.propagate` la lleva al hilo de la llamada al
   proveedor.
4. **`0dd63` Modelos y keys:** cadenas, deployments, fallbacks, incidentes del evaluador, reemplazos
   por curso y modelo de embeddings se resuelven en la organización de la llamada. M3:
   `ProviderInvocationGateway` rechaza con `FOREIGN_CREDENTIAL` una key de otra organización.
5. **`40865` Topes y fondos:** contadores, reservas y políticas por organización y función (M7). El
   tope por defecto del evaluador pasa a `application.yml` y se elimina `GatewayBudgetPolicySeeder`.
6. **`40ec3` Moderación:** cada organización modera con su asignación. Sin asignación, el respaldo del
   chat usa solo `onnx-toxicity`, nunca un clasificador pago con la key de plataforma, y el chat no se
   bloquea.
7. **`6c46a` Fondos de keys personales:** se leen en cualquier organización de su dueño.
8. **`ae969` Freno del evaluador:** los `UPDATE` de `activate`, `selectForCalibration` y del archivado
   del slot solo liberan modelos con keys de la misma organización.
9. **`b8105` Tests:** `CalibrationVerificationControllerTest` deja de filtrar la organización de
   prueba al hilo de otros tests.

**Excepción a la skill `tpi-adopt-organizations`:** `V218` completa datos existentes, porque hay datos
de TUP que conservar. Se avisó a Identidad y Usuarios.

## Pruebas

- PR 1: `AdminProviderOrganizationIsolationIT` (keys, fondos y consumo; reproduce también el 404 de
  "Mis keys" a un docente sin organización, que sale de `GatewayIdentityFilter`). Gate completo sobre
  `b5fc7`.
- PR 2: `ModelOrganizationIsolationIT` (cadenas, M3, topes, créditos, reemplazos de curso y
  moderación), `GatewayBudgetOrganizationTest`, `AssignedModerationClassifiersOrganizationTest`,
  `ModerationClassifierSourceFallbackTest`, `AiCallScopeOrganizationTest`,
  `WorkerOrganizationBindingCoverageTest`, `AiCredentialFundsControllerIT` (key personal en dos
  organizaciones) y `FlywayUpgradePostgresTest` (placeholder inválido, keys `GLOBAL` sin organización,
  nombres repetidos). Gate completo sobre `b8105`: 10.490 unitarios y 2.144 ITs sin fallas, 0
  violaciones de Checkstyle y PMD, 96,1 % de cobertura de líneas en `app`.

## Antes de desplegar el PR 2

1. El PR 1 desplegado y el `UPDATE` de las keys `GLOBAL` corrido. Sin eso, `V218` falla.
2. `EXISTING_DATA_ORGANIZATION_ID` con el UUID de TUP.
3. `pg_dump` de la base.
4. `onnx-toxicity` habilitado (`LLM_MODERATION_ONNX_TOXICITY_ENABLED`, `_URL`, `_API_KEY`) y la
   moderación social de TUP asignada.
5. UBP queda sin IA hasta cargar sus propias keys.
