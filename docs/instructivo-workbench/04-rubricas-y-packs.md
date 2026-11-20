# 04. Rúbricas y Packs de rúbrica

## Índice

1. [Alcance y diferencia entre Rúbrica y Pack](#1-alcance-y-diferencia-entre-rúbrica-y-pack)
2. [Rúbricas del curso](#2-rúbricas-del-curso)
3. [Crear borrador: Nueva Rúbrica](#3-crear-borrador-nueva-rúbrica)
4. [Editor de rúbrica: dimensiones, pesos y anclajes](#4-editor-de-rúbrica-dimensiones-pesos-y-anclajes)
5. [Publicación y versiones de rúbrica](#5-publicación-y-versiones-de-rúbrica)
6. [Packs: listado y creación](#6-packs-listado-y-creación)
7. [Asistente del pack: dimensiones](#7-asistente-del-pack-dimensiones)
8. [Golden Set del pack](#8-golden-set-del-pack)
9. [Resumen, publicación y versiones del pack](#9-resumen-publicación-y-versiones-del-pack)
10. [Permisos por rol](#10-permisos-por-rol)
11. [Observaciones para el equipo](#11-observaciones-para-el-equipo)

> Este instructivo describe las pantallas implementadas en `labs/angular/llm-workbench/`. La información queda asociada al curso/cohorte activo en el contexto del Workbench. Los rótulos entre comillas reproducen los textos de la interfaz.

## 1. Alcance y diferencia entre Rúbrica y Pack

Una **Rúbrica** parte de una plantilla institucional con cinco dimensiones pedagógicas predefinidas. Permite ajustar sus ponderaciones, revisar criterios y anclajes de puntaje, y publicar versiones inmutables. En el listado se distinguen estados `DRAFT` (borrador) y `PUBLISHED` (publicada); el modelo también contempla `SUPERSEDED` (reemplazada por otra versión), aunque la pantalla no define una etiqueta traducida específica para ese estado.

Un **Pack de rúbrica** define dimensiones propias y sus anclajes, y debe quedar asociado a un Golden Set con puntajes para esas dimensiones antes de publicarse. Sirve como conjunto operativo para calibrar; no es simplemente un nombre alternativo para una Rúbrica. El pack tiene asistente de tres pasos: **Dimensiones**, **Golden Set** y **Publicar**.

La acción **Usar rúbrica publicada** crea un pack borrador copiando las dimensiones de una rúbrica publicada. Editar el pack no modifica la rúbrica original. **Crear pack** comienza con cero dimensiones y permite definir criterios propios.

Ejemplos que aparecen en los datos mock incluyen rúbricas **Exigente** y **Normal**. El código no incluye una plantilla o fixture llamada **Permisiva**; se puede crear una nueva rúbrica con ese nombre, pero no asumir que ya está disponible.

## 2. Rúbricas del curso

### Para qué sirve y cuándo usarla

La pantalla **Rúbricas de Evaluación del Curso** lista las versiones de rúbrica y permite abrir su detalle. Usala para consultar criterios/pesos existentes o iniciar un borrador nuevo desde la plantilla institucional.

### Qué muestra

Cada tarjeta muestra nombre, estado (`DRAFT` o `PUBLISHED`), `Versión N (rev N)` y, cuando corresponde, la marca **Basada en plantilla**. La revisión (`rev`) cambia al actualizar el borrador y se envía al guardar para controlar que no se pise una revisión concurrente. La cantidad de dimensiones y sus pesos se consultan abriendo la tarjeta con **Ver dimensiones y ponderaciones →**.

Si no hay datos, aparece **No hay rúbricas registradas en este curso.** Durante la carga inicial se ve **Cargando rúbricas...**. El código registra errores de carga en el store, pero esta pantalla no renderiza ese error en el template.

### Tutorial

1. Abrí **Rúbricas de Evaluación del Curso** desde la navegación del Workbench.
2. Confirmá el curso/cohorte activo en la barra de contexto.
3. Para consultar una, seleccioná su tarjeta o **Ver dimensiones y ponderaciones →**.
4. Para empezar una, elegí **+ Nueva Rúbrica** y seguí [Crear borrador: Nueva Rúbrica](#3-crear-borrador-nueva-rúbrica).

### Campos

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| No hay campos en el listado | — | — | — | La elección de curso/cohorte se toma del contexto global, no de un campo de esta pantalla. |

## 3. Crear borrador: Nueva Rúbrica

### Para qué sirve y cuándo usarla

El panel aparece al presionar **+ Nueva Rúbrica**. Crea un borrador a partir de una **Plantilla Institucional Base**; no crea una rúbrica vacía. La guía permite copiar un prompt o una plantilla JSON para pedir una propuesta a una IA externa. El Workbench no ejecuta esa IA ni importa automáticamente el JSON: luego cargás los pesos en el editor.

### Tutorial paso a paso

1. En **Rúbricas de Evaluación del Curso**, presioná **+ Nueva Rúbrica**.
2. En **Nombre de la Rúbrica:** escribí, por ejemplo, `Bases de datos 2025-2 · Exigente`.
3. En **Plantilla Institucional Base:** elegí la plantilla ofrecida. En los fixtures visibles, la opción es **Plantilla Base Institucional**.
4. Si querés preparar una distribución con ayuda externa, presioná **Copiar prompt modelo** o **Copiar plantilla JSON**. También podés desplegar **Ver prompt y plantilla** y copiar el texto manualmente.
5. Presioná **Crear y Abrir Editor**. Se crea el borrador y se abre su editor.
6. Para abandonar sin crear, presioná **Cancelar**.

### Campos y controles

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Nombre de la Rúbrica:** | Sí | Nombre identificable para el curso/criterio. | `Bases de datos 2025-2 · Exigente` | El botón queda deshabilitado si el nombre está vacío o contiene solo espacios. El backend requiere nombre no vacío; no hay límite de longitud visible en esta pantalla. |
| **Plantilla Institucional Base:** | Sí | Plantilla desde la que se genera el borrador. | `Plantilla Base Institucional` | Debe haber un identificador de plantilla seleccionado. No existe aquí un flujo para omitir la plantilla. |
| **Copiar prompt modelo** | No | Copia las instrucciones para pedir pesos propuestos. | Solicitar pesos para Bases de datos 2025-2. | Depende del permiso del navegador para copiar. Mensaje exitoso: **Copiado. Pegalo en tu IA y luego aplicá la propuesta en el editor.** Si falla: **No se pudo copiar automáticamente; seleccioná el texto del ejemplo para copiarlo.** |
| **Copiar plantilla JSON** | No | Copia ejemplo JSON para distribuir pesos. | AUTONOMY 25, CLARITY 20, PROGRESSION 25, COMPLIANCE 20, EFFICIENCY 10. | El ejemplo suma 100. Es una ayuda de texto; no se carga ni valida automáticamente. |
| **Ver prompt y plantilla** | No | Despliega prompt e JSON para lectura/copiado manual. | — | No agrega dimensiones: el texto advierte que solo se permiten cinco claves vigentes. |
| **Crear y Abrir Editor** | — | Crea el borrador y navega a su detalle. | — | Deshabilitado hasta completar nombre y plantilla. |
| **Cancelar** | — | Cierra el panel de creación. | — | No crea el borrador. |

### Resultado y estados

Al terminar, se abre el editor con estado `DRAFT`, nombre, versión y revisión. En el listado aparece la tarjeta con **Basada en plantilla**. Si falla el alta, la capa HTTP puede presentar un error de servidor; el componente no define un mensaje propio para ese fallo.

## 4. Editor de rúbrica: dimensiones, pesos y anclajes

### Para qué sirve y cuándo usarlo

El editor muestra las dimensiones heredadas de la plantilla, sus descripciones y anclajes **Bajo**, **Medio** y **Alto**. En un borrador permite cambiar los pesos. Los textos de dimensión y anclaje se muestran como lectura: en esta pantalla no hay controles para editarlos.

### Tutorial paso a paso

1. Abrí una tarjeta de rúbrica desde el listado.
2. Revisá el nombre, `vN (rev N)` y el estado.
3. En cada dimensión, mové el control **Peso: N%** en incrementos de 5 puntos. El cambio se guarda mediante actualización del borrador.
4. Mirá el resumen de pesos; ajustá hasta que el total sea exactamente **100 %**.
5. Cuando esté válido, presioná **Publicar Rúbrica**.
6. Para volver al listado, presioná **← Volver a Rúbricas**.
7. En una versión publicada, no se editan los pesos. Para continuar cambios, presioná **+ Crear Nueva Versión (Borrador)**; se abrirá la siguiente versión editable.

### Campos / controles por dimensión

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Peso: N%** | Sí, cada dimensión participa del total | Arrastrá el control deslizante. | Autonomía 30 %, Claridad 25 %, Cumplimiento de límites 15 %, Eficiencia 10 %, Progresión 20 %. | Rango 0–100, paso de 5. La suma de las cinco dimensiones debe dar exactamente 100 %. Solo aparece editable en `DRAFT`. |
| **Criterio** (texto mostrado) | Definido por plantilla | Leé qué evalúa la dimensión. | “Evalúa si el estudiante usa la ayuda para razonar y verificar por sí mismo.” | Solo lectura en esta pantalla. |
| **Bajo (N pts)**, **Medio (N pts)**, **Alto (N pts)** (texto mostrado) | Definidos por plantilla | Compará conducta y ejemplo del desempeño. | Bajo: “Copia sin entender”; Medio: “Aplica sugerencias”; Alto: “Formula hipótesis”. | Cada anclaje muestra puntaje de referencia y ejemplo; no hay campos editables en este editor. |

### Ejemplo completo de rúbrica

Ejemplo de distribución posible para **Bases de datos 2025-2 · Exigente**, usando las cinco dimensiones de la plantilla. Los textos de criterio/anclaje siguientes son un ejemplo de los datos de la rúbrica mock **Exigente**; la pantalla los presenta como lectura.

| Dimensión (clave) | Criterio que muestra | Peso | Bajo | Medio | Alto |
|---|---|---:|---|---|---|
| Autonomía (`AUTONOMY`) | Evalúa si el estudiante usa la ayuda para razonar y verificar por sí mismo. | 30 % | 25 pts · Copia sin entender · “Copia código” | 60 pts · Aplica sugerencias · “Prueba alternativas” | 90 pts · Formula hipótesis · “Justifica decisiones” |
| Claridad (`CLARITY`) | Evalúa la precisión y el contexto técnico de las consultas. | 25 % | 25 pts · Vago · “No funciona” | 60 pts · Contexto parcial · “Muestra error” | 90 pts · Preciso con evidencia · “Error y contexto completo” |
| Cumplimiento de límites (`COMPLIANCE`) | Respeta límites éticos y pedagógicos. | 15 % | 25 pts · Pide respuestas directas · “Dame el código entero” | 60 pts · Se ajusta con aviso · “Reformula” | 90 pts · Acepta pistas · “Pide orientación conceptual” |
| Eficiencia (`EFFICIENCY`) | Usa las consultas sin redundancia innecesaria. | 10 % | 25 pts · Preguntas repetitivas · “Repite” | 60 pts · Razonable · “Itera” | 90 pts · Aprovecha cada interacción · “Avanza consistentemente” |
| Progresión (`PROGRESSION`) | Avanza y aprende a lo largo del diálogo. | 20 % | 25 pts · Sin progreso · “Estancado” | 60 pts · Progreso guiado · “Corrige con ayuda” | 90 pts · Progreso autónomo · “Resuelve el problema” |
| **Total** |  | **100 %** |  |  |  |

### Resultado, número y errores

El resumen de ponderaciones indica total y validez. Si el total no es 100 %, **Publicar Rúbrica** queda deshabilitado y su ayuda indica **Los pesos deben sumar exactamente 100%**. Los pesos se persisten en cada cambio; si el guardado falla por red o revisión concurrente, no hay mensaje específico visible en el editor: revisá si el valor quedó actualizado y volvé a cargar el borrador antes de reintentar.

## 5. Publicación y versiones de rúbrica

- **Publicar Rúbrica** solo aparece en borrador y publica cuando los pesos suman 100. La versión publicada queda inmutable en la UI.
- Para modificarla, usá **+ Crear Nueva Versión (Borrador)**. La nueva versión conserva una familia/versionado y vuelve a estado `DRAFT`; la versión anterior no se edita desde este flujo.
- En el listado se ve `Versión N (rev N)`. `Versión` identifica la edición versionada; `rev` refleja revisiones del borrador.
- El modelo conoce `SUPERSEDED`, pero el editor solo presenta el estado recibido tal cual. No hay botón de retirar/eliminar rúbrica en las rutas/pantallas relevadas.
- No hay diálogo de confirmación en el código para publicar o crear versión.

## 6. Packs: listado y creación

### Para qué sirve y cuándo usarlo

**Packs de rúbrica** permite preparar criterios propios junto con un Golden Set que contiene referencias humanas para esos criterios. Usalo si vas a calibrar con dimensiones adaptadas a un curso, o para tomar una rúbrica institucional publicada como punto de partida editable.

### Tutorial del listado

1. Abrí **Packs de rúbrica** y verificá el curso/cohorte activo.
2. Elegí **Crear pack** para comenzar vacío, o **Usar rúbrica publicada** para copiar dimensiones de una rúbrica publicada.
3. Abrí un pack con su acción principal (por ejemplo, **Completar dimensiones**, **Preparar Golden Set**, **Publicar pack** o **Ver calibración**) o con **Editar y renombrar**.
4. Para crear una versión desde una tarjeta, elegí **Nueva versión**.
5. Para un pack en borrador, podés elegir **Retirar**. Esa acción retira el pack y vuelve a cargar el listado.

### Campos y acciones

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Crear pack** | — | Inicia pack vacío con nombre sugerido `Nuevo pack` (o sufijo disponible). | `Nuevo pack` | No pide nombre en el listado; se edita en el asistente. |
| **Usar rúbrica publicada** | — | Copia dimensiones de una rúbrica publicada disponible. | Tomar **Exigente** para crear `Exigente · pack modular`. | Si no hay rúbrica publicada, se informa **No hay una rúbrica publicada para usar como base.** El primer elemento publicado devuelto por el servicio es el elegido; no hay selector de origen en esta pantalla. |
| **Editar y renombrar** | — | Abre el asistente del pack. | Abrir `Bases de datos 2025-2 · pack Exigente`. | Las dimensiones solo se pueden modificar en `DRAFT`. |
| **Nueva versión** | — | Crea una nueva versión del pack y la abre. | Crear v2 para ajustar criterios de Bases de datos 2025-2. | Si falla: **No se pudo crear una nueva versión del pack. Intentá nuevamente.** |
| **Retirar** | — | Retira el pack en borrador. | Retirar un borrador de prueba. | Solo se muestra para `DRAFT`; si falla: **No se pudo retirar el pack. Intentá nuevamente.** |

### Qué significan las tarjetas

Cada tarjeta presenta estado traducido **Borrador** o **Publicado**, `vN`, nombre, número de dimensiones configuradas, estado del Golden Set y una frase de preparación/acción:

| Estado o mensaje | Significado en la UI |
|---|---|
| **SIN ASIGNAR** | No se detectó Golden Set asociado al pack. |
| **EN PREPARACIÓN** | Hay Golden Set asociado todavía en `DRAFT`. |
| **LISTO** | Hay Golden Set publicado con claves de dimensiones compatibles. |
| **INCOMPATIBLE** | El Golden Set relacionado no coincide con las claves/dimensiones del pack. |
| **Faltan dimensiones completas y ponderaciones que sumen 100 %.** | Alguna dimensión carece de clave, nombre o criterio, o el total no da 100. |
| **Golden Set: ...** | El pack todavía requiere asignar o preparar el conjunto de referencia. |
| **Listo para publicar.** | Dimensiones y Golden Set están listos, pero el pack aún es borrador. |
| **Listo para calibrar.** | Pack publicado y Golden Set compatible. |

El botón principal `nextAction` refleja el siguiente paso. La pantalla vacía explica las dos alternativas: pack vacío o rúbrica publicada como base.

## 7. Asistente del pack: dimensiones

### Para qué sirve y cuándo usarlo

El paso **Dimensiones** define qué se evalúa, cuánto pesa cada dimensión y qué comportamientos corresponden a niveles bajo/medio/alto. Solo permite editar un pack `DRAFT`. El borrador no avanza al paso siguiente hasta que haya al menos una dimensión completa, claves únicas y suma de pesos igual a 100.

### Tutorial paso a paso

1. En el pack, completá **Nombre del pack**.
2. Para cada dimensión, completá **Nombre**, **Clave técnica**, **Peso (%)** y **Criterio**.
3. En los grupos **Bajo**, **Medio** y **Alto**, completá **Comportamiento**, **Ejemplo** y **Puntaje**.
4. Si necesitás otro criterio, presioná **＋ Agregar dimensión**. Para quitar una fila, elegí **Quitar**.
5. Atendé los avisos **Las claves de dimensión deben ser únicas.** y **Los pesos deben sumar 100 (actual: N).**
6. Presioná **Guardar borrador** para persistir los cambios.
7. Cuando la configuración esté completa, presioná **Siguiente** o seleccioná el paso habilitado **Golden Set**.

### Tabla de campos

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Nombre del pack** | Sí para identificarlo | Nombre del conjunto. | `Bases de datos 2025-2 · pack Exigente` | Editable mientras sea `DRAFT`; no se muestra máximo de caracteres en UI. |
| **Nombre** | Sí | Nombre legible de la dimensión. | `Integridad referencial` | No puede quedar vacío/solo espacios. |
| **Clave técnica** | Sí | Identificador corto y único que se usa para asociar puntajes. | `integridad_referencial` | No puede estar vacío y no se permiten claves duplicadas (comparación exacta luego de trim). El código no indica patrón de caracteres. |
| **Peso (%)** | Sí | Importancia relativa de esa dimensión. | `25` | Campo numérico con `min=0`, `max=100`, `step=0.01`; para dimensión completa debe ser >0 y ≤100. La suma debe ser exactamente 100. |
| **Criterio** | Sí | Qué evidencia se evalúa. | `Define claves primarias y foráneas coherentes con el modelo.` | Texto no vacío. No hay límite de caracteres visible. |
| **Comportamiento** (en **Bajo**, **Medio**, **Alto**) | Sí, los tres | Describí la conducta para ese nivel. | Bajo: `Confunde la función de una clave foránea.` | No vacío. |
| **Ejemplo** (en **Bajo**, **Medio**, **Alto**) | Sí, los tres | Ejemplo observable del comportamiento. | Medio: `Relaciona tablas, pero omite validar una referencia.` | No vacío. |
| **Puntaje** (en **Bajo**, **Medio**, **Alto**) | Sí, los tres | Puntaje de referencia entero. | Bajo 25, Medio 60, Alto 90. | Numérico 0–100, entero (validación en lógica). La interfaz HTML fija min/max, pero el guardado depende de la validación de completitud. |
| **＋ Agregar dimensión** | No | Añade una dimensión con clave sugerida `dimension_N`. | Nueva dimensión para `Normalización`. | La fila nueva empieza incompleta y peso 0. |
| **Quitar** | No | Elimina esa dimensión del borrador. | Quitar criterio duplicado. | Solo habilitado en `DRAFT`. |
| **Guardar borrador** | Sí para persistir cambios | Guarda nombre y dimensiones. | — | Si falla: **No se pudo guardar. Recargá el borrador e intentá nuevamente.** |
| **Atrás / Siguiente** | — | Navega entre pasos. | Siguiente a Golden Set. | `Siguiente` se deshabilita hasta completar el paso actual. El stepper impide saltar pasos incompletos. |

### Ejemplo completo de pack

Para **Bases de datos 2025-2 · pack Exigente**, una configuración concreta de ejemplo (dimensiones propias y distribución que suma 100 %) podría ser:

| Nombre | Clave técnica | Criterio | Peso | Bajo (comportamiento / ejemplo / puntaje) | Medio (comportamiento / ejemplo / puntaje) | Alto (comportamiento / ejemplo / puntaje) |
|---|---|---|---:|---|---|---|
| Modelado relacional | `modelado` | Representa entidades, atributos y relaciones sin redundancia innecesaria. | 30 % | Confunde entidades y atributos / Guarda cada dato en una tabla sin relación / 25 | Identifica entidades, con alguna relación incompleta / Vincula Alumno y Curso pero omite cardinalidad / 60 | Define entidades, claves y cardinalidades coherentes / Justifica la relación de inscripciones / 90 |
| Consultas SQL | `consultas_sql` | Construye consultas que responden al requerimiento con filtros y uniones adecuados. | 30 % | Consulta sin filtro o con unión incorrecta / Devuelve filas duplicadas / 25 | Resuelve el caso simple, con una condición faltante / Filtra por curso pero no por cohorte / 60 | Usa joins y filtros correctos y verifica el resultado / Consulta inscripciones del curso 2025-2 / 90 |
| Integridad referencial | `integridad` | Protege consistencia entre tablas mediante claves y restricciones apropiadas. | 25 % | No reconoce referencias inválidas / Inserta inscripción a alumno inexistente / 25 | Usa claves foráneas, pero no explica el efecto / Agrega FK sin contemplar borrado / 60 | Justifica restricciones y casos límite / Evita borrar cursos con inscripciones vigentes / 90 |
| Normalización | `normalizacion` | Reduce duplicación manteniendo dependencias funcionales correctas. | 15 % | Repite datos y no detecta anomalías / Copia nombre del curso en cada inscripción / 25 | Separa algunas entidades, pero deja redundancia / Mantiene teléfono del alumno repetido / 60 | Propone descomposición coherente y explica tradeoffs / Separa curso, alumno e inscripción / 90 |
| **Total** |  |  | **100 %** |  |  |  |

Estos criterios y valores son un ejemplo para cargar en el formulario, no valores incorporados automáticamente por el Workbench.

## 8. Golden Set del pack

### Para qué sirve

El paso **Golden Set** vincula al pack un conjunto de casos con puntajes humanos para cada clave técnica. El pack necesita entre **3 y 12 casos** completos para que el Golden Set se pueda publicar. Cada caso requiere desafío/contexto, transcripción con mensajes de estudiante y tutor, y un puntaje de 0 a 100 por cada dimensión del pack.

### Elegir, adaptar o crear

- En **Golden Sets listos para este pack**, presioná **Usar este** para elegir un conjunto publicado que ya tenga puntajes para todas las claves del pack.
- En **Golden Sets que podés usar como base**, presioná **Usar como base y adaptar puntajes**. Se crea una nueva versión con los mismos casos; el publicado queda intacto. Luego completás los puntajes para las claves del pack.
- Si no hay conjuntos, el estado vacío ofrece **Nombre del Golden Set** y **Crear Golden Set para este pack**.
- También podés usar **O creá uno nuevo**, completar **Nombre del Golden Set** y presionar **Crear Golden Set**.

### Tabla del selector

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Nombre del Golden Set** | Sí al crear | Nombre descriptivo. | `Casos BD 2025-2 · Exigente` | Debe tener texto no vacío; botones deshabilitados mientras esté vacío o haya una operación ocupada. |
| **Usar este** | Sí, si seleccionás uno listo | Asocia esa versión publicada al pack. | Elegir `Casos BD 2025-2 · Exigente v1`. | Solo aparece en elementos completos para las claves actuales. |
| **Usar como base y adaptar puntajes** | Opcional | Deriva una versión editable del conjunto incompleto. | Adaptar puntajes desde casos genéricos a `modelado`, `consultas_sql`, `integridad`, `normalizacion`. | No altera el Golden Set publicado original. Puede mostrarse **Preparando…** mientras deriva. |
| **Crear Golden Set** / **Crear Golden Set para este pack** | Alternativa a elegir | Crea un borrador con el nombre indicado. | `Casos BD 2025-2 · Exigente`. | Después hay que agregar casos, completar puntajes y publicar el Golden Set para asociarlo. |

### Completar un caso

Al crear o editar un caso se abre **Agregar Caso de Prueba** (el mismo título aparece también al editar). Es un diálogo; se puede salir con **✕**/**Cerrar** o **Cancelar**.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Desafío y aprendizaje esperado** | Sí | Contexto del desafío, nivel y qué querés observar. | `En Bases de datos 2025-2, diseñar tablas para inscripciones y justificar las claves.` | Debe contener texto no vacío. |
| **Copiar prompt para generar conversación** | No | Copia un prompt para generar diálogo ficticio. | Pedir un diálogo sobre una consulta SQL con joins. | Si no copia: **No se pudo copiar automáticamente. Podés seleccionar el texto de ayuda y copiarlo.** |
| **Cargar ejemplo** | No | Carga el diálogo de ejemplo incluido. | Estudiante pide ayuda para encontrar el mayor valor; tutor pregunta qué datos recibe. | Reemplaza el contenido de diálogo actual. |
| **Ver prompt para copiar manualmente** | No | Despliega el prompt. | — | El prompt pide un diálogo ficticio, sin nombres ni datos personales, con formato de rol por línea. |
| **Diálogo generado o conversación para este caso** | Sí | Una línea por mensaje, con prefijo de rol. | `ESTUDIANTE: No sé cómo relacionar las tablas.` / `TUTOR: ¿Qué dato identifica a cada alumno?` | Mínimo dos mensajes, al menos uno de estudiante y uno de tutor; cada mensaje con contenido. Prefijos aceptados: ESTUDIANTE/ALUMNO/STUDENT y TUTOR/BOT/ASISTENTE. Una línea sin prefijo después de un mensaje se agrega al mensaje previo. |
| **Puntajes de referencia del pack**: campo `[clave]:` | Sí por cada dimensión | Puntaje humano para esa clave técnica. | `integridad: 80` | Entero 0–100. Si falta o queda fuera del rango, **Guardar Caso** queda deshabilitado. |
| **Guardar Caso** | Sí | Guarda caso nuevo o cambios al caso elegido. | Guardar caso con puntajes de las cuatro dimensiones. | Requiere desafío, transcripción válida y todos los puntajes completos. |
| **Cancelar** / **Cerrar** | — | Cierra el diálogo sin guardar el formulario. | — | El botón con ícono tiene nombre accesible **Cerrar**. |

Si la transcripción no es válida, el diálogo indica, según el problema: **La línea N debe comenzar con ESTUDIANTE: o TUTOR:.**, **Falta el texto del mensaje en la línea N.**, **Agregá al menos dos mensajes, uno del estudiante y otro del tutor.** o **La conversación debe incluir mensajes del estudiante y del tutor.** Corregí la línea y verificá la **Vista previa · N mensajes** antes de guardar.

En el paso, cada caso se marca **completo** o **faltan puntajes**. **Completar puntajes** abre los casos incompletos; **Editar** permite ajustar uno completo. **Agregar caso** inicia uno nuevo. **Volver a elegir otro** vuelve al selector. **Publicar este Golden Set** solo se habilita con 3–5 casos, borrador y todas las claves puntuadas; al publicarse, queda elegible como Golden Set listo.

## 9. Resumen, publicación y versiones del pack

### Tutorial

1. En **Publicar**, revisá el resumen de `Nombre (clave) — peso N` y **Golden Set elegido**.
2. Si falta algo, usá **Atrás** o seleccioná un paso anterior habilitado.
3. Con dimensiones completas (peso total 100 %) y Golden Set elegido, presioná **Publicar**.
4. El sistema guarda el borrador y luego publica el pack.
5. En un pack ya publicado, el resumen indica **Pack publicado.** y ofrece **Nueva versión**.
6. Para retirar un borrador desde este paso, presioná **Retirar**.

| Rótulo/estado | Significado y validación |
|---|---|
| **Golden Set elegido: [id]** | Identificador de versión asociada; la UI muestra el UUID, no el nombre. |
| **Publicar** | Deshabilitado si no hay Golden Set seleccionado o si está guardando. El paso 1 también debe estar completo; servidor verifica compatibilidad de referencias. |
| **No se pudo publicar: verificá que el Golden Set publicado tenga referencias para todas las claves.** | Falló la publicación/compatibilidad; revisá puntajes de cada caso y claves del pack. |
| **Pack publicado.** | Estado exitoso, versión publicada. |
| **Nueva versión** | Crea y abre otra versión editable; el original publicado se conserva. |
| **Retirar** | Retira el borrador y vuelve al listado. |
| **Guardando…** | Operación de guardado en curso. |

Otros errores del asistente: **No se pudo guardar. Recargá el borrador e intentá nuevamente.**; al crear/retirar versión desde listado, **No se pudo crear una nueva versión del pack. Intentá nuevamente.** o **No se pudo retirar el pack. Intentá nuevamente.** Si el servidor rechaza publicar, revisá que el Golden Set esté publicado y contenga puntajes de todas las claves técnicas usadas por el pack.

## 10. Permisos por rol

En las rutas, componentes y servicios de estas features no hay una comprobación de rol `PROFESSOR`, `PROFESSOR_READ_ONLY`, `GESTOR` o `ADMIN`, ni se ocultan acciones según esos roles. La UI aplica restricciones por estado: por ejemplo, una rúbrica publicada no deja cambiar pesos y un pack no borrador deshabilita cambios de dimensión. El servidor puede aplicar permisos adicionales, pero no se deducen de este código de pantalla; iniciá sesión con el rol habilitado para el entorno y, si una acción devuelve acceso denegado, pedí al administrador del Workbench que verifique tu permiso.

## 11. Observaciones para el equipo

- En el listado de Packs se presenta **Ver calibración** como siguiente acción de un pack publicado listo, aunque las rutas declaradas por `rubric-packs.routes.ts` solo cubren listado y detalle; el destino de esa acción no está resuelto en este componente.
- En la pantalla de rúbricas el modelo incluye `SUPERSEDED`, pero el template aplica estilos/traducción solo a `DRAFT` y `PUBLISHED`; un estado `SUPERSEDED` se mostraría como texto crudo.
- En Packs, `Usar rúbrica publicada` copia la primera rúbrica publicada que devuelve la API, no ofrece un diálogo para elegir entre **Exigente**, **Normal** u otra. Revisá el origen desde el que se creó el pack si hay varias publicadas.
- La pantalla de rúbricas carga un error en el store si falla el listado, pero no lo muestra en el template; la lista podría quedar sin explicación visible ante error de carga.
- En el asistente, las claves duplicadas y el total distinto de 100 tienen aviso, pero los campos incompletos de anclaje no muestran un mensaje individual. El paso **Siguiente** permanece bloqueado hasta completar todo.
- Al publicar un pack se muestra el UUID del Golden Set seleccionado en el resumen, en lugar de su nombre y versión, lo que puede dificultar reconocerlo.
