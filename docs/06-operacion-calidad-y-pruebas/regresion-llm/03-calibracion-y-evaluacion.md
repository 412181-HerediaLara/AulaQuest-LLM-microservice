# Calibración y evaluación: precondiciones, resultados y consumo

La calibración compara notas de referencia con las del evaluador sobre un
conjunto de casos. La evaluación de un intento de práctica consume el
perfil que el flujo tiene activo. Son operaciones distintas: completar una
calibración no equivale a activar un perfil ni a publicar una nota de alumno.

## Preparar recursos

| Recurso | Qué registrar | Falla que permite aislar |
|---|---|---|
| Cohorte | Identificador, organización y estado de IA | Falta de dueño, deshabilitada o permiso temporal |
| Docente | Identidad de prueba y membresía efectiva | Rol válido fuera de la cohorte |
| Rúbrica | Identificador, versión publicada y tipo | Versión ausente o dimensiones inconsistentes |
| Golden Set | Versión, casos sintéticos y notas esperadas | Conjunto vacío, recursos no publicados o referencia inválida |
| Deployment | Modelo, credencial y certificación que corresponda | Sin modelo, credencial inactiva o ventana no confirmada |
| PAR-14 | Valor efectivo y organización | Ausencia, caída de Backoffice o configuración distinta |
| Cuota | Política y reservas del evaluador | Sin saldo, reserva en curso o vencimiento |
| Correlación | ID de solicitud y trazas de la operación | Rastrear cola, ejecución y salida |

Usar la guía de [skills y calibración](../../contracts/02-contratos-skills-y-calibracion.md)
para escoger la ruta vigente. El contrato distingue borradores, corridas,
estado y activación. Revisar la versión del contrato en el commit del
servicio para evitar enviar una forma de petición histórica.

## Flujo de docente

1. Identificar el curso y confirmar membresía.
2. Preparar los recursos publicados que requiere la corrida.
3. Crear o seleccionar el borrador cuando se usa ese flujo.
4. Registrar la versión de los recursos elegidos.
5. Solicitar la corrida con la identidad autorizada.
6. Confirmar la aceptación y guardar el identificador devuelto.
7. Consultar el estado con la misma organización.
8. Observar la ejecución de cada caso, sin exponer su contenido.
9. Verificar el resultado y su efecto en la reserva.
10. Probar la activación por separado si corresponde.

Para el flujo de borradores la operación de inicio documentada es
`POST /api/llm/courses/{courseId}/calibration-drafts/{draftId}/runs`.
Un 202 indica que se aceptó la solicitud. La evidencia de éxito final
sale de la corrida completada y de sus registros, no del 202.

### Diferenciar fallas de admisión y ejecución

| Momento | Ejemplo | Qué verificar |
|---|---|---|
| Antes de crear | Identidad ajena o recurso no accesible | No se crea corrida |
| Al materializar | Falta un recurso publicado o el modelo no está listo | Error de la operación según el contrato |
| Antes de reservar | Cursos no confirma permiso o PAR-14 no existe | Falla de dependencia o permiso, sin despacho |
| Al reservar | La cuota agregada no alcanza | Sin llamada al proveedor |
| Antes de recibir respuesta | Transporte falla | Reserva liberada cuando no hay respuesta observada |
| Después de recibir respuesta | JSON inválido o falla del caso siguiente | Se concilia el uso observado y se conserva el diagnóstico |
| Después de finalizar | Falla de liquidación posterior o de promoción | Se investiga sin inventar un nuevo veredicto de la corrida |

## CAL-PAR: permiso de Cursos y umbrales

El permiso de calibrar y el de utilizar IA en un intento no son lo mismo.
Cursos puede informar una solicitud pendiente que permite calibrar aunque
todavía no habilite el tutor. Comprobar los dos estados por separado.

| Estado informado por Cursos | Comprobación |
|---|---|
| IA habilitada | La condición de permiso de calibración puede cumplirse |
| IA deshabilitada con solicitud pendiente válida | Calibración permitida por esa regla, tutor sin habilitar |
| IA deshabilitada sin solicitud válida | Se rechaza calibrar |
| Cohorte no encontrada | Diagnóstico de cohorte ausente |
| Timeout o 503 | Dependencia indisponible, sin admitir gasto |
| Confirmación posterior válida | Probar una operación nueva según el flujo de reintento |

La prueba de PAR-14 necesita un proveedor simulado configurado y una
corrida que supere las otras precondiciones. Si falta la credencial o el
Golden Set, el resultado no demuestra qué ocurre cuando falta PAR-14.

### PAR-14 ausente

1. Confirmar los recursos, el modelo y el permiso de Cursos.
2. Quitar la respuesta efectiva del simulador de Backoffice para la
   organización del laboratorio.
3. Iniciar una corrida nueva.
4. Consultar su resultado final.
5. Comprobar `CALIBRATION_DEPENDENCY_UNAVAILABLE`.
6. Verificar que el detalle identifica PAR-14 sin incluir el cuerpo remoto.
7. Verificar que no se creó una reserva ni se llamó al modelo.
8. Restaurar la configuración del simulador.
9. Iniciar otra corrida y comprobar que la precondición se supera.

La corrida de curso busca los umbrales efectivos de su organización.
La de plataforma usa la configuración global que corresponde a ese flujo.
Una configuración válida de B no sirve como reemplazo de la de A.

### Configuración que cambia durante una corrida

Fijar el valor de PAR-14 antes de iniciar y preparar dos casos sintéticos.
Hacer que el simulador cambie el valor después de la primera respuesta.
La corrida que ya empezó debe evaluar con los umbrales que resolvió al
principio. Una corrida nueva permite comprobar el valor actualizado.

Registrar el valor efectivo y la versión observada para ambas corridas.
No comparar solo el resultado PASSED o FAILED si las notas o los recursos
también cambiaron entre las dos ejecuciones.

## CAL-PART: conciliación de fallas parciales

La reserva preventiva y el uso observado representan etapas distintas.
Una reserva se calcula antes de enviar casos. La liquidación usa las
respuestas que el ejecutor recibió, incluidos los tokens informados
aunque el formato no permita guardar una nota.

| Escenario | Respuestas observadas | Efecto esperado en la reserva |
|---|---:|---|
| Falla antes del primer retorno | 0 | Se intenta liberar |
| Primer caso devuelve JSON inválido | 1 | Se consume el uso observado de esa respuesta |
| Primer caso válido, segundo sin respuesta | 1 | Se conserva el primer uso |
| Primer caso válido, segundo inválido | 2 | Se concilian ambas respuestas, sin publicar éxito |
| Dos casos válidos | 2 | Se concilian llamadas y tokens medidos |
| Respuesta informa cero tokens | 1 o más | La respuesta sigue contando como llamada observada |
| Error al guardar la conciliación | Según el caso | Se conserva el diagnóstico original de la corrida |

El costo de la reserva de calibración usa la estimación definida por el
componente de cuota. No sustituye el costo registrado por el gateway ni
la facturación del proveedor. La evidencia física puede tener su propio
resultado cuando la conexión falla sin una respuesta utilizable.

### Ejemplo de comparación

Usar un Golden Set de dos casos. Configurar el simulador para devolver
20 tokens de entrada y 5 de salida en el primero. En el segundo,
devolver 31 de entrada y 4 de salida, con un JSON inválido.

Resultado a comprobar:

- Se observa una respuesta válida y una inválida.
- Se guarda un solo caso con notas válidas.
- Se concilian dos llamadas y 60 tokens de la corrida.
- El resultado final señala el segundo caso como inválido.
- No se libera la reserva como si no hubiera habido consumo.
- No se publica un resultado exitoso.
- El detalle de la falla no incluye el JSON crudo del segundo caso.

Estos valores son los del fixture de prueba. No se usan como valores
estimados para una corrida de producción.

### Reserva que no se puede cerrar

Si se pierde acceso al almacenamiento al intentar consumir o liberar,
registrar las dos fallas por separado: la causa original de la corrida y
el problema al liquidar. Revisar la reserva y su vencimiento antes de
reintentar. No forzar una nueva llamada solo porque la primera quedó
con una reserva en estado intermedio.

La prueba automatizada valida que el diagnóstico original se conserve
en esos caminos. Comprobar la recuperación operativa de un lease requiere
el repositorio y el worker que administran las reservas en el laboratorio.

## CAL-JSON: evidencia del evaluador

La salida de una rúbrica estándar o modular se interpreta con las
dimensiones de esa rúbrica. La rama conserva el manejo del hash que
corresponde a calibración, y valida tipos, rango y claves repetidas
antes de construir la evidencia utilizada para una nota.

| Entrada | Resultado |
|---|---|
| Puntuaciones enteras 0 y 100 | Se aceptan cuando pertenecen a las unidades esperadas |
| Puntuación 101 o negativa | Se rechaza |
| Puntuación representada como texto | No se convierte a entero válido |
| Entero fuera de capacidad de 32 bits en formato antiguo | Se rechaza antes de convertir |
| Propiedad `score` repetida con valores distintos | No se elige el último valor |
| Arreglo `scores` repetido | No se reemplaza evidencia del primero |
| Dimensión duplicada en el arreglo | Se rechaza el conjunto |
| Dimensión ajena a la rúbrica | No se agrega una nota nueva |
| Versión de esquema incorrecta | No se cambia silenciosamente al esquema esperado |
| Hash del proveedor truncado en el camino con hash del servidor | Se conserva el hash del servidor y se valida el resto |

El comportamiento del último caso se limita al flujo de calibración
que usa el hash del servidor. El parser estricto del evaluador requiere
la coincidencia exacta del hash cuando ese es el contrato de la respuesta.

### Reproducir una clave duplicada

~~~json
{
  "schemaVersion": "1.0",
  "scores": [
    {"unitId": "precision", "score": 101, "score": 50},
    {"unitId": "justificacion", "score": 80}
  ]
}
~~~

Enviar el texto como respuesta cruda del simulador. No construirlo con
un mapa JSON que ya haya descartado la primera propiedad. Comprobar
que el error se diagnostica antes de publicar una nota. Esta
diferencia es relevante aunque el último valor esté dentro del rango.

## EVA-JSON: perfil y unidades exactas

El parser de evaluación estructurada espera un objeto JSON con versión,
hash de perfil y notas. Probar el mismo conjunto de unidades en distinto
orden para confirmar que no se reasigna una nota por posición.

| Variante | Señal esperada |
|---|---|
| Mismas unidades en otro orden | Mismas notas por identificador |
| Falta una unidad | Error de campo requerido |
| Unidad no activa | Error de unidad desconocida |
| Dos notas para una unidad | Error de nota duplicada |
| Decimal, booleano, objeto o nulo | Error de tipo |
| Dos objetos JSON consecutivos | Rechazo del cuerpo ambiguo |
| Texto o fences alrededor del objeto | Rechazo en el parser estricto |
| Hash válido de otro perfil | Error de perfil |
| Respuesta con dato sintético sensible | El código público no refleja ese dato |

Usar `StructuredResponseAdversarialMatrixTest` para verificar estos
bordes. El parser de calibración admite compatibilidades propias. No
intercambiar resultados de las dos suites al informar el contrato.

## EVA-EVENT: evaluación diferida

Preparar un intento sintético y publicar el evento de práctica
`ATTEMPT_CLOSED` según el AsyncAPI vigente. Registrar el identificador
del evento, el intento, la organización y la correlación.

| Caso | Estímulo | Resultado a observar |
|---|---|---|
| EVA-EVENT-01 | Cierre válido con evidencia suficiente | Una evaluación lógica y una salida de nota |
| EVA-EVENT-02 | Misma entrega repetida | No se duplica la evaluación ni el resultado |
| EVA-EVENT-03 | Otro ID de evento para el mismo intento | Se conserva la unicidad por intento según el flujo |
| EVA-EVENT-04 | Cierre sin evidencia evaluable | Salida de no evaluación, sin inventar una nota |
| EVA-EVENT-05 | Evento inválido | Rechazo con causa segura |
| EVA-EVENT-06 | Dependencia temporalmente indisponible | Estado diferido o falla documentada, sin publicar éxito |
| EVA-EVENT-07 | Recuperación y reintento permitido | Un resultado final acorde al intento y al perfil |

Contar eventos en el tópico de laboratorio usando identificadores del caso.
Un mensaje de salida repetido por la infraestructura puede corresponder
al mismo evento lógico. No contar mensajes globales del tópico para
concluir que se duplicó una nota.

La salida `SCORE_CALCULATED` debe conservar intento, cohorte, alumno,
rúbrica y dimensiones según el contrato. Para la salida de no evaluación
guardar el motivo estable y comprobar que no aparece una nota ficticia.

## EVA-READ: lectura por alumno

1. Obtener una nota sintética de A.
2. Consultarla como el alumno A con el permiso efectivo requerido.
3. Repetir la consulta como el alumno B de la misma cohorte.
4. Repetirla con un actor de la otra organización cuando el caso aplica.
5. Confirmar que la operación legítima puede leer y las ajenas no revelan
   contenido ni existencia de la nota fuera de su alcance.
6. Registrar el código de respuesta y la correlación sin guardar la nota.

El rol de docente permite operaciones de su cohorte cuando el permiso
efectivo lo autoriza. No sustituye la identidad del alumno para rutas
delegadas de lectura propia. Verificar cada ruta con su rol real.

## Salida y criterio de aprobación

- La corrida sin PAR-14 no despacha al modelo.
- Una falla parcial deja una única decisión de cierre y uso conciliado.
- Un JSON ambiguo no se convierte en una nota válida.
- El caso positivo produce las notas de la rúbrica seleccionada.
- El evaluador no duplica la evaluación con entregas repetidas.
- Las respuestas y eventos respetan organización y correlación.
- La activación se valida como operación separada.
- Los códigos y detalles públicos no copian evidencia sensible.

Anotar los casos que se hicieron con simulador y cuáles requieren
probar un deployment real. El resultado de un simulador sirve para
regresión del flujo, no para juzgar la calidad del modelo.
