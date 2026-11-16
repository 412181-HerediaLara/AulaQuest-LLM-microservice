# Merge de develop en feature/modos-por-funcion (PR #496)

Estrategia: merge (no rebase) de origin/develop (9fa6507db). 13 conflictos resueltos.

## Decisiones
- **Fuente de verdad de modos por funcion:** `function_availability_policy` (ADR-032). El gate de develop
  (`FunctionGateService`, `SystemCandidatePicker`) se adapto para leerla via `FunctionAvailabilityResolver`.
- **`/admin/function-modes`:** GET lee la politica; PUT agenda el cambio con la logica de ADR-032
  (respuesta con `pending_mode` / `pending_effective_at`). Cambio de comportamiento frente a develop
  (antes se aplicaba al instante): avisar a Facundo.
- **Tabla `function_mode` de develop:** no se usa; `FunctionModePort` queda solo con `find`.
- **Migraciones** (la 246 de develop nunca corrio): renumeradas a V259-V264; V260 ya no agrega
  `routing_reason`; nueva V265 amplia `ai_call_log_routing_reason_check` con `ORG_FALLBACK`.
- **ModelInvocationService:** conserva resolver, `personalFunction` y `policyRouting` propios
  mas `systemPicker` y `revisions` de develop.
- **PMD GodClass:** `GatewayOpenAnswerJudge` extrae `JudgeSafeguards`.
- **Tests:** ITs de develop que sembraban `function_mode` ahora usan `FunctionModeSeed`;
  `OpenApiContractTest` a 4.82.0 (techo de 7 rutas sin documentar respetado).
- **OpenAPI:** 4.82.0.

## Gate
`git diff --check` OK; `./mvnw clean verify` BUILD SUCCESS (0 fallas, Checkstyle 0, PMD 0,
cobertura cumplida, `app` 96,70%); `./mvnw jacoco:report` OK. No push.
