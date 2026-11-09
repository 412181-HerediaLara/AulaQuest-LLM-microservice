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

## Cierre de verificación del 8 de noviembre de 2026

La rama `fix/llm-consumption-hardening` incorpora `origin/develop` en
`04a94f8b0` mediante el merge `596608bba`. El código validado está en
`1e2385bd7`. El conflicto del reporte conserva el aislamiento introducido en
develop: las llamadas sin curso requieren organización explícita y las filas
históricas con curso solo se recuperan para el dueño confirmado.

La integración también actualizó el auxiliar de inserción de la prueba histórica
para enviar la organización, y el permiso del gateway usa `try (permit)` para
liberarse tanto al responder como al fallar, sin omitir las reglas de calidad.

| Control | Resultado |
|---|---|
| `git diff --check` | Sin errores. |
| `mvn -o -B clean compile` | BUILD SUCCESS en los 11 módulos, desde una copia limpia del mismo commit. |
| `mvn -o -B verify jacoco:report` | BUILD SUCCESS en los 11 módulos; duración 57 min 11 s. |
| Pruebas unitarias de todos los módulos | 10.588 registradas, cero fallos y errores; 18 omitidas. |
| Pruebas de integración de todos los módulos | 2.156 registradas, cero fallos y errores; 31 omitidas. |
| Checkstyle y PMD | Aprobados sin modificar reglas ni exclusiones. |
| JaCoCo de `app` | Líneas 96,11 %, instrucciones 96,46 %, ramas 86,06 %; controles configurados aprobados. |

Entre los escenarios modificados pasaron `GatewayTutorBudgetPolicyTest` (5),
`RealCalibrationExecutorTest` (33), `AiConsumptionPlatformRowsIT` (4),
`GatewayBudgetConcurrencyIT` (12) y `TutorIdempotencyIT` (3). El tutor también
pasó los 22 escenarios de `TutorEconomicBudgetIT`. Estos resultados verifican
el backend local con dependencias de laboratorio; no equivalen a una nueva
validación del frontend ni de todos los proveedores reales del despliegue.

Los archivos generados por Maven permanecen fuera del historial del repositorio.
Los commits se copiaron a la rama local de GitHub Desktop. La publicación remota
queda a cargo de una persona según `AGENTS.md`, sección 3.6. Que la pestaña
Changes esté vacía significa que los cambios ya están guardados en commits;
se consultan desde History en esta rama.

## Ampliación de regresión e integración por organización

La segunda ronda integra `develop` en `66dbb3a03`. La base separó
presupuestos, credenciales y contadores por organización. La corrección
del tutor conserva esa separación al consultar políticas vigentes,
restaurar tokens y proteger el último permiso de la instancia.

El permiso local captura el estado de la organización y del período
en que se admitió. Cerrar un permiso antiguo o cerrarlo dos veces no
libera una llamada distinta. Un error al consultar la política no se
registra como agotamiento de presupuesto.

En la reconstrucción SQL se suman los componentes de tokens por
separado. Un componente ausente no descarta el otro y la suma se
amplía antes de agregar valores enteros grandes. Se mantienen las
exclusiones de credenciales personales y proveedores locales.

La revisión de entradas de modelos encontró dos bordes adicionales:
las propiedades JSON repetidas podían ocultar evidencia previa y el
formato antiguo de calibración podía convertir un entero demasiado
grande en un puntaje dentro del rango. Se validan las claves antes de
interpretar resultados y se comprueba la capacidad del entero antes
de convertirlo.

| Área | Cobertura incorporada |
|---|---|
| Tutor web | Longitudes desde uno hasta cien mil en transporte local, Unicode, tipos, documentos, riesgo, campos sensibles y normalización de idioma. |
| Tutor operativo | Política por organización, tokens, costo, permisos cruzados, cierre repetido, recuperación del circuito y medianoche UTC. |
| Cursos | Fronteras de vigencia, precedencia de fallas y diferencia entre habilitar IA y permitir calibración. |
| Calibración | Respuestas inválidas antes o después de otra respuesta, conciliación parcial, diagnóstico original y rechazo de enteros ambiguos. |
| Evaluador | Tipos y rango de puntajes, perfil exacto, dimensiones, propiedades repetidas y formato de la respuesta. |
| Moderación | Bordes de candidato y contexto, scope, contingencias y respuestas ambiguas del proveedor sobre HTTP local. |
| Persistencia | Políticas y reconstrucción de uso por organización, coherencia de reportes y fronteras UTC. |

El [paquete de regresión operativa](../06-operacion-calidad-y-pruebas/regresion-llm/README.md)
describe la preparación de los fixtures, los procedimientos por rol y
qué evidencia corresponde a cada capa. Los recorridos manuales que
requieren un Gateway, Cursos y Backoffice reales se documentan como
procedimientos reproducibles, no como resultados ya ejecutados.

### Resultado de la ampliación

Se validó el árbol de código de `d607df92a` con `develop` en
`66dbb3a03`. El merge de integración es `f3a50b690`. El diff
de esa versión contiene 5.063 líneas agregadas en 47 archivos, sin
contar los cambios incorporados desde la base.

| Control | Resultado |
|---|---|
| `git diff --check origin/develop...HEAD` | Sin errores. |
| `mvn -o -B clean compile` | BUILD SUCCESS en los 11 módulos. |
| `mvn -o -B verify jacoco:report javadoc:javadoc` | BUILD SUCCESS en los 11 módulos; 54 min 5 s. |
| Unitarias | 11.002 registradas, cero fallos y errores; 18 omitidas. |
| Integración | 2.186 registradas, cero fallos y errores; 31 omitidas. |
| Casos de las 12 clases agregadas en la rama | 330 aprobados, incluidos 13 con PostgreSQL. |
| Checkstyle y PMD | Aprobados con las reglas versionadas. |
| JaCoCo de `app` | Líneas 96,17 %, instrucciones 96,53 %, ramas 86,21 %; umbrales configurados aprobados. |
| Javadoc | HTML generado, con advertencias de documentación y sin errores. |

El control remoto de la base se repitió al final de la suite. El
commit de `develop` coincidió con el integrado. La validación se
realizó localmente con Java 21, Docker y dependencias de laboratorio.
La publicación de los commits de la ampliación queda a cargo de la
persona que mantiene la PR #451.
