# Cuaderno: sección "Cuaderno" del docente por curso

Fecha: 2026-11-20. Cambio de contrato (`llm-service.openapi.yaml` 4.114.0, aditivo, junto con la configuración de la organización). Migración V304 (aprobada por Lucas el 2026-11-20), después de V303.

- **Brecha.** El docente solo fijaba topes de archivos y el límite de preguntas con su período (V293). No podía elegir el día ni la hora del reinicio, ni apagar el cuaderno o la key del alumno en su curso.
- **Regla de la key** (decisión de Lucas al unir las ramas del ADMIN y del docente):
  - Con la key de la institución rige todo lo que fija el ADMIN (V303) y el docente no cambia nada: `GET` informa `editable: false` y todo `PUT` responde 422 con `field=answers_with`. Lo que el curso haya guardado con su key se conserva pero no rige.
  - Con la key del docente (`AgentChatPolicy.personalFirst`, uso `agent`), el docente fija lo que quiera partiendo de lo del ADMIN (un `NULL` toma lo de la organización), sin más techo que el de subida (`llm.agent.notebook.upload-limit-bytes`, 25 MB como el multipart). `ceilings` queda como referencia.
- **Decisión de datos.** `notebook_course_settings` suma columnas nullables con los mismos nombres que `notebook_platform_settings` (V303): `reset_day`, `reset_hour`, `reset_minute`, `notebook_enabled` y `student_key_enabled`. La API usa esos mismos nombres en los dos endpoints.
- **Interruptores.** Con su key, el curso puede apagar el cuaderno (`NotebookAccess`) y la key del alumno (`DefaultNotebookStudentKeySwitch`), nunca prender lo que el ADMIN apagó (`student_key_enabled: true` es 422).
- **Reinicio.** Un solo tipo, `NotebookResetTime` (el de la organización): día de la semana (ISO), día del mes (1..28 o 0 = último) y hora y minutos de Córdoba. La fila del consumo guarda la fecha en que empezó la ventana, así que cambiar el período, el día o la hora empieza una ventana nueva.
- **Institución.** El curso lee lo del ADMIN por `NotebookInstitutionPolicyPort.forCourse`, que implementa `JdbcNotebookInstitutionSettings` (V303; sin fila, `llm.agent.notebook.*`).
- **Sin precio por pregunta** (decisión de Lucas, 2026-11-21). Ni el ADMIN ni el docente fijan créditos del cuaderno: V303 y V304 no tienen `price_credits` y el estado del alumno no suma `credits.price_per_question`. El cuaderno sigue cobrando como antes (costo real y saldo cosmético).
- **Pruebas.** `NotebookCourseSettingsServiceTest`, `NotebookCourseSettingsControllerTest`, `NotebookAccessCourseTest`, `NotebookInteractionAllowanceTest`, `OpenApiContractTest`. IT: `NotebookCourseSettingsIT` (con la key del docente); `GatewayEconomicUpgradeIT` y `ByokMigrationUpgradeIT` suman 303 y 304.
- **Numeración.** Al integrar `develop` (catálogo BYOK, V302 y OpenAPI 4.113.0) las migraciones del cuaderno pasaron a V303 (organización) y V304 (curso), y el contrato a 4.114.0, sin cambiar su SQL (OK de Lucas, 2026-11-21).
