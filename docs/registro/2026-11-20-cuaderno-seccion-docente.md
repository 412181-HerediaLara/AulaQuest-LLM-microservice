# Cuaderno: sección "Cuaderno" del docente por curso

Fecha: 2026-11-20. Cambio de contrato (`llm-service.openapi.yaml` 4.110.0, aditivo). Migración V302 (aprobada por Lucas el 2026-11-20).

- **Brecha.** El docente solo fijaba topes de archivos y el límite de preguntas con su período (V293). No podía elegir el día ni la hora del reinicio, apagar el cuaderno o la key del alumno en su curso, ni fijar un precio cuando el curso responde con su propia key.
- **Decisión.** `notebook_course_settings` suma columnas nullables (`NULL` sigue a la institución): `reset_day`, `reset_minute_of_day`, `notebook_enabled`, `student_key_enabled` y `question_price_credits`. La API las expone como `reset_day`, `reset_time` (HH:mm de Córdoba) y las demás con su nombre.
- **Regla de la key** (decisión de Lucas):
  - Con la key de la institución, los valores se validan contra sus máximos y lo que rige nunca los pasa: se recorta si quedaron más altos de cuando respondía la key del docente.
  - Con la key del docente (`AgentChatPolicy.personalFirst`, uso `agent`) no hay máximos, salvo el techo de subida (`llm.agent.notebook.upload-limit-bytes`, 25 MB como el multipart). El precio lo elige el docente (`NULL` = 0, no cobra).
  - `GET` informa `answers_with`, `ceilings_apply` y `upload_limit_mb`.
- **Interruptores.** El curso puede apagar el cuaderno (`NotebookAccess`) y la key del alumno (`DefaultNotebookStudentKeySwitch`), nunca prenderlos si la institución no lo permite (`student_key_enabled: true` es 422).
- **Reinicio.** `ResetSchedule` calcula la ventana actual: día de la semana (ISO), día del mes (1..28 o 0 = último) y hora local. La fila del consumo guarda la fecha en que empezó la ventana, así que cambiar el día o la hora empieza una ventana nueva. Sin nada fijado rige lo de antes: lunes, día 1 o cada día, a las 00:00.
- **Institución.** Lo de la institución se lee por el puerto `NotebookInstitutionPolicyPort`. Hasta que el ADMIN lo fije por organización (tabla de la sesión del admin, V301), lo implementa `DefaultNotebookInstitutionPolicy` con `llm.agent.notebook.*` (precio: `llm.agent.notebook.question-price-credits`, 0 por defecto).
- **Cobro.** `NotebookQuestionPricing.priceFor(curso)` devuelve el precio que rige y quién lo fija. El cobro en `AgentChatService` lo integra la sesión del admin.
- **Pruebas.** `ResetScheduleTest`, `NotebookCourseSettingsServiceTest`, `NotebookQuestionPricingTest`, `NotebookCourseSettingsControllerTest`, `NotebookAccessCourseTest`, `NotebookInteractionAllowanceTest`, `OpenApiContractTest`. IT: `NotebookCourseSettingsIT` (ida y vuelta de los extras y el CHECK del día por período); `GatewayEconomicUpgradeIT` y `ByokMigrationUpgradeIT` suman 302.
