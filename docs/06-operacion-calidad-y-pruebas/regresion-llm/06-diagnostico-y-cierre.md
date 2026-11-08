# Diagnóstico y cierre de una regresión

Esta guía parte de una falla observada y ayuda a seleccionar la próxima
prueba. Su objetivo es identificar la primera diferencia reproducible
sin modificar configuraciones compartidas ni mezclar resultados de commits.

## Reproducir el caso mínimo

1. Identificar el endpoint, evento o worker.
2. Registrar el commit desplegado o compilado.
3. Anotar la identidad, organización y recurso de prueba.
4. Obtener una respuesta positiva de referencia.
5. Cambiar solo una entrada o dependencia.
6. Registrar el primer punto donde cambia el comportamiento.
7. Repetir con una operación nueva si se esperaba un despacho nuevo.
8. Comparar evidencia antes y después.
9. Elegir la capa más pequeña que puede reproducir la falla.
10. Agregar la regresión automatizada junto con la corrección.

Si el primer pedido ya falla, no usar el resultado de un borde para
explicar la causa. Por ejemplo, no concluir que un texto largo es inválido
si el mensaje corto tampoco tiene un scope autorizado.

## Árbol de diagnóstico

| Señal | Primera pregunta | Prueba siguiente |
|---|---|---|
| 400 o 422 | ¿El cuerpo y los campos requeridos se deserializaron? | Repetir con la entrada mínima válida |
| 401 | ¿La identidad y el scope corresponden a la ruta? | Mismo cuerpo con la identidad técnica autorizada |
| 403 | ¿El actor tiene el permiso y el alcance correctos? | Comparar actor miembro y actor ajeno |
| 404 | ¿El recurso existe para el actor correcto? | Consultar con el dueño sintético |
| 409 | ¿Es conflicto de idempotencia, estado o cuota? | Leer el código estable y la operación original |
| 2xx con contingencia | ¿El contrato incluye estado pendiente o degradado? | Comparar decisión y registro de despacho |
| 5xx | ¿Falló una dependencia, el servicio o la configuración? | Sustituir solo la dependencia con un simulador |
| Sin salida Kafka | ¿El evento se aceptó y avanzó al worker? | Inspeccionar correlación y estado de cola |
| Costo inesperado | ¿Hubo despacho físico o solo un rechazo auditado? | Conciliar evidencia, política y período |

Un error de autorización no se corrige con reintentos de la misma
credencial. Un error de idempotencia no se corrige creando claves
indiscriminadamente. Primero identificar el efecto de la operación
original.

## Separar fallas técnicas y resultados de negocio

### Dependencia no disponible

Evidencia suficiente:

- Se verificó el caso válido con la misma identidad y el mismo cuerpo.
- La dependencia simulada devolvió un fallo identificable.
- El servicio informó el código de contingencia o de dependencia.
- Se comprobó si hubo despacho, reserva o salida de evento.
- Se comprobó la recuperación con una nueva operación permitida.

Una respuesta 503 no prueba por sí sola que la dependencia dejó de
funcionar. Puede ser generada en otro tramo de la cadena. Usar el
simulador y la correlación para aislar el punto.

### Respuesta de proveedor inválida

Evidencia suficiente:

- Se observó un intento al proveedor de laboratorio.
- El servidor devolvió una respuesta con la forma inválida prevista.
- El parser la rechazó sin corregir silenciosamente la evidencia.
- El resultado público no expuso el cuerpo crudo.
- Se conservó el consumo informado cuando la regla del flujo lo requiere.
- Una respuesta válida posterior volvió a ser interpretable.

Un documento malformado es distinto de una evaluación con puntaje bajo.
No promover ni excluir un modelo por una causa que corresponde a
Cursos, Backoffice, una credencial o un límite temporal.

### Presupuesto agotado

Evidencia suficiente:

- Se conoce la política efectiva de la organización y la función.
- Se conoce el día UTC y el consumo anterior.
- Se identifican los permisos en curso cuando afectan la admisión.
- El pedido bloqueado no aumenta las invocaciones físicas.
- Otra organización conserva su propia capacidad.
- Una política actualizada produce el comportamiento esperado sin borrar
  el uso previo.

Una alerta de uso ayuda a investigar, pero la comprobación de admisión
se hace con el estado operativo y el resultado de una solicitud nueva.
La alerta puede usar límites de configuración distintos de una política
persistida.

### Resultado pendiente

Evidencia suficiente:

- La salida conserva el estado pendiente y el diagnóstico público.
- No se presenta como una nota o decisión definitiva.
- Se puede rastrear la operación en el flujo que la resolverá.
- Se documenta qué condición debe cambiar para reintentar.
- La recuperación no duplica el efecto lógico.

## Correlación de punta a punta

| Punto | Dato de correlación | Dato que evitar |
|---|---|---|
| Pedido HTTP | ID de solicitud y traza de prueba | Authorization y token del Gateway |
| Encolado | ID de operación y recurso sintético | Cuerpo completo del usuario |
| Worker | ID de corrida o intento | Configuración secreta del proveedor |
| Gateway de IA | Función y destino permitido | Prompt completo y clave de proveedor |
| Resultado | Código público, estado y latencia | Respuesta cruda que incluye una solución |
| Auditoría | Delta, fecha y organización autorizada | Filas privadas de otros actores |

No usar el mismo identificador de solicitud para todos los pasos de un
experimento. Mantener una relación explícita entre la operación lógica
y los intentos físicos. Una reentrega Kafka puede compartir el evento
y tener otra observación de procesamiento.

## Incidencias de la validación local

### Docker no responde

Comprobar la disponibilidad del motor y que el proceso de prueba tiene
acceso a él. Después, comprobar si el problema ocurre al descargar la
imagen, iniciar el contenedor o esperar que el servicio esté listo.
Guardar la fase que falló.

Las pruebas de migración y persistencia requieren un PostgreSQL
descartable. No sustituirlo por la base compartida para terminar la
ejecución. Si el motor no está disponible, el estado de esas pruebas
queda bloqueado.

### Maven seleccionó otra versión de Java

Confirmar la versión en la salida de Maven y en el comando que inició
la suite. Compilar el código de Java 21 con otro JDK puede fallar antes
de evaluar un solo caso.

Una compilación limpia es útil para detectar clases antiguas en
`target`. Antes de limpiarlo, conservar los reportes necesarios de
la ejecución anterior.

### Falla el control de estilo o calidad

1. Leer el archivo y la regla exacta del reporte.
2. Distinguir código nuevo de código incorporado desde la base.
3. Corregir la causa sin cambiar las reglas ni las exclusiones.
4. Repetir el control focalizado.
5. Confirmar el resultado de la suite completa sobre el código final.

Un test verde no compensa un error de Checkstyle o PMD. A la inversa,
aprobar esos controles no demuestra que la regla de negocio funciona.

### No aparece el informe de cobertura

Revisar que las pruebas corrieron con el agente de cobertura y que el
objetivo de reporte terminó. Si se generó un informe por módulo, indicar
qué módulo se cita. Separar líneas, ramas e instrucciones: sus
porcentajes no representan la misma población.

No completar el checklist del umbral con la cobertura de una clase
aislada. El control se comprueba con las reglas y el reporte global
que utiliza el proyecto.

### Javadoc no encuentra una clase de otro módulo

Comprobar qué artefacto está instalado en el repositorio local.
Si es anterior al código fuente de la rama, preparar la dependencia
hermana con el mismo commit y reintentar. Mantener el resultado de
la primera ejecución en el diagnóstico cuando explica la diferencia.

Registrar si la generación tuvo advertencias. Un `BUILD SUCCESS`
con advertencias sigue siendo una generación completa si el índice
HTML está disponible y no hubo errores.

## Estado de Git y GitHub Desktop

| Estado | Significado |
|---|---|
| No local changes | No hay cambios sin guardar en commits |
| History muestra el commit | El commit existe en la copia seleccionada |
| Publish branch | Desktop no está reconociendo una rama remota vinculada para esa copia |
| Push origin | La rama local contiene commits que todavía se pueden publicar |
| PR muestra otro SHA | La PR compara otro commit que el inspeccionado localmente |
| Can't automatically merge | Hay conflictos con la base actual de la PR |

Para comprobar si la rama publicada tiene el mismo commit, comparar:

~~~bash
git rev-parse HEAD
git branch -vv
git ls-remote origin refs/heads/fix/llm-consumption-hardening
~~~

Si el SHA local y remoto son iguales, no hay un commit pendiente de
publicar. Si la copia sigue mostrando `Publish branch`, revisar si
sigue a la rama remota y si la configuración de fetch la incluye.

No publicar otra rama para intentar corregir una visualización.
Verificar primero la ruta de la copia abierta. Dos clones del mismo
repositorio pueden tener ramas locales y configuraciones de
seguimiento diferentes.

## Integrar una nueva base

1. Confirmar que la rama de trabajo está limpia.
2. Actualizar las referencias remotas.
3. Leer los cambios de la base que afectan las mismas funciones.
4. Integrar conservando las reglas nuevas de aislamiento.
5. Resolver cada conflicto en código y pruebas.
6. Verificar que no quedaron marcadores.
7. Revisar la diferencia contra la base integrada.
8. Compilar y correr las regresiones focalizadas.
9. Ejecutar la validación completa.
10. Registrar el nuevo SHA y el resultado.

Resolver un conflicto eligiendo todos los cambios de una sola rama
puede descartar una corrección o una regla de seguridad. Para presupuesto,
por ejemplo, el resultado debe aplicar tanto las políticas vigentes
como la separación de contadores por organización.

## Cierre del caso

La evidencia de cierre debe responder:

- Qué condición hacía fallar el caso.
- Qué cambió en la decisión o el dato.
- Qué prueba falla sin la corrección.
- Qué prueba comprueba el camino exitoso.
- Qué código y base se probaron.
- Qué otros flujos se verificaron.
- Qué advertencias, omisiones o límites quedan.
- Qué commit se puede revisar en la PR.

Si falta una prueba de entorno real, registrarla como pendiente.
No sustituirla con una demostración de MockMvc ni con un resultado
anterior que se obtuvo antes de integrar la base nueva.
