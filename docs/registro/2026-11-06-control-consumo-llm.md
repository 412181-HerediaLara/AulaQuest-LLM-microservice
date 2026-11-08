# Control del consumo de IA y regresiones del backend

## Origen

La auditoría partió del backend desplegado en la imagen `develop-72ca649`. Las consultas al despliegue activo fueron de solo lectura. Los pedidos que podían persistir datos se ejecutaron en una instancia aislada con modelos y dependencias simulados. La rama de corrección parte de `develop` en `8a8680c7e`.

Las cifras de la auditoría son una observación de una ventana de siete días. No son una medición de facturación del proveedor.

| Observación | Evidencia |
|---|---|
| Cambio de límite sin efecto | La API guardó `max_calls=1`, pero el presupuesto operativo del tutor seguía mostrando 5.000. Un pedido nuevo llegó al modelo pese al límite guardado. Reiniciar la instancia mantuvo la discrepancia. |
| Consumo sin organización | 29 registros del generador tenían cohorte y carecían de organización. Su costo registrado sumaba USD 0,10075670. La cohorte todavía no tenía dueño en el registro de LLM. |
| Permiso vencido durante una caída | Una cohorte previamente habilitada siguió despachando pedidos cuando venció la caché y Cursos devolvió 503. Con una respuesta negativa confirmada, dejó de llamar al modelo. |
| Scope del tutor | El starter devolvió 403 a un servicio sin el scope requerido antes de llegar a la autorización específica. El contrato del tutor indica 401 para ese caso. |
| Calibración en el laboratorio | El profesor miembro encoló la corrida y pudo consultar su resultado. La corrida terminó con `CALIBRATION_EXECUTION_FAILED` y los logs registraron `SERVICE_UNAVAILABLE`. El entorno de auditoría carecía del simulador de PAR-14. |

## Decisiones de la corrección

### Presupuesto

El puerto de presupuesto lee una única política vigente por función. La consulta se usa en la admisión del tutor y en su informe operativo. Mantener la política junto al repositorio versionado evita reconstruir una versión distinta en el controlador HTTP.

El contador de llamadas en curso del tutor protege el último lugar de la instancia. Se libera al salir del camino que adquiere el permiso. La cuota agregada de calibración conserva su mecanismo transaccional de reserva.

El presupuesto operativo usa los tokens y el costo registrados. El costo de una llamada puede conocerse recién después de su respuesta. La liquidación financiera y la coordinación del límite entre réplicas requieren sus mecanismos específicos.

### Atribución

La lectura de una llamada histórica usa su organización persistida. Si falta, el reporte consulta el dueño confirmado de la cohorte. Un curso sin dueño conocido sigue excluido. La organización de una fila ya atribuida no cambia por el resultado de esa consulta.

Esta medida recupera las filas cuando llega la confirmación de propiedad. Para la cohorte detectada en la auditoría todavía se necesita una confirmación de Cursos. La rama no incluye un backfill ni un cambio de esquema.

### Permisos de IA

Después de una renovación fallida, una respuesta positiva vencida deja de habilitar gasto. Se conserva el backoff para evitar que todos los pedidos vuelvan a consultar inmediatamente. La recuperación consulta el estado antes de reanudar. Un pedido repetido con una clave ya completada puede recibir la respuesta almacenada sin volver a invocar un modelo.

El tutor de interacciones es una ruta exclusiva de servicio. Su guardia M2M valida identidad, scope y alumno delegado. Se corrigió su clasificación en la matriz de rutas humanas y se agregó una prueba con la cadena completa de filtros para el scope incorrecto.

### Calibración

Se valida la existencia de casos y se leen los umbrales efectivos antes de reservar cuota. Los umbrales quedan fijos para la corrida. Si falla Backoffice, el diagnóstico identifica PAR-14, lo que permite revisar la configuración antes de reintentar.

El ejecutor registra como evidencia cada respuesta recibida antes de parsearla. Si un caso posterior falla, concilia las respuestas y tokens ya observados. Si el proveedor no devolvió ninguna respuesta, libera la reserva. El costo de esa conciliación sigue la estimación por caso del presupuesto de calibración. Un timeout sin evidencia de uso queda sujeto a las reglas de contabilización del gateway.

## Pruebas vinculadas

| Prueba | Qué protege |
|---|---|
| `GatewayTutorBudgetPolicyTest` | Cambio de límite con consumo previo, recuperación tras aumentar el límite, último lugar concurrente, restauración de tokens y costo. |
| `GatewayBudgetConcurrencyIT` | Versionado por HTTP y aplicación del límite en el presupuesto operativo del tutor. Las pruebas de reservas de calibración se mantienen. |
| `GatewayCourseAiEnabledClientTest` | Caché válida, renovación fallida, backoff y recuperación tras deshabilitar la IA. |
| `AiConsumptionPlatformRowsIT` | Recuperación de filas históricas, aislamiento entre organizaciones y exclusión de curso sin dueño. |
| `TutorIdempotencyIT` | El scope incorrecto devuelve 401 sin reservar la clave de la operación. |
| `PersonRoutePermissionsTest` | La ruta del tutor permanece clasificada como exclusivamente de servicio. |
| `RealCalibrationExecutorTest` | PAR-14 faltante se detecta antes del consumo. Una falla después del primer caso conserva el uso probado. |

La [guía de verificación](../06-operacion-calidad-y-pruebas/07-verificacion-consumo-llm.md) describe la reproducción con roles, la conciliación de reportes y la configuración que necesita una corrida de calibración completa.
