# Handoff: ciclo de calibración

> **Rama:** `fix/auditoria-decisiones-sprint1/grupo-a-skills-resiliencia`
> **Alcance:** ver [`alcance-rama-calibracion.md`](alcance-rama-calibracion.md). Solo el ciclo de calibración. No tocar evaluador, moderador, tutor, RAG ni seguridad.
> **Reglas:** no hacer `git push`. No commitear sin pedido. No modificar `AGENTS.md` ni `CLAUDE.md`. No cambiar umbrales ni reglas de Checkstyle o PMD.

## 1. Ciclo de calibración

1. Cargar API key eligiendo proveedor (queda cifrada).
2. Elegir modelo y habilitarlo como candidato.
3. Agregar Golden Set, rúbrica y skill.
4. Elegir curso o desafío.
5. Probar la calibración. Se aprueba si cumple PAR-14: MAE final ≤ 5 y error individual ≤ 10.

Criterios: `docs/03-capacidades-de-ia/golden-set-y-calibracion/02-especificacion-funcional.md` §10.

## 2. Estado de la rama (verificado 2026-10-11)

- HEAD: `9bda7d6a`, dos commits por delante de su upstream (`10e17324`, `9bda7d6a`). Sin push.
- Los 34 archivos locales ya están commiteados. El árbol de trabajo está limpio.
- `origin/develop` (`129866fa`) **no** está integrado: 82 commits de develop faltan en la rama, y la rama tiene 305 propios.
- No hay rebase en curso. El log `rebase-logs/...-2026-10-09.md` tiene conflictos con decisiones registradas, pero el rebase no se aplicó.
- El último gate verde que consta en la memoria es sobre `4c9d3607`. **No corrió sobre `10e17324` ni `9bda7d6a`.**

## 3. Qué hay que arreglar, en orden

0. **Cifrado de la API key: cerrado.** `EncryptedSecretService` (AES-256-GCM), `provider_credentials` (migración `V17`) y `ProviderCredentialController` con `requireHumanAdmin()`. Verificado con `./mvnw -pl app test`: `EncryptedSecretServiceTest` 7/7, `ApiKeyCustodyTest` 5/5, `ProviderErrorRedactionTest` 2/2. Pendiente solo `CredentialFlowIT` (integración, Testcontainers), que entra en el gate del punto 1.

1. **Verificar el gate sobre HEAD actual.**
   ```bash
   git diff --check
   ./mvnw clean compile
   ./mvnw verify
   ./mvnw jacoco:report
   ```
   Cobertura mínima 90 %. Si falla, arreglar código o tests, nunca reglas ni umbrales. Informar comandos, resultados y lo que no se pudo correr.

2. **Integrar `develop`.** Usar la skill `rebase-develop`. Se detiene en cada conflicto y necesita decisión del dueño de la rama. Los conflictos previos estaban en `llm-service.openapi.yaml` y `AttemptEvaluationService.java`. Esas partes son del evaluador, pero el conflicto del OpenAPI afecta al contrato de calibración, así que se decide con cuidado. Al final repetir el gate.

3. **Confirmar que el ejecutor real de calibración cumple el plan.** `RealCalibrationExecutor` existe, pero `plan-calibracion-real-y-activacion-par14.md` figura como "Pendiente". No verifiqué si:
   - persiste cada caso en `calibration_case_results`,
   - actualiza progreso por caso,
   - termina en `PASSED` o `FAILED` usando `CalibrationMetrics`,
   - maneja timeout, 429, 5xx y respuesta malformada sin exponer secretos.

   Verificar con pruebas focalizadas de `CalibrationMetrics` (umbral exacto 5, error individual exacto 10) y de la persistencia por caso.

## 4. Fuera de alcance (no tocar)

- Quitar el header `X-Workbench-Profile` de `WorkbenchCorsConfiguration`. El plan de alineación productiva lo elimina, pero es un cambio del Workbench y no del ciclo de calibración. No se hace en esta rama.
- Decisión sobre el modelo de la corrida: ya no aplica a esta rama.
- Evaluador, moderador, tutor, RAG y seguridad. Incluye `F18`, `SEC-*`, `validar-moderacion.sh` y el puente Kafka del evaluador.
- Fake gateway: no requiere cambios para calibración. Solo reenvía identidad y cohortes.

## 5. Pendientes externos

- Allowlist de `llm-service` en el Gateway real.
- Ruta y scope de contenidos de Cursos.

## 6. Entrega

Al cerrar, PR contra `develop` con el gate en verde. No empujar sin que lo haga una persona.
