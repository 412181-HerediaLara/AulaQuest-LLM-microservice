# Regresión operativa del backend LLM

Este paquete reúne los escenarios necesarios para revisar cambios del tutor,
evaluador, calibración, moderación y consumo antes de publicar una versión del
servicio. La evidencia distingue lo comprobado por pruebas automatizadas de
lo que requiere un laboratorio con otros servicios.

La fuente del contrato HTTP y Kafka sigue siendo [contracts](../../contracts/).
Las guías de este directorio describen cómo verificar esos contratos y cómo
interpretar los resultados sin convertir una observación de laboratorio en
una promesa nueva de la API.

## Elegir el nivel de verificación

| Nivel | Qué se ejecuta | Qué demuestra | Qué queda por comprobar |
|---|---|---|---|
| Unidad | Dominio y servicios con reloj y dependencias controlados | Invariantes, límites, interpretación de respuestas y liberación de permisos | Configuración de Spring, SQL y autenticación del Gateway |
| Web local | MockMvc con filtros y casos de uso controlados | Deserialización, validaciones, estados HTTP y mapeos de respuesta | Transporte externo, decisiones del modelo y persistencia |
| Adaptador HTTP | Servidor simulado en loopback | Petición efectiva, lectura de JSON, respuesta inválida y error de transporte | Disponibilidad o calidad del proveedor desplegado |
| Integración | Spring Boot, PostgreSQL descartable y Kafka cuando aplica | Persistencia, reservas, idempotencia, aislamiento y eventos | Topología, secretos y datos del entorno real |
| Laboratorio completo | Gateway y dependencias del entorno de prueba | Flujo por rol y confirmación de IA, coherencia entre servicios | Garantía sobre otro despliegue o un proveedor distinto |
| Observación | Consultas de solo lectura y métricas permitidas | Estado de una versión desplegada en un intervalo | Reproducción causal de una falla o permiso para modificar datos |

## Orden recomendado

1. Identificar el commit, el `develop` integrado y la PR.
2. Revisar si la rama contiene cambios de contratos, esquema o configuración.
3. Elegir casos pequeños que reproduzcan el defecto original.
4. Ejecutar la prueba del caso exitoso junto con su borde.
5. Verificar que el rechazo no deje una reserva, una nota o una llamada extra.
6. Ejecutar las pruebas del módulo relacionado.
7. Correr la suite completa y guardar sus resultados.
8. Revisar cobertura, Checkstyle, PMD y Javadoc.
9. Comparar de nuevo la rama con la base remota.
10. Registrar resultados, limitaciones y pruebas omitidas antes de publicar.

Si se integra otro commit de `develop`, conservar el resultado anterior como
evidencia histórica. Volver a ejecutar lo necesario contra el nuevo árbol de
archivos. El estado verde de un commit anterior no describe el merge nuevo.

## Guías por flujo

| Guía | Responsable típico | Pregunta que permite responder |
|---|---|---|
| [Laboratorio y evidencia](01-laboratorio-y-evidencia.md) | Persona que ejecuta QA | ¿Qué versión se probó y cómo se puede repetir? |
| [Tutor](02-tutor.md) | Integración de práctica y LLM | ¿Un pedido inválido, repetido o sin IA evita gastar? |
| [Calibración y evaluación](03-calibracion-y-evaluacion.md) | Profesor, admin y backend | ¿Las respuestas inválidas no publican notas ni resultados indebidos? |
| [Moderación](04-moderacion.md) | Chat y LLM | ¿El sistema distingue una decisión real de una contingencia? |
| [Consumo y organizaciones](05-consumo-y-organizaciones.md) | Admin y backend | ¿El presupuesto y el reporte separan correctamente a cada organización? |
| [Diagnóstico y cierre](06-diagnostico-y-cierre.md) | Revisor de la PR | ¿Qué evidencia falta y cómo identificar el componente responsable? |

## Actores de laboratorio

| Actor | Datos mínimos | Ejercicio autorizado |
|---|---|---|
| Alumno A | Identidad de prueba y pertenencia a la cohorte A | Consultar su evaluación y participar en un intento de práctica |
| Alumno B | Otra identidad con pertenencia a A | Probar que no lee la nota o conversación de A |
| Docente A | Permiso efectivo sobre la cohorte A | Consultar recursos del curso e iniciar la calibración habilitada |
| Docente ajeno | Identidad válida sin membresía en A | Verificar el rechazo de operaciones restringidas |
| Admin A | Permisos administrativos de la organización A | Versionar límites y consultar consumo de A |
| Admin B | Permisos administrativos de la organización B | Comprobar que no recibe consumo ni políticas de A |
| Servicio de práctica | Identidad técnica y scope del tutor | Ejecutar el contrato de interacciones para un alumno válido |
| Servicio de chat | Identidad técnica y scope de moderación | Solicitar una decisión sobre un candidato sintético |
| Consumidor de eventos | Tópicos de laboratorio e identidad técnica | Procesar eventos sintéticos de práctica con correlación |

Crear identidades distintas para probar permisos. Cambiar un rol en la misma
petición puede ocultar errores de membresía o de organización. La organización
de un caso se deriva de la identidad o del recurso validado por el servicio.

## Cobertura de regresión

| Identificador | Comportamiento a proteger | Evidencia mínima |
|---|---|---|
| TUT-HTTP | Texto largo, Unicode y validación de identidad | Cuerpo interpretado y ninguna llamada ante un rechazo |
| TUT-AUTH | Scope, servicio y alumno delegado | Código HTTP y reserva de idempotencia ausente al rechazar |
| TUT-IDEM | Reintento, conflicto de cuerpo y concurrencia | Identidad de la respuesta y cantidad de invocaciones |
| TUT-QUOTA | Presupuesto vigente, último cupo y cambio de día | Estado del presupuesto antes y después del intento |
| TUT-COURSE | Permiso vigente, expiración y recuperación | Consultas a Cursos y llamadas físicas por cohorte |
| CAL-PAR | PAR-14 válido, ausente y recuperación | Reserva, proveedor y código de diagnóstico |
| CAL-SET | Rúbrica y Golden Set completos | Versión de los insumos y casos evaluados |
| CAL-PART | Falla posterior a una respuesta | Llamadas, tokens y estado de reserva conciliado |
| CAL-JSON | Nota ambigua o fuera de rango | Error seguro y ausencia de veredicto válido |
| EVA-JSON | Hash, unidades y tipos exactos | Resultado validado o código de respuesta inválida |
| EVA-EVENT | Duplicados, evidencia ausente y evento inválido | Una salida por operación lógica, con trazas |
| EVA-READ | Nota propia y aislamiento de lectura | Resultado para dueño, rechazo para tercero |
| MOD-HTTP | Longitudes, contexto y scope | Estado HTTP y ausencia de clasificación al rechazar |
| MOD-EVID | Evidencia contradictoria o JSON duplicado | Resultado inválido, sin decisión limpia inventada |
| MOD-PEND | Proveedor caído, cuota y demora | Decisión pendiente y diagnóstico estable |
| CON-ORG | Política y uso por organización | Snapshot de A y B antes y después |
| CON-REST | Reconstrucción de contadores | Totales restaurados equivalentes al registro del período |
| CON-HIST | Fila histórica y dueño confirmado | Visibilidad correcta sin reescribir la fila |

## Definir un resultado esperado

Cada caso debe identificar una acción concreta, el resultado y los efectos
que no deben ocurrir. Un código HTTP exitoso puede contener una contingencia
y no siempre implica que un modelo respondió.

Ejemplo para el último cupo del tutor:

- Preparar una política activa con una llamada disponible en la organización A.
- Mantener la primera respuesta del proveedor abierta con un simulador.
- Enviar otro intento de A y otro de B con claves distintas.
- Comprobar que el segundo de A no despacha.
- Comprobar que B sigue operando bajo su propia política.
- Liberar la primera respuesta y observar el consumo final.
- Guardar las tres correlaciones y el delta del contador.
- Repetir haciendo fallar la primera llamada antes de que exista consumo.
- Confirmar que el permiso local de A queda disponible en ese caso.

Un caso equivalente solo con mocks de controlador no demuestra que la reserva
sea atómica. La prueba del presupuesto debe atravesar el componente que decide
la admisión. La prueba SQL debe consultar una base con las migraciones reales.

## Evidencia negativa

En un rechazo de validación, comprobar ausencia de cambios en el registro de
llamadas y ausencia de la reserva de idempotencia cuando corresponda.
En un rechazo económico, distinguir una evidencia interna del rechazo de un
intento físico. El registro de auditoría puede aumentar sin que el proveedor
reciba nada.

En una falla del proveedor, una respuesta con tokens puede existir aunque el
contenido no cumpla el formato. Conciliar ese uso según la regla del flujo.
La falta de tokens informados no autoriza a inferir un costo no documentado.

En un escenario con otra organización, comprobar ambos lados. Una respuesta
vacía para A no demuestra aislamiento si la operación tampoco funciona para B.
Usar un dato que se puede leer legítimamente desde su organización y que debe
quedar oculto desde la otra.

## Clasificación del resultado

| Estado | Cuándo usarlo |
|---|---|
| Aprobado | Se observaron el resultado y los efectos esperados sobre el commit exacto |
| Fallido | Existe una diferencia reproducible en el resultado, la persistencia o la exposición de datos |
| Omitido | La suite tiene una condición que no ejecutó el caso y quedó registrada |
| Bloqueado | Falta una dependencia, un permiso o una configuración necesaria para ejecutar |
| No aplica | El caso pertenece a otra función o no corresponde a la topología probada |
| Pendiente | El escenario está diseñado y todavía no hay evidencia de ejecución |

No sumar casos omitidos a los que efectivamente corrieron. Un fallo de
preparación de Docker no es evidencia de un defecto de negocio. Si hay
varios resultados para un mismo caso, conservar el último junto con la
explicación de qué cambió desde el intento anterior.

## Criterios para revisar una PR

- La descripción enumera comportamientos visibles y sus límites.
- El diff se mide contra la base de la PR, no contra un commit anterior del repositorio.
- Los archivos de resultados generados por herramientas quedan fuera de Git.
- Las pruebas son deterministas cuando controlan plazos, fallas y concurrencia.
- La suite completa mantiene las reglas de calidad y cobertura.
- El resultado de Javadoc se registra con advertencias si las hubo.
- El reporte aclara si hay conflictos con la base que GitHub usa al comparar.
- El código y la documentación de otros equipos no se duplican en este paquete.
- Las pruebas manuales pendientes se distinguen de las automatizadas aprobadas.
- Los secretos, prompts y datos privados se excluyen de las evidencias compartidas.

## Relación con la guía original

[Verificación del consumo y de los permisos de IA](../07-verificacion-consumo-llm.md)
describe el comportamiento que motivó la corrección. Este paquete la amplía
con procedimientos por rol y evidencia de bordes. Cuando un caso ya está
automatizado, el procedimiento referencia esa prueba para que el lector
pueda reproducirlo sin copiar configuraciones de producción.

El [registro de implementación](../../registro/2026-11-06-control-consumo-llm.md)
conserva la evidencia del primer ciclo. Las nuevas ejecuciones deben anotar
su propia base, fecha y resultado para evitar mezclar versiones.

## Decisiones de alcance

Este paquete se limita a los contratos que el backend LLM consume o expone.
La prueba local de un servicio externo usa una respuesta de laboratorio o un
simulador para comprobar lo que LLM hace con ella. No verifica el código
interno del otro equipo.

Las operaciones sobre datos de práctica, calibración y moderación requieren
fixtures descartables. Para auditar un despliegue, primero se identifica la
versión y se leen métricas o registros permitidos. El laboratorio se usa
para provocar caídas, agotar presupuestos y reenviar eventos.

Las pruebas de texto adversario sirven para comprobar transporte, validación,
clasificación de fallas y control del dato de salida. Para medir calidad
pedagógica o seguridad semántica se necesita un corpus revisado, un modelo
identificado y criterios explícitos de evaluación.
