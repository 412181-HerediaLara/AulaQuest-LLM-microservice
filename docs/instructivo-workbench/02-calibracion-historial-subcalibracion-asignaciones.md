# Workbench LLM — Subcalibración, historial y asignaciones

## Índice

1. [Antes de empezar](#antes-de-empezar)
2. [Subcalibración Jerárquica](#subcalibración-jerárquica)
3. [Historial de Corridas](#historial-de-corridas)
4. [Métricas, estabilidad y revisión de puntajes](#métricas-estabilidad-y-revisión-de-puntajes)
5. [Activar una calibración global](#activar-una-calibración-global)
6. [Asignaciones & Pendientes](#asignaciones--pendientes)
7. [Permisos por rol](#permisos-por-rol)
8. [Errores frecuentes](#errores-frecuentes)
9. [Observaciones para el equipo](#observaciones-para-el-equipo)

## Antes de empezar

El Workbench corre en `http://localhost:4200` y, en el entorno descrito, usa el fake-gateway local. Entrá en **Calibración** y elegí el curso en la barra de contexto. Las rutas de estas pantallas usan el curso seleccionado; los datos que ves son de ese curso.

Este instructivo cubre las pantallas **Subcalibración Jerárquica**, **Historial de Corridas** y **Asignaciones & Evaluaciones Pendientes** (el rótulo de la página del código). La aplicación permite consultar, crear borradores, revisar y activar según los controles disponibles; los campos que no son editables se describen como resultados, no como campos de carga.

## Subcalibración Jerárquica

### Para qué sirve y cuándo usarla

Permite elegir un desafío del curso y preparar un perfil de evaluación particular para ese desafío, partiendo de la calibración global activa. Usala cuando un desafío necesite una rúbrica, un Golden Set o skills diferentes a los del curso. La pantalla queda bloqueada si no hay calibración global activa.

### Paso a paso

1. Abrí la pestaña **Subcalibración Jerárquica**.
2. En la lista de desafíos, hacé clic en el título del desafío. El estado del desafío aparece junto al título.
3. En el panel que se abre, revisá el perfil heredado y avanzá por **Paso 1 · Rúbrica publicada**, **Paso 2 · Golden Set publicado**, **Paso 3 · Skills adjuntas** y **Revisión**.
4. En los dos primeros pasos, elegí una opción publicada. Para cambiar una rúbrica, el texto de ayuda indica ir a **Gestionar rúbricas**, crear y publicar una nueva versión.
5. En **Skills adjuntas**, marcá o desmarcá cada casilla. Para cambiar el orden, usá **Subir** y **Bajar**.
6. En **Revisión**, comprobá el perfil efectivo, cantidad de casos, puntajes docentes disponibles y estimación de tokens.
7. Elegí **Guardar subcalibración**. El mensaje **Subcalibración guardada** confirma que se guardó el borrador.
8. **Iniciar calibración** aparece deshabilitado para el desafío. La pantalla aclara que la ejecución por desafío todavía no está disponible en el backend.
9. Para salir del detalle del desafío, hacé clic en **Cerrar**.

### Campos y controles del perfil

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Desafío (título de la lista) | Sí, para abrir el detalle | Elegir un desafío del curso | Un desafío de consultas SQL de **Bases de datos 2025-2** | No es un campo de texto; si el curso no tiene desafíos aparece “El curso no tiene desafíos.” |
| Paso 1 · Rúbrica publicada | Sí | Seleccionar una rúbrica publicada | Rúbrica del curso con ponderaciones adecuadas para consultas SQL | Debe haber una selección; opciones no seleccionables muestran el motivo. |
| Paso 2 · Golden Set publicado | Sí | Seleccionar un Golden Set publicado | Golden Set con casos de consultas SQL | El selector requiere al menos 3 casos para considerar el recurso seleccionable. |
| Paso 3 · Skills adjuntas | No | Marcar skills disponibles; ordenar las elegidas | **Refuerzo de claridad** y después **Foco en autonomía** | No requiere seleccionar skills; el orden establece la prioridad. |
| Perfil efectivo | No editable | Revisar rúbrica, Golden Set, skills y puntajes del docente | Bases de datos 2025-2: casos de joins, índices y normalización | Se muestra incompleto hasta elegir rúbrica y Golden Set publicados. |
| Estimación de tokens | No editable | Revisar el total estimado | La estimación no debe superar el límite duro | Fuera del límite, no se habilita guardar; los límites visibles dependen del entorno. |

La aplicación puede mostrar en los ejemplos de calibración rúbricas **Exigente**, **Normal** o **Permisiva** si existen como versiones publicadas del curso. El código no las fija como opciones universales en esta pantalla: elegí únicamente las opciones que efectivamente aparezcan en el catálogo.

### Resultado y estados

- **Calibración global activa** en el encabezado indica que hay una corrida global activa para el curso; sin ella se ve **Pantalla bloqueada**.
- **Heredada de la calibración global** o **Heredadas de la calibración global** indican selección igual al perfil global. **Reemplazada/Reemplazado para este desafío** indica que la selección difiere.
- En la vista previa, **Perfil efectivo** resume lo que quedaría guardado; muestra versión, pesos/dimensiones si están disponibles, cantidad de casos, skills y puntajes.
- El guardado crea/actualiza el borrador del desafío. No inicia una corrida.

### Skills versionadas del desafío

El componente **Skills versionadas del desafío** expone otro mecanismo de fijación de versiones: selecciona una skill de catálogo, lista versiones inmutables y fija las versiones marcadas en el desafío. La pantalla muestra UUID y estado de cada versión.

1. En **Skill de catálogo**, elegí una skill.
2. Esperá **Cargando versiones disponibles…**.
3. Marcá una o más casillas bajo **Versiones inmutables**.
4. Hacé clic en **Fijar versiones en el desafío**.
5. Confirmá el mensaje de éxito; ante error, corregí la selección o reintentá.

| Rótulo | Obligatorio | Qué elegir | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Skill de catálogo | Sí para cargar versiones | Una skill existente | Refuerzo de claridad | Sin selección no se consultan versiones. |
| Versiones inmutables | Sí para fijar | Una o más versiones listadas | Refuerzo de claridad v1, estado ACTIVE | El botón queda deshabilitado si no marcaste ninguna. |

Estados de versión como `ACTIVE` se muestran tal cual vienen del catálogo; “v1” es la versión, no una elección editable. Si no aparecen versiones, se informa **No se encontraron versiones para esta skill**.

### Rebase y revisión de cambios de la subcalibración

El rebase aparece cuando la subcalibración tiene que actualizarse frente a una nueva calibración global. En **Rebase de la subcalibración**, seleccioná **Actualizar a la calibración vigente**. El cuadro **Confirmar actualización** informa corrida base y revisión esperada; elegí **Confirmar rebase** o **Cancelar**. El botón de confirmar requiere una calibración global activa y un overlay cargado. Durante el proceso puede decir **Rebaseando…**.

Si hay conflictos, el panel de revisión muestra **Código**, **Clasificación**, **Detalle** y **Resolución**. Las clasificaciones que contempla el código son aplicadas, heredadas, inválidas y en conflicto; los conflictos requieren **Adoptar Base** o **Mantener Override**. **Adoptar base en todos** aplica la primera opción a todas las entradas. Después elegí **Confirmar resoluciones y continuar**. Los conflictos sin resolver bloquean la continuación. Las filas no conflictivas se clasifican automáticamente.

| Rótulo/campo | Obligatorio | Qué hacer | Ejemplo | Límite/validación |
|---|---|---|---|---|
| Actualizar a la calibración vigente | — | Abrir el flujo de rebase | Actualizar el overlay desde corrida global nueva | Requiere overlay y calibración vigente. |
| Resolución | Para cada conflicto | Elegir `ADOPT_BASE` o `KEEP_OVERRIDE`, o usar los botones equivalentes | Mantener Override en una ponderación específica del desafío | No puede continuar con conflictos sin resolver. |
| Confirmar resoluciones y continuar | Sí | Aplicar decisiones | Confirmar luego de resolver todos | Deshabilitado si queda un conflicto pendiente. |

**Observación de alcance:** la pantalla de rebase es un componente del código, pero las rutas enumeradas no la montan directamente. Su disponibilidad puede depender de otra composición del Workbench.

## Historial de Corridas

### Lista de corridas

La lista sirve para consultar ejecuciones de calibración del curso y abrir el monitor de una corrida. Usala para seguir una calibración reciente o ubicar una corrida anterior.

1. Abrí **Historial de Corridas**.
2. Si hace falta, elegí un filtro: **Todas**, **En cola**, **En ejecución**, **Aprobadas** o **Fallidas**. El número al lado es el conteo recibido para ese estado en la página cargada.
3. Revisá las columnas **Corrida**, **Rúbrica**, **Golden Set**, **Creada**, **Estado** y **Acciones**.
4. En la fila deseada, elegí **Ver monitor**.
5. Para actualizar la consulta, hacé clic en **Refrescar**. Para recorrer el historial, usá **← Página anterior** y **Página siguiente →**.

| Rótulo | Obligatorio | Qué elegir/escribir | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Filtro de estado | No | **Todas**, **En cola**, **En ejecución**, **Aprobadas** o **Fallidas** | **Aprobadas** | Filtra estados de la página de resultados. |
| Refrescar | No | Actualiza los datos | Consultar corridas nuevas | Deshabilitado mientras carga. |
| Página anterior / Página siguiente | No | Navegar la página | Página 2 para continuar | Tamaño de página fijo en 20; controles se deshabilitan cuando no hay página disponible. |
| Ver monitor | — | Abrir detalle de corrida | Abrir la corrida más reciente | Una corrida se identifica también por su ID corto; el ID completo está en el atributo informativo. |

Si no hay corridas, aparece **Sin corridas**. Si el filtro no encuentra coincidencias, aparece **Sin resultados**. La fecha se presenta con formato local. El historial también incluye **Estabilidad de corridas** cuando hay grupos comparables.

### Monitor de corrida, línea de tiempo y detalle

El **Monitor de corrida** muestra el estado actual y consulta periódicamente (intervalo de 1,5 segundos en el componente); **Actualizar estado** fuerza una consulta. La barra expresa el porcentaje de casos evaluados. La **Línea de tiempo de la corrida** muestra **En cola → En ejecución → Resultado**, junto a **Creada**, **Última actualización** y **Duración**.

| Estado mostrado | Significado para quien usa el Workbench |
|---|---|
| **En cola** (`QUEUED`) | La corrida fue aceptada y espera ejecución; progreso visual 0 %. |
| **En ejecución** (`RUNNING`) | Se está procesando; el progreso viene informado por la corrida. |
| **Aprobada** (`PASSED`) | La corrida terminó y las métricas permiten activarla. |
| **Fallida** (`FAILED`) | Hubo un fallo. Si el mensaje dice que no alcanzó precisión, es un resultado de calidad; si es técnico, la ejecución falló. |
| **No aprobada** (`NOT_APPROVED`) | La corrida terminó sin error técnico, pero no alcanzó precisión requerida (`PAR14_NOT_MET`). |
| **Cancelada** (`CANCELLED`) | El backend informó que fue cancelada. |

Cuando no alcanza precisión se ve **No alcanzó la precisión requerida** y el detalle del criterio. La pantalla indica que abajo se muestran los casos donde el modelo se apartó del criterio docente. Si hay fallo técnico, aparece **La corrida falló** con motivo/detalle y la instrucción de iniciar una nueva calibración desde el asistente: no hay reintento automático ni botón de reintento/cancelación.

En el detalle, hacé clic en **Ver métricas de precisión** cuando esté habilitado (al terminar la corrida). Una vez cargadas, el botón pasa a **Actualizar métricas**. La tabla y cualquier diálogo de revisión se describen en la sección siguiente.

## Métricas, estabilidad y revisión de puntajes

### Qué significan las métricas

- **MAE ponderado final** (Mean Absolute Error): promedio del error absoluto entre el puntaje del docente y el del modelo, considerando las métricas del curso. Cuanto menor, más cerca quedó el modelo en promedio. El umbral de aprobación de UI es **≤ 5**.
- **Error individual máximo**: mayor diferencia absoluta entre un puntaje de caso/dimensión y su referencia docente. El umbral es **≤ 10**.
- **Error** en cada fila: diferencia absoluta entre **Humano** (puntaje docente) y **Modelo** (puntaje evaluado). La fila marca si excede el **Umbral** particular informado.
- **Error máximo por dimensión**: visualiza el mayor error medido para cada dimensión; la referencia dibujada es 10. La tabla completa permite comparar caso por caso.
- **Califica para activación**: “Sí” solo si MAE y error individual máximo cumplen los límites. **Resultado: Aprobada/No aprobada** refleja además el veredicto recibido del backend.
- **Variación del error** en estabilidad (`maeSpread`): dispersión del MAE entre corridas comparables con la misma configuración. Más cerca de 0 significa un resultado más predecible, no necesariamente más preciso.

Los umbrales visibles no son una nota final del alumno ni una rúbrica: son criterios de aprobación de la calibración.

### Revisar puntaje del docente

Usá esta acción cuando un caso se aparte del modelo por encima de su umbral y quieras verificar el puntaje docente contra la conversación y las anclas de rúbrica.

1. Abrí la corrida y hacé clic en **Ver métricas de precisión**.
2. En **Dónde se desvió el modelo**, buscá el caso y dimensión que quieras revisar.
3. Elegí **Revisar puntaje del docente**.
4. Leé la **Conversación** y **Qué dice la rúbrica para [dimensión]**. Podés elegir un nivel **Bajo**, **Medio** o **Alto** para cargar su puntaje de referencia.
5. En **Puntaje correcto**, ingresá un entero entre 0 y 100 diferente del puntaje actual.
6. En **Motivo del cambio**, explicá por qué el nuevo puntaje refleja mejor la conversación según la rúbrica (mínimo 10 caracteres).
7. Elegí **Agregar corrección**. Si no querés cambiar nada, usá **Cancelar** o **Cerrar**.
8. Revisá **Correcciones al Golden Set**. Podés quitar una con **Quitar**.
9. Cuando las correcciones estén listas, elegí **Publicar nueva versión y recalibrar**. El flujo crea una versión nueva del Golden Set con los motivos y luego permite recalibrar; las corridas anteriores mantienen sus versiones.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Puntaje correcto | Sí | Puntaje que corresponde al caso según la conversación y la rúbrica | `75` | Entero de 0 a 100; tiene que ser distinto del puntaje actual. |
| Motivo del cambio | Sí | Explicación concreta y auditable | “La respuesta justificó el uso de índice y explicó su impacto en la consulta.” | Mínimo 10 caracteres luego de quitar espacios externos. |
| Bajo / Medio / Alto | Opcional | Elegir un ancla de la rúbrica para cargar su referencia numérica | Medio · 60 | Solo aparecen si se pudieron cargar las anclas de esa rúbrica. |
| Publicar nueva versión y recalibrar | Condicional | Publicar el conjunto de correcciones reunidas | Crear versión corregida para Bases de datos 2025-2 | Solo aparece si hay correcciones pendientes; se envían como un lote. |

El diálogo puede mostrar **No se pudo cargar la conversación de este caso** cuando no hay transcripción disponible. En ese caso no tenés evidencia suficiente en el diálogo para una revisión contextual; consultá al equipo antes de cambiar el puntaje.

### Grupos de estabilidad

La sección **Estabilidad de corridas** agrupa corridas con la misma configuración. Cada grupo muestra **Variación del error**, **Estable/Variable**, **corridas comparables**, IDs cortos, badges de estado y fechas.

| Variación del error (`maeSpread`) | Indicador | Lectura |
|---:|---|---|
| ≤ 1 punto | **Estable** (tono favorable) | Variación baja entre corridas comparables. |
| > 1 y ≤ 2,5 puntos | **Variable** (tono de advertencia) | Variación intermedia; conviene observar más corridas. |
| > 2,5 puntos | **Variable** (tono de alerta) | Variación alta. |

La barra visual escala hasta 5 puntos y se trunca en 100 %. Si aparece **Sin grupos de estabilidad**, todavía no hay corridas comparables que agrupar.

## Activar una calibración global

Solo una corrida **Aprobada** (`PASSED`) ofrece el botón **Activar calibración**. La activación establece la calibración del curso como global activa y permite asignarla a desafíos elegibles.

1. En el monitor de una corrida aprobada, elegí **Activar calibración**.
2. En el paso **1. Preview**, elegí **Generar preview** si todavía no se cargó uno.
3. Revisá **Desafíos que migrarán** y **Desafíos bloqueados**. Por defecto quedan seleccionados los migrables; podés cambiar las casillas o usar **Seleccionar todos** / **Deseleccionar todos**.
4. Los desafíos bloqueados no se pueden seleccionar; el motivo indicado es que tienen una evaluación en progreso.
5. Elegí **Revisar confirmación** y revisá cuántos desafíos se migrarán.
6. Elegí **Confirmar activación**. **Volver al preview** permite volver a revisar; **Cancelar** cierra el diálogo.
7. La pantalla muestra **Calibración activada: [ID]**. Para consultar lo vigente, abrí el panel **Calibración activa** y elegí **Actualizar**.

| Rótulo/control | Obligatorio | Qué elegir | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Generar preview | Sí, si aún no hay vista previa | Solicitar el listado que se migrará | Revisar desafíos del curso 2025-2 | Si falla, revisá la conexión y regenerá. |
| Casillas de desafíos migrables | Elegir al menos según necesidad | Seleccionar los desafíos que van a recibir la corrida | Seleccionar Consultas SQL | No incluye los bloqueados; el selector queda deshabilitado si el preview está vencido. |
| Revisar confirmación | Sí | Pasar al segundo paso | Confirmar 4 desafíos migrables elegidos | Requiere preview. |
| Confirmar activación | Sí para activar | Ejecutar la operación | Activar para los IDs seleccionados | Puede fallar si cambia la calibración activa durante el preview. |

Un `409` significa que el preview expiró o cambió la calibración activa: usá **Regenerar preview** y revisá de nuevo. Para errores de red/servidor, revisá la conexión e intentá nuevamente. Si el curso no tiene calibración activa donde se esperaba, la UI informa **Sin calibración activa para este curso** y sugiere iniciar desde el Wizard.

El panel **Calibración activa** muestra **Corrida**, **Versión de rúbrica**, **Versión de golden set**, **Activada el** y **Activada por**. Si no existe, aparece **Sin calibración activa** y el botón **Ir al Wizard de calibración**.

## Asignaciones & Pendientes

### Asignaciones de calibración

Esta vista informa qué calibración rige la evaluación de cada desafío del curso. Usala para comprobar si un desafío usa el perfil global heredado o una subcalibración.

1. Abrí **Asignaciones & Evaluaciones Pendientes**.
2. En **Asignaciones de calibración**, leé los indicadores **Desafíos**, **Vigentes**, **Con overlay** y **Hereda(n) curso** (la UI rotula **Heredan curso**).
3. Revisá la tabla **Desafío**, **Calibración**, **Ámbito** y **Estado**.
4. Elegí **Refrescar** para volver a consultar.

| Dato | Obligatorio | Qué hacer | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Refrescar | No | Volver a cargar asignaciones | Consultar tras una activación | Deshabilitado durante la carga. |
| Desafío | — | Identifica el desafío asignado | Consultas SQL | Puede mostrarse nombre o ID corto. |
| Calibración | — | Identifica la corrida asignada | ID corto de corrida aprobada | Es informativo. |
| Ámbito | — | Distingue **Calibración de curso** de **Subcalibración del desafío** | Curso / overlay | “Overlay” es la personalización que rige en ese desafío. |
| Estado | — | Muestra si la asignación está vigente | **Vigente** | Si el dato llega inactivo, el estado visual indica inactividad; la implementación actual calcula el contador vigente desde las filas recibidas. |

**Vigentes** cuenta las asignaciones cargadas. **Con overlay** cuenta las subcalibraciones del desafío y **Heredan curso** las asignaciones globales. Si no hay filas, aparece **Sin asignaciones**.

### Evaluaciones pendientes

Muestra entregas encoladas mientras esperan una calibración activa. Usala para reconocer volumen y antigüedad del bloqueo; esta pantalla no ofrece una acción para procesar ni cancelar una entrega.

1. En **Evaluaciones pendientes**, leé el total y **mayor espera**.
2. Ordená la atención por **Tiempo en espera**: la lista muestra primero la espera más larga.
3. Para cada fila, revisá **Evaluación**, **Asignación**, **Intento**, **Motivo del bloqueo** y **Tiempo en espera**.
4. Elegí **Refrescar** para actualizar.

| Dato/control | Obligatorio | Qué hacer | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Refrescar | No | Consultar pendientes de nuevo | Revisar si ya se activó la calibración | Deshabilitado mientras carga. |
| Evaluación / Asignación / Intento | — | Identificar el trabajo y su contexto | Entrega del desafío Consultas SQL | IDs abreviados; el ID entero queda como ayuda emergente. |
| Motivo del bloqueo | — | Leer por qué quedó en espera | No hay calibración activa | Texto informativo del servidor. |
| Tiempo en espera | — | Priorizar por antigüedad | 12m 30s | Es una duración calculada desde la fecha de encolado; la más extensa aparece primero. |

Si no hay filas, aparece **Sin evaluaciones pendientes**. Si falla la carga, el banner permite descartar el error y **Refrescar** vuelve a consultar.

## Permisos por rol

En los componentes, templates y rutas de estas pantallas no hay controles de visibilidad o autorización diferenciados por `PROFESSOR`, `PROFESSOR_READ_ONLY`, `GESTOR` o `ADMIN`; tampoco aparece un guard de rol en las rutas de Calibración. La posibilidad de iniciar, corregir, rebasar o activar se condiciona por estado, datos y carga, no por un rol leído en estas vistas. Esto describe el cliente Angular: no permite concluir los permisos que imponga el servidor.

## Errores frecuentes

| Mensaje/estado | Qué significa | Qué hacer |
|---|---|---|
| **Pantalla bloqueada** / sin calibración global | Falta la precondición global para operar subcalibración | Iniciá una calibración de curso desde el Wizard y activala si corresponde. |
| **No hay rúbricas/Golden Sets publicados** | No hay recursos seleccionables para el curso | Revisá el catálogo; para rúbricas, el enlace **Gestionar rúbricas** abre la gestión disponible. |
| **Perfil incompleto** | Falta elegir rúbrica publicada o Golden Set publicado | Completá los pasos 1 y 2. |
| Estimación excede el límite de contexto | El total previsto no cabe en el límite duro | Reducí recursos/skills o elegí un Golden Set más compacto. |
| **No se encontraron versiones para esta skill** | El catálogo no devolvió versiones para esa skill | Seleccioná otra skill o consultá al equipo si esperabas una versión. |
| **No alcanzó la precisión requerida** / badge **No aprobada** | Terminó la corrida, pero no cumple los criterios | Revisá los casos marcados, rúbrica y Golden Set; corregí solo con evidencia. |
| **La corrida falló** | Error técnico de ejecución | Leé motivo y detalle; no existe reintento automático. Iniciá una nueva calibración si corresponde. |
| **Sin métricas disponibles** | Todavía no se cargaron/publicaron las métricas | Esperá que termine y elegí **Ver métricas de precisión** o **Actualizar métricas**. |
| Conflicto de preview / `409` | La calibración activa cambió o el token ya no sirve | Elegí **Regenerar preview**, revisá la selección y confirmá otra vez. |
| **No se pudo generar el preview de activación** | Falló la solicitud de preview por red/servidor | Revisá la conexión y volvé a **Generar preview**. |
| Conflictos sin resolver bloquean la ejecución | Quedó una entrada `CONFLICTED` sin resolución | Elegí **Adoptar Base** o **Mantener Override** en cada conflicto. |
| Error al actualizar asignaciones/pendientes | La consulta del servicio falló | Usá **Refrescar**; si persiste, compartí el código/request ID del banner con soporte. |

## Observaciones para el equipo

- **Iniciar calibración** en el asistente de desafío está explícitamente deshabilitado y el template dice que la ejecución por desafío no está disponible en backend. Por eso el instructivo solo indica guardar el borrador.
- El componente **Skills versionadas del desafío** existe, pero no aparece insertado en las plantillas/rutas de esta sección que se inspeccionaron. Se documentó como componente del código, no se afirma que sea visible en la navegación habitual.
- **Rebase** y **Revisión de conflictos** existen como componentes, pero no están montados directamente desde las rutas de Calibración revisadas. Confirmar dónde se exponen antes de indicar una ruta exacta a docentes.
- La pantalla de historial filtra la página recibida en el cliente; sus contadores reflejan esa página, no necesariamente el total del historial. Revisar si el backend pagina antes de filtrar.
- En asignaciones, `activeCount()` devuelve el número de asignaciones recibidas y el estado proyectado se muestra como “Vigente”; verificar cómo se representan asignaciones inactivas, porque el template contiene soporte visual para inactividad pero la proyección observada no parece distinguirla.
- El preview de activación identifica desafíos con UUID, sin mostrar título legible. Confirmar si se planea enriquecer esa lista con nombres antes de capacitación a docentes.
- `MAE ponderado final` se etiqueta como ponderado, pero en ausencia de valor oficial el agregado del cliente calcula un promedio de errores absolutos sin aplicar pesos de dimensión. Confirmar la fuente/definición del valor que entrega el backend para evitar interpretaciones distintas.
- La zona se solicitó como “Historial de Corridas”, mientras que el título de pantalla usa “Historial de corridas”; el texto de la pestaña puede variar según la subnavegación.
