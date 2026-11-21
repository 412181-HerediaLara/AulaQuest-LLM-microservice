# Cuaderno: reinicio mensual del 1 al 31

Fecha: 2026-11-21. Cambio de contrato (`llm-service.openapi.yaml` 4.115.0, aditivo: amplía un rango). Migración V306 (aprobada por Lucas el 2026-11-21).

- **Decisión anterior.** El día del reinicio mensual iba del 1 al 28 (los días que existen en todos los meses) o 0 = último día. No se podía elegir el 29, el 30 ni el 31, y la pantalla lo mostraba como "Día N", que se leía raro.
- **Regla vigente.** El ADMIN y el docente eligen del 1 al 31. En un mes más corto un 29, 30 o 31 cae en su último día (el 31 cae el 30 de abril y el 28 o 29 de febrero). El 0 sigue siendo el último día de cada mes.
- **Implementación.** `NotebookResetTime.MAX_MONTH_DAY` pasa a 31 y el día del mes se ajusta con `min(día, largo del mes)`; las validaciones de las dos rutas usan la misma constante. V306 solo amplía los CHECK de V303 y V304: ninguna fila cambia.
- **Pruebas.** `NotebookResetTimeTest` (31 en abril, mayo y febrero), `NotebookCourseSettingsServiceTest`, `FlywayV303NotebookPlatformSettingsTest` (31 entra, 32 no), `OpenApiContractTest`; `GatewayEconomicUpgradeIT`, `ByokMigrationUpgradeIT` y `CreditMarketChannelIT` suman 306.
