# 05. Presets y Skills

## Índice

1. [Antes de empezar](#antes-de-empezar)
2. [Presets](#presets)
   1. [Catálogo comunitario](#catálogo-comunitario-de-presets)
   2. [Detalle y clonado](#detalle-y-clonado-de-un-preset)
3. [Skills](#skills-del-evaluador)
   1. [Catálogo Completo](#pestaña-catálogo-completo)
   2. [Crear un skill](#crear-un-skill)
   3. [Panel de detalle](#panel-de-detalle-del-skill)
   4. [Asignación al Curso](#pestaña-asignación-al-curso)
4. [Observaciones para el equipo](#observaciones-para-el-equipo)

## Antes de empezar

Este instructivo describe lo que muestran las pantallas de Presets y Skills del Workbench. Ingresá en `http://localhost:4200` y elegí el curso activo desde el contexto del Workbench. El curso activo se usa al listar Presets, clonarlos y guardar Skills asignados. Si el contexto no tiene curso activo, no vas a poder clonar un Preset al curso.

Los nombres de rúbrica **Exigente** y **Normal** existen en los datos de ejemplo del Workbench. En esta sección no se asigna una rúbrica al preset ni se elige entre esos perfiles: el preset muestra un snapshot de rúbrica y se clona como borrador. **Permisiva** no aparece en los datos de ejemplo inspeccionados; no la tomes como una opción visible garantizada.

La aplicación distingue perfiles de laboratorio `PROFESSOR`, `PROFESSOR_READ_ONLY`, `GESTOR` y `ADMIN`, pero las pantallas y componentes de Presets y Skills no muestran controles condicionales por esos roles. El permiso efectivo puede depender de la respuesta del servidor. Si una operación no está autorizada, revisá el mensaje de error y probá con el perfil habilitado por tu equipo.

## Presets

Un Preset es una plantilla comunitaria que reúne una rúbrica guardada como snapshot y, si está presente, un Golden Set de casos calibrados. Sirve para revisar una combinación ya preparada y clonarla al curso activo como una rúbrica editable. En estas pantallas se puede buscar, filtrar, inspeccionar y clonar; no hay un formulario visible para crear, editar ni activar/publicar un Preset.

### Catálogo comunitario de Presets

**Para qué sirve y cuándo usarlo.** Usá el catálogo para encontrar plantillas por título o descripción y revisar su visibilidad, autor y cantidad de elementos antes de abrirlas o clonarlas.

**Paso a paso**

1. Abrí **Presets** desde la navegación del Workbench. La pantalla se titula **Catálogo Comunitario de Presets** y muestra el identificador del curso activo.
2. Para buscar, escribí palabras en **Buscar por título o descripción...** y presioná **Buscar** o Enter.
3. Acotá lo que ves con **Todos**, **Públicos**, **Del Curso** o **Míos (Privados)**.
4. En una tarjeta, revisá autor, fecha, distintivo de visibilidad, **Dimensiones** y **Casos Calibrados**.
5. Para inspeccionar snapshots, seleccioná la tarjeta. Para crear una copia editable directamente, presioná **Clonar a mi Curso**.
6. El clonado exitoso abre la rúbrica creada en la ruta de edición de rúbricas.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Buscar por título o descripción... | No | Texto para buscar | `Bases de datos` | Se recortan espacios al enviar; no hay límite de caracteres visible en la pantalla. |
| Buscar | No | Ejecuta la búsqueda | Buscar `rúbrica SQL` | La búsqueda recarga desde la primera página. |
| Todos / Públicos / Del Curso / Míos (Privados) | No | Filtro de visibilidad | **Del Curso** | Filtra los resultados ya cargados. El listado pide al servidor el curso activo. |
| Clonar a mi Curso | No | Acción sobre una tarjeta | Clonar una plantilla de Bases de datos | Se deshabilita mientras hay un clonado en curso; requiere preset y curso activo. |

**Qué significan los datos y estados**

- **PUBLIC**: preset público; **COURSE**: asociado a un curso; **PRIVATE**: privado. Se muestra la etiqueta técnica literal.
- **Dimensiones** cuenta las dimensiones incluidas en el snapshot de rúbrica.
- **Casos Calibrados** cuenta casos del snapshot del Golden Set.
- La fecha de tarjeta se presenta como día/mes/año. Un distintivo no indica si el preset está activado: esta vista no tiene un estado de activación.
- Mientras carga aparece **Cargando plantillas comunitarias...**. Si el resultado queda vacío, aparece **No se encontraron presets que coincidan con la búsqueda.**

**Errores frecuentes y solución**

- Si aparece un aviso de error al cargar, comprobá que el fake-gateway esté corriendo y que el curso activo sea válido; volvé a presionar **Buscar**.
- Si no aparece ningún resultado, probá **Todos**, quitá parte del texto buscado o verificá el curso activo.
- Si falla el clonado, verificá que haya un curso activo y que tu perfil tenga permiso. El aviso de éxito tiene la forma `¡Preset clonado exitosamente en el curso como rúbrica "…" (v…)!`; los errores se muestran en el aviso de error de la página.

### Detalle y clonado de un Preset

**Para qué sirve y cuándo usarlo.** Abrí el detalle antes de clonar cuando quieras leer criterios y ejemplos de puntuación, revisar el prompt sugerido o consultar los casos calibrados del Golden Set.

**Paso a paso**

1. En el catálogo, seleccioná la tarjeta del Preset.
2. Revisá título, visibilidad, descripción, autor, fecha y, si aparece, **Curso Asociado**.
3. Leé **Prompt de Usuario Sugerido**, si se muestra.
4. En **Rúbrica Pedagógica Snapshot**, recorré cada dimensión, su criterio, peso y anclas **Bajo**, **Medio** y **Alto** con sus puntajes de referencia.
5. Si hay un **Golden Set Snapshot**, leé cada transcripción y sus **Puntuaciones de Referencia**.
6. Presioná **Clonar Rúbrica al Curso Activo**. Al finalizar, la aplicación abre la rúbrica clonada para continuar editándola.
7. Para volver sin clonar, presioná **← Volver al Catálogo**.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Clonar Rúbrica al Curso Activo | No | Acción de clonado | Clonar un snapshot con dimensiones Autonomía y Claridad | Requiere curso activo; queda deshabilitado si no se puede clonar o mientras clona. |
| ← Volver al Catálogo | No | Regresa al catálogo | Volver para comparar otro preset | No modifica el preset. |

**Qué vas a ver.** Cada dimensión presenta **Peso** como porcentaje y tres anclas con puntaje y conducta esperada. El Golden Set presenta `Caso #`, contexto si existe, roles `STUDENT`/`TUTOR` y puntajes de referencia por dimensión. La operación exitosa informa el nombre y versión de la rúbrica creada; no activa una calibración.

**Errores frecuentes.** Si el detalle no carga, volvé al catálogo y abrilo de nuevo. Si el botón está inhabilitado, revisá que exista un curso activo. Ante un error al clonar, conservá el mensaje visible y pedí ayuda al equipo con el perfil de laboratorio y el curso que estabas usando.

## Skills del Evaluador

Una Skill es una capacidad especializada que aporta instrucciones en Markdown al contexto del evaluador. La página se titula **Skills del Evaluador** y tiene dos pestañas: catálogo y asignación al curso.

### Pestaña Catálogo Completo

**Para qué sirve y cuándo usarla.** Consultá las skills disponibles, filtrá por etiquetas y abrí el detalle para revisar versiones, contenido, estado y acciones de mantenimiento.

**Paso a paso**

1. Abrí **Skills**. Se inicia en **Catálogo Completo (N)**, donde `N` es la cantidad de skills cargadas.
2. Si hay etiquetas, elegí **Todos** o una etiqueta visible para filtrar.
3. Revisá nombre, descripción, etiquetas y estrella de favorito en cada tarjeta.
4. Seleccioná una tarjeta o **Ver versiones y prompts →** para abrir el panel de detalle.
5. Para registrar una nueva capacidad, presioná **+ Nuevo Skill** y seguí la sección [Crear un skill](#crear-un-skill).

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Catálogo Completo (N) | No | Pestaña del catálogo | Abrir el catálogo cuando buscás una skill nueva | `N` representa el tamaño cargado del catálogo. |
| Todos / etiqueta | No | Filtro por etiquetas presentes | Elegir `evaluación` si esa etiqueta aparece | Las etiquetas provienen de las skills cargadas; el filtro no edita ni asigna. |
| + Nuevo Skill | No | Abre el formulario | Crear una guía para consultas SQL | El formulario valida que Nombre y Contenido tengan texto. |

**Qué significan los datos y estados.** La estrella `★` marca una skill que llega como favorita (`isFavorite`). Las etiquetas son chips informativos. El catálogo muestra **Cargando catálogo de skills...** durante la carga inicial y **No se encontraron skills con el filtro seleccionado.** si el filtro no encuentra coincidencias.

**Errores y roles.** La UI no presenta un filtro ni un control para alternar favoritos; tampoco muestra reglas por rol. Si no carga el catálogo, revisá gateway/sesión y repetí la navegación. La autorización de lectura y escritura se confirma en el servidor.

### Crear un skill

**Para qué sirve y cuándo usarlo.** Usá el formulario para incorporar instrucciones reutilizables del evaluador. La clave identificadora no se pide en este formulario; el cliente envía nombre, descripción y contenido, y el identificador se resuelve fuera de esta pantalla.

**Paso a paso**

1. Presioná **+ Nuevo Skill**.
2. Si querés una ayuda para redactar, elegí **Copiar prompt modelo** o **Copiar plantilla JSON**. También podés desplegar **Ver prompt y plantilla** para leer el texto antes de copiarlo.
3. Completá **Nombre de la skill:** con un nombre claro, por ejemplo `Criterio SQL para Bases de datos`.
4. Completá **Descripción Funcional:** con una oración sobre el aporte, por ejemplo `Evalúa consultas SQL priorizando corrección, legibilidad y justificación.`
5. Completá **Contenido (Markdown del prompt del evaluador):** con reglas concretas en Markdown.
6. Presioná **Guardar Skill**. La pantalla cierra el formulario cuando la operación termina correctamente.
7. Si cambiaste de idea, presioná **Cancelar**.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Nombre de la skill: | Sí | Nombre identificable | `Criterio SQL para Bases de datos` | Debe contener al menos un carácter no blanco. Se recortan espacios exteriores al guardar. |
| Descripción Funcional: | No en UI | Qué evalúa o aporta | `Evalúa consultas SQL por corrección, legibilidad y justificación.` | No hay límite visible en el formulario. |
| Contenido (Markdown del prompt del evaluador): | Sí | Instrucciones Markdown para el modelo | Ver ejemplo completo abajo | Debe contener al menos un carácter no blanco; contenido excesivo o rechazado puede ser rechazado por el servidor. |
| Copiar prompt modelo | No | Copia una guía JSON para pedir una propuesta a una IA | Usarlo para redactar una skill sobre normalización | Depende del permiso del navegador para acceder al portapapeles. |
| Copiar plantilla JSON | No | Copia un ejemplo JSON con `name`, `description` y `content_markdown` | Copiar y adaptar el ejemplo de tutoría socrática | Es una ayuda de texto; revisá el contenido antes de pegarlo. |
| Guardar Skill | No | Envía el formulario | Guardar `Criterio SQL para Bases de datos` | Se deshabilita si Nombre o Contenido están vacíos. La clave no se ingresa acá. |
| Cancelar | No | Cierra el formulario | Salir sin guardar | No envía el contenido. |

**Ejemplo completo de Contenido (Markdown del prompt del evaluador)**

```markdown
### Propósito
Evaluar las consultas SQL que producen estudiantes de Bases de datos 2025-2.

### Criterios
- Verificá que la consulta responda al enunciado y use tablas y columnas pertinentes.
- Revisá filtros, JOIN, agrupamientos y ordenamiento cuando correspondan.
- Considerá correcta una solución equivalente aunque use una forma SQL distinta.
- Valorá que el estudiante explique por qué eligió esa consulta.

### Forma de respuesta
- Señalá primero un acierto concreto y después una mejora prioritaria.
- Si falta contexto, hacé una pregunta breve antes de inferir el esquema.
- Proponé una pista o una consulta parcial; no entregues la solución completa de entrada.

### Límites
- No inventes tablas, datos ni requisitos que no estén en el enunciado.
- No incluyas datos personales en la devolución.
```

**Resultado y errores.** Tras guardar, la skill se vuelve a cargar en el catálogo. Al copiar con éxito aparece **Copiado. Revisá la propuesta y pegá cada campo en el formulario.**; si el portapapeles no está disponible aparece **No se pudo copiar automáticamente; podés seleccionar el texto de ayuda y copiarlo.** Si guardar falla, la UI general puede presentar un problema del servidor: `SKILL_CONTENT_REJECTED` indica que la sanitización no aceptó el contenido (por ejemplo, HTML, imágenes o enlaces no permitidos); `SKILL_CONTENT_TOO_LARGE` indica que hay que reducirlo; `VALIDATION_ERROR` indica revisar los campos.

### Panel de detalle del Skill

**Para qué sirve y cuándo usarlo.** El panel permite inspeccionar versiones y contenido, crear otra versión, cambiar metadata, clonar la skill o una versión, y transicionar versiones con motivo de auditoría.

**Paso a paso: revisar y mantener**

1. En **Catálogo Completo**, abrí una tarjeta.
2. Leé la clave mostrada arriba, nombre, descripción y etiquetas.
3. En **Versiones del Skill**, revisá número (`vN`), estado y **Contenido de la versión**.
4. Para redactar una revisión, presioná **+ Nueva Versión**, completá **Contenido Markdown de la versión:** y elegí **Guardar Nueva Versión**. Para descartar, elegí **Cancelar**.
5. Para cambiar metadata, presioná **Editar metadata**; completá **Nombre:**, **Descripción:** y **Visibilidad:**, y elegí **Guardar** o **Cancelar**.
6. Para clonar la skill completa, presioná **Clonar**, completá **Nueva clave:** y **Nuevo nombre:**, y presioná **Clonar**. Cancelá para cerrar sin enviar.
7. Para clonar una versión, elegí **Clonar versión** junto a esa versión, editá **Clonar versión vN a nueva clave:** si hace falta y elegí **Confirmar Clonado** o **Cancelar**.
8. Para cambiar el estado, completá primero **Motivo de la transición (auditoría):**. Según el estado, elegí **Publicar (Disponible)**, **Suspender**, **Archivar** o **Reactivar**.
9. Cerrá el panel con **✕**, **Cerrar** (nombre accesible) o haciendo clic en el fondo oscuro.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Editar metadata | No | Abre edición | Cambiar descripción para el curso 2025-2 | Sin validación visible de rol. |
| Nombre: | No | Nuevo nombre | `Criterio SQL para Bases de datos` | Vacío se omite; no se muestra límite. |
| Descripción: | No | Nueva descripción | `Revisa consultas SQL con criterios pedagógicos.` | El formulario inicia vacío; valor vacío se omite, no conserva automáticamente el texto anterior. |
| Visibilidad: | No | **Privada** o **Pública** | **Privada** para una adaptación docente | La UI inicia en Privada; opciones exactas: `PRIVATE` y `PUBLIC`. |
| Guardar / Cancelar | No | Envía o cierra edición | Guardar una descripción revisada | Guardar envía los campos no vacíos y visibilidad seleccionada. |
| Clonar | No | Abre formulario de clonado (el mismo rótulo aparece para confirmar) | Clonar una skill pública para adaptar criterios | Para confirmar, la clave y el nombre deben tener texto. |
| Nueva clave: | Sí al clonar | Clave destino | `sql-bases-datos-2025-2` | Texto no vacío; el panel no muestra validación de formato. |
| Nuevo nombre: | Sí al clonar | Nombre de la copia | `Criterio SQL — comisión tarde` | Texto no vacío. |
| + Nueva Versión | No | Abre editor Markdown | Revisar la versión para incluir normalización | La versión se guarda como una nueva revisión inmutable. |
| Contenido Markdown de la versión: | Sí al guardar versión | Instrucciones completas de esa versión | El ejemplo de SQL de la sección anterior | Guardar se deshabilita si está vacío. |
| Guardar Nueva Versión / Cancelar | No | Confirma o descarta | Guardar una corrección pedagógica | Tras guardar, la lista de versiones se vuelve a consultar. |
| Motivo de la transición (auditoría): | Sí para transición | Razón breve | `Revisión editorial aprobada para Bases de datos 2025-2` | Los botones de transición quedan deshabilitados si el texto está vacío. |
| Publicar (Disponible) | No | Lleva una versión en revisión a disponible | Publicar v2 aprobada | Solo aparece en `UNDER_REVIEW`. |
| Suspender / Archivar | No | Cambia una versión disponible | Suspender temporalmente v1; archivar una obsoleta | Solo aparece en `AVAILABLE`; requiere motivo. |
| Reactivar | No | Devuelve una suspendida a disponible | Reactivar tras corregir el contenido | Solo aparece en `SUSPENDED`; requiere motivo. |
| Clonar versión | No | Abre destino para esa versión | Separar una versión pública para adaptarla | Disponible para cada versión listada. |
| Clonar versión vN a nueva clave: | Sí al confirmar | Clave para el destino | `sql-bases-datos-v2-adaptada` | Se propone una clave inicial automáticamente; no se ve validación de formato. |
| Confirmar Clonado / Cancelar | No | Envía o descarta | Confirmar la copia de v2 | Confirmar se deshabilita si clave destino está vacía. |

**Estados y resultados**

- `UNDER_REVIEW`: revisión pendiente; ofrece **Publicar (Disponible)**.
- `AVAILABLE`: disponible; ofrece **Suspender** y **Archivar**.
- `SUSPENDED`: suspendida; ofrece **Reactivar**.
- `ARCHIVED` y `DISABLED` se dibujan con estilo de estado discontinuado y no ofrecen transición en este panel.
- `SECURITY_FAILED` forma parte del modelo de estados, pero la plantilla no le asigna una acción específica.
- `v1`, `v2`, etc. identifican versiones. Cada tarjeta muestra el Markdown y estado de esa versión.
- La estrella `★` en el catálogo identifica `isFavorite`; el panel no tiene botón para cambiar favorito aunque la API de datos define una operación para ello.
- Las etiquetas solo aparecen como chips del catálogo/detalle; no hay en este panel un control para editarlas.

**Errores y permisos.** Si una transición no se habilita, ingresá un motivo. Ante conflicto de edición, volvé a abrir el panel para obtener la metadata actual y reintentá. Si falla una operación, revisá el aviso del Workbench; la pantalla no traduce localmente todos los errores del panel. Los roles no se diferencian en esta UI.

### Pestaña Asignación al Curso

**Para qué sirve y cuándo usarla.** Elegí qué skills están activas para el curso del contexto. Usala después de revisar el catálogo y antes de una calibración que deba contar con esas instrucciones.

**Paso a paso**

1. Abrí la pestaña **Asignación al Curso**.
2. Revisá las skills listadas con nombre, clave y descripción. Las que ya están activas para el curso aparecen marcadas.
3. Marcá o desmarcá la casilla de cada skill. Por ejemplo, para Bases de datos 2025-2 podés seleccionar `Criterio SQL para Bases de datos`.
4. Observá el estimado de contexto, si está disponible. Si excede el límite, reducí la selección.
5. Presioná **Guardar Asignaciones del Curso**.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Casilla de cada skill | No; selección libre | Marcar para incluir o desmarcar para quitar | Marcar `Criterio SQL para Bases de datos` | Si no hay skills en el catálogo se muestra **No hay skills disponibles en el catálogo.** |
| Guardar Asignaciones del Curso | No | Guarda la selección activa | Guardar una skill de SQL para el curso activo | La página usa el ID de curso del contexto. No muestra validación local del límite de tokens antes de guardar. |

**Estimación de tokens/contexto.** El distintivo muestra `estimatedTokens` (**tokens estimados**), cantidad seleccionada (**N skills**) y `limitTokens` (**disponibles**). Si el distintivo cambia a estilo de advertencia (`withinLimit` falso), la estimación supera el presupuesto informado. El cálculo se dispara al cambiar la selección y estima cada skill usando su descripción como componente; el modelo solicitado es `unknown`, por lo que `exactTokenizer` puede indicar si se usó tokenizador exacto. No interpretes la estimación como conteo exacto del prompt completo.

**Resultado, errores y permisos.** Al guardar, las asignaciones se vuelven a cargar y las casillas reflejan las skills activas. Si no aparece el distintivo, el estimado puede no estar disponible todavía. Si la lista está vacía, volvé a **Catálogo Completo** y confirmá que haya skills registradas; verificá también el curso activo. La UI no presenta permisos por rol; el servidor puede rechazar guardar según el perfil.

## Observaciones para el equipo

- **Presets:** aunque el modelo y servicio de datos incluyen `publishPreset`, no hay pantalla, formulario ni ruta de UI para crear/publicar o editar un Preset en esta sección. Tampoco hay acción de activación. Por eso el instructivo solo describe exploración, detalle y clonado.
- **Presets:** el filtro **Míos (Privados)** se implementa como filtro `PRIVATE` sobre la lista cargada; el código no verifica propiedad/autoria para etiquetarlo como “Míos”. El listado también solicita al backend el curso activo y el filtrado de visibilidad ocurre en cliente.
- **Skills, creación:** la petición de alta contiene `name`, `description` y `contentMarkdown`, sin `skillKey`. La UI no muestra la clave autogenerada como resultado inmediato; el panel de detalle posterior sí presenta `skillKey`.
- **Skills, favorito:** el catálogo muestra estrella si `isFavorite` viene verdadero, y el servicio tiene `setFavorite`, pero no hay botón/acción en la plantilla ni método de store para modificarlo.
- **Skills, metadata:** al abrir edición, **Descripción:** se inicializa vacía en lugar de la descripción actual. Además, **Visibilidad:** arranca en **Privada** aun cuando no se leyó la visibilidad vigente. Guardar puede enviar esos valores y reemplazar metadata de forma inesperada.
- **Skills, versiones:** la lista de versiones renderiza el estado y contenido. La creación de una versión no muestra estado inicial esperado ni un mensaje de éxito local; confirmá el estado al volver a consultar la tarjeta.
- **Roles:** las cuatro personas/roles existen en el selector global de laboratorio, pero estos componentes no condicionan acciones a esos roles. El acceso efectivo es responsabilidad del backend y puede variar según el endpoint.
- **Ejemplos de dominio:** `Exigente` y `Normal` aparecen como rúbricas en fixtures, pero la UI de Presets muestra el título del preset y snapshots, no selector de perfiles. `Permisiva` no se encontró en esos fixtures; queda como ejemplo del dominio solicitado, no como opción comprobada en estas pantallas.
