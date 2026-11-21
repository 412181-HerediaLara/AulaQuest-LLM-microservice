# Cuaderno: sección "Cuaderno" del docente por curso

Fecha: 2026-11-20. Cambio de contrato (`llm-service.openapi.yaml` 4.113.0, aditivo, junto con la configuración de la organización). Migración V303 (aprobada por Lucas el 2026-11-20), después de V302.

- **Brecha.** El docente solo fijaba topes de archivos y el límite de preguntas con su período (V293). No podía elegir el día ni la hora del reinicio, apagar el cuaderno o la key del alumno en su curso, ni fijar un precio por pregunta.
- **Regla de la key** (decisión de Lucas al unir las ramas del ADMIN y del docente):
  - Con la key de la institución rige todo lo que fija el ADMIN (V302) y el docente no cambia nada: `GET` informa `editable: false` y todo `PUT` responde 422 con `field=answers_with`. Lo que el curso haya guardado con su key se conserva pero no rige.
  - Con la key del docente (`AgentChatPolicy.personalFirst`, uso `agent`), el docente fija lo que quiera partiendo de lo del ADMIN (un `NULL` toma lo de la organización, también el precio), sin más techo que el de subida (`llm.agent.notebook.upload-limit-bytes`, 25 MB como el multipart). `ceilings` queda como referencia.
- **Decisión de datos.** `notebook_course_settings` suma columnas nullables con los mismos nombres que `notebook_platform_settings` (V302): `reset_day`, `reset_hour`, `reset_minute`, `notebook_enabled`, `student_key_enabled` y `price_credits`. La API usa esos mismos nombres en los dos endpoints.
- **Interruptores.** Con su key, el curso puede apagar el cuaderno (`NotebookAccess`) y la key del alumno (`DefaultNotebookStudentKeySwitch`), nunca prender lo que el ADMIN apagó (`student_key_enabled: true` es 422).
- **Reinicio.** Un solo tipo, `NotebookResetTime` (el de la organización): día de la semana (ISO), día del mes (1..28 o 0 = último) y hora y minutos de Córdoba. La fila del consumo guarda la fecha en que empezó la ventana, así que cambiar el período, el día o la hora empieza una ventana nueva.
- **Institución.** El curso lee lo del ADMIN por `NotebookInstitutionPolicyPort.forCourse`, que implementa `JdbcNotebookInstitutionSettings` (V302; sin fila, `llm.agent.notebook.*`).
- **Cobro.** `NotebookQuestionPricing.priceFor(curso)` devuelve el precio que rige y quién lo fija. El débito fijo en el ledger queda para un PR aparte: hoy se cobra por costo real.
- **Pruebas.** `NotebookCourseSettingsServiceTest`, `NotebookQuestionPricingTest`, `NotebookCourseSettingsControllerTest`, `NotebookAccessCourseTest`, `NotebookInteractionAllowanceTest`, `OpenApiContractTest`. IT: `NotebookCourseSettingsIT` (con la key del docente); `GatewayEconomicUpgradeIT` y `ByokMigrationUpgradeIT` suman 302 y 303.
