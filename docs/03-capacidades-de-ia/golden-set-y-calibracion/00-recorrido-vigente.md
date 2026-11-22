# Calibración y evaluación: recorrido vigente

Corte: 20 de noviembre de 2026. Esta página describe el código de la rama, no acredita un despliegue ni una prueba integral. Las referencias técnicas al final permiten verificar cada etapa; los documentos de diseño anteriores son antecedentes, no evidencia de implementación.

## Preparación y revisión

1. El docente prepara sus criterios y ejemplos con la skill del docente y su propia IA, que produce un paquete JSON. La guía incluida en el paquete indica preguntas paso a paso, casos ficticios y un archivo para validar y cargar; no se verificó su ejecución completa en una IA externa.
2. El servicio recibe el paquete, lee y valida su estructura, rúbrica y casos; los errores deben corregirse antes de confirmarlo. El docente revisa y puede editar el borrador y sus casos antes de iniciar la calibración. El copiloto de calibración permite iniciar o retomar una sesión, conversar y aplicar propuestas al borrador; su integración completa de interfaz no está verificada en este repositorio.
3. La corrida usa los ejemplos calificados por el docente para comparar el resultado del equipo con las notas de referencia. La calibración certifica un equipo (A, B y árbitro) que la administración asigna; las keys del docente hoy solo sirven para el modelo A; la elección de los tres roles con keys del docente es un requisito pendiente de diseño.

## Equipo, veredicto y activación

El equipo consta de dos evaluadores y un árbitro: A y B evalúan el caso; ante diferencias, el árbitro puede elegir una lectura citando una regla o declarar una duda. Si B no responde, el equipo deja el resultado en duda. En la configuración prevista para OpenCode Go, A es `deepseek-v4.1-flash`, B `gpt-6-luna` y el árbitro `qwen3.8-flash`; B y árbitro tienen esos valores por defecto configurables, mientras la asignación efectiva de A depende de la configuración operativa. No se verificaron las credenciales ni los valores efectivos del despliegue.

El modo predeterminado de `LLM_CALIBRATION_VERDICT_MODE` es `points`: compara las notas finales ponderadas y los puntajes por dimensión con los del docente y aplica límites al error promedio, al mayor error final por caso y al mayor error individual. No exige forzar variación en las notas. También existe un modo por niveles configurable; no debe confundirse con el predeterminado.

Una corrida aprobada puede activarse conforme a sus comprobaciones de activación. Al activarla se fijan en el curso los despliegues certificados por esa corrida; el flujo de evaluación obtiene los certificados de la calibración para las llamadas del equipo. Una asignación que ya espera calibración se preserva y no se pisa automáticamente. La asignación global es el valor inicial para cursos sin calibrar; no es un reemplazo silencioso del equipo certificado al corregir.

Si el docente corrige notas de referencia, se crea una corrida derivada. Esta conserva las pautas, el conjunto de reglas y la guía congelados de la corrida anterior y permite reevaluar los casos pertinentes.

## Intentos, dudas y memoria

En intentos reales el equipo evalúa con la calibración vigente. Una duda se retiene para resolución docente; las reglas docentes aprobadas pueden formar la memoria del curso, versionada y asociada a calibraciones. La migración V319 define ese almacenamiento y el adaptador de lectura recupera las reglas asociadas. Hoy la propuesta de reglas parte de casos resueltos por el docente; la alimentación desde la calibración está planificada y no implementada.

## Trabajo planificado

El puntaje fino dentro del nivel, entregar al árbitro el mismo contexto que a A y B, un anexo de casos calificados, alimentar la memoria desde la calibración y el recorrido completo «6 quinquies» están en curso y no deben presentarse como implementados. Fuentes: `PLAN-EVALUADOR-PUNTAJE-FINO-2026-11-20.md` y `PLAN-HALLAZGOS-2026-11-20.md`, en `Compartido-Mac/analisis-calibracion`.

## Evidencia en el código

- Paquete y revisión: `teacher-package/SKILL.md`, `CourseCalibrationBundleController.validate` y `create`, `RubricBundleValidator`, `CalibrationBundleDraftService.validate` y `create`, `CalibrationDraftReviewService.saveRubric` y `saveCase`; copiloto: `CopilotSessionService.createOrResume`, `submitTurn` y `patchDraft`.
- Ejecución: `RealCalibrationExecutor` y `CalibrationTeamEvaluator.resolve`, `arbitrate` y `unavailableB`; `EvaluationArbiter.decide`.
- Decisión: `application.yml` (`llm.calibration.verdict.mode`), `CalibrationMetrics.assessDynamic` y `verdict`.
- Activación y uso: `CalibrationActivationService`, `CourseEvaluatorCalibrationService.pinCertifiedTeam` y `EvaluationTeamFlow.certifiedDeployments`.
- Derivación: `CalibrationScoreCorrectionService.derive` y `CalibrationScoreCorrectionRepository.inheritFrozenInputs`.
- Dudas y memoria: `EvaluationDoubtReleaseService`, `TeacherRuleService.propose`, `TeacherMemoryReadAdapter` y `V314__teacher_evaluator_rules.sql`.

Para configuración efectiva, estado de pruebas y despliegue, consultar [estado y pendientes](../../estado-y-pendientes.md). Los contratos publicados siguen siendo la fuente para integración; esta página no los modifica.
