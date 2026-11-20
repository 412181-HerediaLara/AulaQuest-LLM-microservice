# ADR-036 — Equipo evaluador certificado sin elección del docente

Estado: decisión de producto aprobada; implementación parcial, con desvíos pendientes.
Fecha: 2026-11-19/20.
Relacionados: [ADR-018](../02-decisiones-y-pendientes.md#adr-018--selección-de-modelo-por-curso-sujeta-a-doble-calibración), [recorrido vigente](../../03-capacidades-de-ia/golden-set-y-calibracion/00-recorrido-vigente.md).

## Contexto

La decisión anterior permitía al docente elegir un modelo para el curso. El dueño del producto decidió que, por ahora, la plataforma administre el equipo y que la calibración certifique lo que realmente corrige, preservando la doble calibración de plataforma y curso.

## Decisión

1. El docente no elige modelos para calibrar ni para evaluar. La plataforma o administración asigna un equipo de evaluador A, evaluador B y árbitro.
2. El equipo previsto hoy es A `deepseek-v4.1-flash`, B `gpt-6-luna` y árbitro `qwen3.8-flash`, mediante la credencial OpenCode Go de la organización. Son una decisión de configuración, no evidencia de las credenciales ni de la configuración efectiva de un entorno.
3. La calibración certifica los integrantes utilizados; al activar la calibración, se fijan para corregir los intentos correspondientes, sin sustituirlos por la asignación global. La doble calibración de ADR-018 se conserva.
4. Esta ADR reemplaza parcialmente ADR-018 en cuanto a la elección docente por curso. Su texto original se conserva como antecedente.

## Estado de la implementación

La decisión aún no está completamente implementada. Referencias al código de `~/wt/es-docs` y al front de `~/wt/es-front`, inspeccionados el 20/11/2026:

- **Desvío: elección docente existente.** En el front, `src/app/features/course-calibration/pages/launch-calibration-page/launch-calibration-page.component.html:97` presenta un selector y en `launch-calibration-page.component.ts:284` se envía el modelo elegido al iniciar. En el back, `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CalibrationRunController.java:193` acepta un candidato elegido; la rama de financiación personal usa `personalDeploymentId` en la línea 186. El aviso `src/app/features/course-calibration/ui/evaluator-change-notice/evaluator-change-notice.component.html:39` también ofrece cambiar al modelo propuesto. Estas rutas y pantallas requieren alineación con la decisión; no se modificaron aquí.
- `CalibrationWorkflowService.activate` llama a `CourseEvaluatorCalibrationService.pinCertifiedTeam` (línea 85); este último fija los integrantes certificados (línea 80), pero `pin` preserva asignaciones pendientes (línea 92). Por eso no debe describirse la fijación de todas las asignaciones como incondicional.
- `TeamScoring` pasa los destinos certificados a `EvaluationTeamRunner` (línea 94), que los utiliza en las invocaciones de A, B y árbitro (`EvaluationTeamRunner.java:192`, `:218`, `:340`). La cobertura de todos los recorridos y de corridas históricas sin equipo certificado no está verificada.
- La configuración efectiva de A y la credencial de la organización no están verificadas. Tampoco se verificó el recorrido completo en ejecución ni el despliegue.

## Consecuencias

La administración debe mantener disponible y calibrado el equipo; los cambios de modelo requieren una nueva certificación. Queda pendiente corregir los desvíos de selección y verificar de extremo a extremo la aplicación de los destinos certificados, sin alterar resultados históricos.
