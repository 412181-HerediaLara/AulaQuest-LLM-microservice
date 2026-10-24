# Asistente del evaluador: el borrador de prompt y los casos golden se escriben en español

Fecha: 2026-10-24. Épica «#345 · G03 Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `fix/asistente-evaluador-en-espanol` (desde `origin/develop` f5c032d84).
Contrato: sin cambios en OpenAPI ni AsyncAPI. Base de datos: sin migraciones.

## Decisión anterior

Hay dos plantillas para las tareas del asistente que el docente usa para armar el evaluador del tutor:
`prompts/evaluator-authoring/prompt-draft-system-v1.txt` (`PROMPT_DRAFT`) y `golden-case-system-v1.txt`
(`GOLDEN_SET_PROPOSAL`). Las dos están escritas en español, pero no dicen en qué idioma responder.

## Motivo

En producción (`develop-0a5f8a3`), los tres borradores `PROMPT_DRAFT` del 23 y el 24/10/2026 salieron en
inglés. Tanto el `detailed_prompt` como el `message` de las advertencias empiezan con «You are an automated
evaluator…» o «The teacher's instruction…». La única propuesta `GOLDEN_SET_PROPOSAL` también salió en inglés,
con la conversación y las justificaciones. El modelo fue `openai/gpt-oss-120b`.

Desafíos Prácticos le muestra ese texto al docente para que lo confirme. El evaluador del tutor y los alumnos
trabajan en español.

## Regla vigente

1. `PromptDraftTask` usa `prompt-draft-system-v2.txt` y registra `generator_version = prompt-draft-v2`. La
   plantilla v2 pide el prompt detallado y cada advertencia en español, aunque el pedido o la rúbrica vengan en
   otro idioma.
2. `GoldenSetProposalTask` usa `golden-case-system-v2.txt` y registra `golden-case-v2`. La conversación y las
   justificaciones se piden en español.
3. Quedan sin traducir las claves del JSON, los tipos de advertencia (`AMBIGUITY`, …), los roles
   `STUDENT`/`TUTOR`, las claves de las dimensiones y los nombres de código. La forma de la salida y su
   validación no cambian.
4. Las plantillas v1 siguen en el repo. Los prompts ya aprobados con `prompt-draft-v1` conservan su texto y su
   versión: no se regeneran ni se traducen.

## Fuera de alcance

El idioma de la corrección de Desafíos Prácticos (`PRACTICAL_GRADER`) lo define el prompt que arma Tema 05.
Llm-service no le agrega instrucciones.

## Evidencia de prueba

| Comando | Resultado |
|---|---|
| `git diff --check` | ok |
| `./mvnw clean compile checkstyle:check pmd:check -pl app -am` | ok, 0 violaciones |
| Unitarios focalizados (`PromptDraftTaskTest`, `GoldenSetProposalTaskTest`, `DetailedPromptApprovalServiceTest`, `RubricDetailedPromptControllerTest`, `SyntheticGoldenSetAssistedControllerTest`) | 25/25 ok |
| `FakeEvaluatorAuthoringReplyFactoryTest` | 5/5 ok |
| IT `EvaluationPromptDraftIT` | 4/4 ok. La primera corrida falló porque el proveedor fake reconocía la tarea por `TAREA: …_V1`; se corrigió a `_V2` |
| `./mvnw clean verify` (primera corrida) | Unitarios: 7964, con 0 fallas y 3 errores de entorno (`FlywayUpgradePostgresTest`: timeout de Testcontainers; `HtmlExtractionAdapterTest` y `PresignedObjectDownloadAdapterTest`: servidor HTTP local). Los tres pasan corridos solos (23/23). Por esos errores no llegaron a correr los IT ni JaCoCo |
| `./mvnw clean verify` (segunda corrida) | Cortada antes de terminar. **El gate completo queda pendiente**: lo corre una persona o lo corre el CI del PR |
