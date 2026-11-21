# Cuaderno: tope de links y notas configurable

Fecha: 2026-11-21. Cambio de contrato (`llm-service.openapi.yaml` 4.115.0, aditivo). Migración V305 (aprobada por Lucas el 2026-11-21).

- **Brecha.** El alumno tiene dos topes separados (desde la 4.107.0): archivos contra lo que fija el curso, y links, videos y notas contra un valor fijo del servicio (`llm.agent.notebook.max-own-sources`, 10). Ni el ADMIN ni el docente podían cambiar el segundo.
- **Regla vigente.** El tope de links y notas se configura igual que la cantidad de archivos:
  - El ADMIN lo fija para la organización (`files.max_links_and_notes`) con un techo para los docentes (`teacher_limits.max_links_and_notes`), debajo del técnico (500).
  - Con la key del docente, el curso fija el suyo (`max_links_and_notes`, null = la organización), sin más techo. Con la key de la institución rige el del ADMIN.
  - Sin fila del ADMIN rige el del servicio: default `max-own-sources` y techo el de archivos (`max-files-ceiling`), nunca debajo del default.
  - `NotebookFileGate` aplica el tope del curso al sumar un link, un video o una nota; los archivos siguen contando aparte.
- **Decisión de datos.** `NotebookFileLimits` suma `maxLinksAndNotes` (default, override del docente y techo del ADMIN). V305: `notebook_platform_settings.max_links_and_notes` y `ceiling_links_and_notes` (`NOT NULL DEFAULT 10`, así una organización ya guardada sigue en 10) y `notebook_course_settings.max_links_and_notes` (nullable).
- **Qué ve el alumno.** `GET /courses/{courseId}/agent/notebook` informa en `limits.max_links_and_notes` el tope del curso. Bajarlo no borra nada: lo que ya tenía queda y solo se rechazan altas nuevas.
- **Pruebas.** `NotebookFileLimitsTest`, `NotebookInstitutionSettingsControllerTest`, `NotebookCourseSettingsControllerTest`, `NotebookSourceServiceTest`, `NotebookNoteServiceTest`, `NotebookControllerTest`, `OpenApiContractTest`. IT: `NotebookInstitutionSettingsIT`, `NotebookCourseSettingsIT`; `GatewayEconomicUpgradeIT`, `ByokMigrationUpgradeIT` y `CreditMarketChannelIT` suman 305.
