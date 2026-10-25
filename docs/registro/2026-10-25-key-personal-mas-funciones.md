# La key personal del docente en más funciones, con suspensión y reapertura

Fecha: 2026-10-25. Rama: `feature/personal-key-mas-funciones` (actualizada con `origin/develop` por
merge, sin rebase). Contrato 4.25.0 aditivo; migraciones V187 y V188.

## Decisión anterior

[ADR-027](../00-gobierno-y-evolucion/adr/ADR-027-api-keys-en-vault-y-configuracion-por-curso.md):
la key personal del docente (alcance USER, "Mis keys") servía solo para su generador de teóricos
(por docente) y para el tutor del curso (uno por curso). Todo lo demás consumía la bolsa de la
cátedra y, si la bolsa o el saldo se agotaban, la función se caía.

## Motivo

La cátedra quiere que el docente pueda costear con su propia key la moderación del tutor, la autoría
y corrección de prácticos, la corrección de abiertas, el @agente y los evaluadores, sin tocar el
saldo del curso, y que una key sin saldo o con fallas repetidas no rompa el servicio.

## Regla vigente

1. **Usos** (`PersonalKeyUse.of(dominio, función)`): `generator` (uno por docente) y `tutor`,
   `moderator`, `authoring`, `practical_grader`, `open_answer_grader`, `agent` y `evaluator` (uno
   por curso; la última activación reemplaza a la anterior; la activa cualquier docente con escritura
   en el curso). Un valor fuera de la lista responde 422 con `allowed`.
2. **Solo modelos recomendados** (`RecommendedModels.admits`): el modelo recomendado para la función;
   donde no hay recomendado, cualquier modelo de chat. `evaluator` solo admite el mismo modelo que el
   evaluador activo del curso, y su 422 trae ese modelo en `params.recommended`.
3. **Intento y caída**: cada función prueba primero la key del docente. Si la llamada **no generó**
   (falla del proveedor o respuesta inválida) sigue con la configuración del sistema. Un **timeout**
   no se reintenta con la key de la plataforma: pudo haber generado y cobrado, así que se informa
   resultado incierto (en el corrector de abiertas, la corrección queda sin IA).
4. **Costo y topes**: toda llamada con una key con dueño corre sin costo para la plataforma. El tope
   por alumno sigue al tutor y aplica a lo que el alumno ve y se identifica por alumno: tutor (con el
   clasificador), @agente y evaluador. Los correctores no llevan `student_id` en su contrato y no se
   topean; el generador de prácticos tampoco.
5. **Corte y reapertura** (D5): tres fallas seguidas cortan la key 10 minutos, duplicando hasta 60; un
   éxito o el "Probar" del docente reinician la cuenta. El saldo agotado se reabre al rotar la key o
   con "Probar". La cuenta vive en `credential_economic_availability` (compartida entre réplicas) y
   se informa como `SUSPENDED` con motivo y fechas. Un breaker por key: su falla no abre el de la
   plataforma.
6. **Blindaje de la calibración**: una key con dueño no es candidata, ni se marca verificada por
   calibración, ni se promueve a evaluador de la plataforma.
7. **Consumo propio**: `GET /me/ai-consumption/credentials` muestra a cada docente solo el saldo y el
   gasto de sus keys.

## Fuentes

- [ADR-029](../00-gobierno-y-evolucion/adr/ADR-029-key-personal-del-docente-en-mas-funciones.md).
- `docs/contracts/llm-service.openapi.yaml` 4.25.0.
- Migraciones `V187__personal_key_more_functions.sql` y `V188__personal_key_temporary_suspension.sql`.

## Documentos corregidos

- `ADR-029`: versiones de migración (V187/V188), flujo de la rama (merge, sin rebase), numeración de
  ADR, alcance del tope por alumno, regla de fallas y alcance de la corrección de abiertas.
- `docs/contracts/llm-service.openapi.yaml`: notas de la 4.25.0, `params.recommended` del evaluador,
  alcance del tope y tipos del consumo propio.

## Históricos relacionados

- `docs/registro/2026-10-14-api-keys-vault-y-modelos-por-curso.md`.
- `docs/02-arquitectura-y-plataforma/14-api-keys-vault-y-modelos-por-curso.md` §16.

## Responsable

Equipo LLM (PR #316), con revisión de front para el contrato de F2–F5.

## Evidencia de prueba

- `./mvnw verify` sobre la rama actualizada (resultado en el PR #316).
- Pruebas focalizadas: `PersonalKeyRoutingTest`, `PersonalKeyAttemptTest`,
  `GatewayPracticalGraderModelTest`, `GatewayOpenAnswerJudgeTest`, `PersonalKeyActivationServiceTest`,
  `PersonalKeyIT`, `PersonalKeySuspensionIT`, `MyKeysAndCourseSetupIT`, `GatewayEconomicUpgradeIT`.

## Nota operativa

Las migraciones se numeraron V185/V186 en commits intermedios de la rama y quedaron en V187/V188 al
integrar `develop`. Una base que haya aplicado la numeración anterior necesita `flyway repair` (o
recrearse) antes de actualizar: el checksum de V185/V186 ya no coincide.
