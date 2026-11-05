# Casos de prueba nuevos con IA para una rúbrica publicada

Fecha: 2026-11-03. Épica «#345 · G03 Evaluador».
Rama: `feature/casos-prueba-ia-rubrica-publicada` (desde `origin/develop` bb6c0db15, con el PR #397 integrado).
Contrato: aditivo, aprobado por Lucas (ver «Contratos y base de datos»). Migración Flyway: ninguna.

## Decisión anterior

- «Lanzar calibración → Casos nuevos» solo aceptaba casos cargados a mano:
  `POST /courses/{courseId}/rubric-packs/{versionId}/golden-set-confirmations` respondía 422 a cualquier `origin`
  distinto de `MANUAL`.
- No había forma de pedir esos casos a la IA de la plataforma ni a una IA externa para una rúbrica ya publicada: ambas
  opciones existían solo en el armado completo de rúbrica (`rubric-authoring`), que exige reenviar las dimensiones
  y vuelve a proponer los niveles.

## Motivo

El docente o admin que quiere medir de nuevo una rúbrica ya publicada con otras conversaciones de ejemplo no tenía
la opción «Con IA externa» y la «IA de la plataforma» no estaba disponible. Hace falta el mismo funcionamiento del
armado completo, pero solo para los casos de prueba.

## Regla vigente

Todas las rutas cuelgan de `/courses/{courseId}/rubric-packs/{versionId}/golden-set-authoring`, son solo de
personas docentes del curso con escritura y exigen que la rúbrica sea del curso y esté `PUBLISHED`
(404 si no es del curso; 409 `LLM_VERSION_SOURCE_NOT_PUBLISHED` si no está publicada).

1. **Prompt por defecto** (`POST /prompt-previews`, `{case_count?}`): se arma sin IA con las dimensiones, los pesos y
   los tres niveles de la rúbrica publicada. El docente no reenvía la rúbrica. Si con niveles pasa de 4000
   caracteres, el prompt lleva solo las dimensiones.
2. **IA externa** (`POST /external-templates` y `POST /external-validations`, sin gasto de IA): la plantilla JSON lleva
   solo `golden_cases` con las claves de la rúbrica. Lo pegado se valida con las mismas reglas que el armado completo
   (`BundleCasesReader`: turnos, roles, notas 0..100, claves exactas, justificaciones) y con los mismos errores por
   ruta. Un bundle que trae `dimensions` se rechaza (`$.dimensions`, `UNKNOWN_FIELD`): aquí se piden solo los casos.
3. **IA de la plataforma** (`POST /proposals` → 202, `GET /proposals/{id}`): reutiliza el trabajo `GOLDEN_SET_PROPOSAL`
   y `GoldenSetProposalTask`. Las dimensiones salen de la rúbrica; el generador escribe las conversaciones y la
   nota sugerida la pone el evaluador del curso (`ProposedCaseScorer`). Un trabajo activo por persona y curso
   (409 `AUTHORING_JOB_ACTIVE`; la misma `Idempotency-Key` repite sin chocar). Sin preflight: la rúbrica ya está validada.
   Cada persona ve solo sus trabajos. Si falta `challenge_context.statement`, se usa el `user_prompt` como enunciado.
4. **Confirmación** (`POST /golden-set-confirmations`, existente): acepta `MANUAL`, `AI_ASSISTED` y `EXTERNAL_AI`; el
   `origin` queda en la metadata de cada caso. Revalida los casos en el servidor y mantiene la guarda de
   calibración, la idempotencia y la transacción única.
5. **Créditos.** Las llamadas del generador de la propuesta pasan por el AI Gateway (`GENERATOR`), con la guarda de IA
   del curso al encolar, y quedan en `ai_call_log`. La calibración que se lanza al confirmar no descuenta créditos
   lógicos: solo observación física y guarda por permiso, igual que toda calibración. La IA externa no gasta IA.
6. **DTO nuevo.** `GoldenCasesBundle`: `{schema_version, golden_cases, provenance?}`, sin `dimensions`.

## Contratos y base de datos

- Base de datos: sin migraciones ni DDL. No se agregan tipos de trabajo (se reutiliza `GOLDEN_SET_PROPOSAL`).
- OpenAPI 4.49.0: cinco operaciones nuevas bajo `golden-set-authoring` y un esquema propio del curso,
  `CourseGoldenSetConfirmationInput`, con `origin` `[MANUAL, AI_ASSISTED, EXTERNAL_AI]`. `GoldenSetConfirmationInput`
  queda en `[MANUAL]` porque lo comparte la rúbrica institucional del admin, que sigue solo a mano (sus casos se
  guardan como `MANUAL`; `GoldenSetConfirmationService.checked` conserva esa regla y el curso usa su propia
  validación). Cambio aditivo y compatible. Sin AsyncAPI ni eventos.

## Pruebas

`GoldenCasesValidatorTest`, `ExternalGoldenCasesServiceTest`, `GoldenCasesPromptBuilderTest`,
`GoldenCasesAuthoringServiceTest`, `CourseGoldenSetAuthoringControllerTest`, `GoldenSetConfirmationServiceTest`
(orígenes nuevos) y `GoldenSetAuthoringIT` (flujo externo y de plataforma de punta a punta, con el consumo registrado).
