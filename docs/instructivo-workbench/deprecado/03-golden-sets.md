# Golden Sets del curso

> Guía de uso para docentes. La pantalla está en **Golden Sets** dentro del Workbench (`http://localhost:4200`). El curso activo del Workbench determina qué sets se muestran.

## Índice

1. [Qué es un Golden Set](#qué-es-un-golden-set)
2. [Listado y búsqueda](#listado-y-búsqueda)
3. [Crear y editar un borrador](#crear-y-editar-un-borrador)
4. [Agregar o corregir un caso](#agregar-o-corregir-un-caso)
5. [Publicar y versionar](#publicar-y-versionar)
6. [Importar casos en lote](#importar-casos-en-lote)
7. [Minería de interacciones](#minería-de-interacciones)
8. [Permisos por rol](#permisos-por-rol)
9. [Errores frecuentes](#errores-frecuentes)
10. [Observaciones para el equipo](#observaciones-para-el-equipo)

## Qué es un Golden Set

Es un conjunto de conversaciones de ejemplo con puntajes de referencia asignados por una persona docente. Sirve para calibrar y comparar la evaluación de modelos. Cada caso combina el contexto del desafío, mensajes de estudiante y tutor, y cinco puntajes: **Autonomía**, **Claridad**, **Límites**, **Eficiencia** y **Progresión**.

Los puntajes son referencias humanas entre 0 y 100; no son una nota automática para estudiantes. Podés usar un desafío de **Bases de datos 2025-2** como contexto en el texto del caso. Las rúbricas **Exigente**, **Normal** y **Permisiva** se administran en la sección Rúbricas; esta pantalla no permite elegir una de ellas ni muestra una asociación entre un Golden Set y una rúbrica. No interpretes los puntajes de este formulario como selección de una de esas rúbricas.

## Listado y búsqueda

### Para qué sirve y cuándo usarlo

El listado agrupa las versiones de cada Golden Set, permite localizar sets por nombre y filtrar por estado. Usalo para abrir un set existente o comenzar un borrador. La ruta de la sección es `/golden-sets`.

### Paso a paso

1. Abrí **Golden Sets** desde la navegación del Workbench.
2. Para buscar, escribí parte del nombre en **Buscar Golden Set**.
3. Para filtrar, elegí **Todos los estados**, **Publicados** o **Borradores**.
4. Revisá el grupo por nombre y elegí la tarjeta deseada con clic o teclado (Enter o espacio). La tarjeta abre **Abrir editor y casos**.
5. Para crear uno, elegí **+ Nuevo Borrador de Golden Set** y seguí [Crear y editar un borrador](#crear-y-editar-un-borrador).

### Campos y controles

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Buscar Golden Set | No | Texto que aparezca en el nombre | `Bases de datos 2025-2` | Busca por coincidencia parcial, sin distinguir mayúsculas; no busca en el contenido de los casos. |
| Todos los estados / Publicados / Borradores | No | Estado a mostrar | `Borradores` | El filtro se aplica en el navegador. |

### Qué muestra

- **Versión**: número de versión, por ejemplo `Versión 1`.
- **casos**: cantidad de casos que contiene esa versión.
- **Borrador editable** / **DRAFT**: versión aún editable.
- **Versión publicada** / **PUBLISHED**: versión publicada, que el editor presenta como inmutable.
- Fecha de **Última modificación** y **Responsable** cuando la API entrega esos datos. En las tarjetas, responsable se muestra como los primeros ocho caracteres de su identificador.
- Si no hay resultados, se muestra `No hay Golden Sets en este curso. Podés crear un borrador o minar interacciones abajo.`

La agrupación muestra primero la versión de número más alto. La versión publicada no tiene una acción visible de edición.

## Crear y editar un borrador

### Para qué sirve y cuándo usarlo

El borrador es el espacio para reunir y ajustar de tres a cinco casos antes de publicar. Cada versión es independiente. Usalo cuando necesites armar un set nuevo desde cero.

### Paso a paso

1. En el listado, elegí **+ Nuevo Borrador de Golden Set**.
2. En **Nombre del Golden Set (ej. Casos de recursión y edge-cases)...**, escribí un nombre descriptivo. Por ejemplo: `Bases de datos 2025-2 · consultas y normalización`.
3. Elegí **Crear Borrador**. Para salir sin crear, elegí **Cancelar**.
4. Se abre el editor del borrador recién creado.
5. Elegí **+ Agregar Caso Manual** o **Importar Lote**. Completá entre tres y cinco casos antes de publicar.

### Campos

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Nombre del Golden Set (ej. Casos de recursión y edge-cases)... | Sí | Nombre que permita reconocer tema y cohorte | `Bases de datos 2025-2 · consultas y normalización` | No puede quedar vacío ni contener solo espacios; el botón queda deshabilitado en ese caso. No se muestra un máximo de caracteres en el formulario. |

### Qué muestra el editor

El encabezado muestra el nombre, `vN` y estado (`DRAFT` o `PUBLISHED`). **Casos de Prueba (N)** informa cuántos casos hay. Cada tarjeta muestra `Caso #N`, el origen (`manual` si no hay fuente), la transcripción y **Puntajes de Referencia** por dimensión.

### Versionado

El servicio de datos conoce operaciones para copiar una base y crear la versión siguiente, pero el editor de esta pantalla no ofrece botones para ninguna. Por lo tanto, desde esta interfaz no hay un paso a paso disponible para versionar una publicación. Consultá [Observaciones para el equipo](#observaciones-para-el-equipo).

## Agregar o corregir un caso

### Para qué sirve y cuándo usarlo

Un caso representa una conversación ficticia o seleccionada para un desafío y la valoración de referencia que una persona docente asigna a la respuesta del tutor. Podés agregarlo manualmente y luego usar **Editar referencias** en su tarjeta para corregirlo mientras el set siga en borrador.

### Paso a paso

1. En el editor de un borrador, elegí **+ Agregar Caso Manual**. Para un caso ya guardado, elegí **Editar referencias** en su tarjeta.
2. En **Desafío y aprendizaje esperado**, describí el ejercicio, nivel y aprendizaje a observar. Ejemplo: `Bases de datos 2025-2: el estudiante debe explicar por qué una consulta con JOIN duplica filas y proponer cómo verificar la cardinalidad. Nivel inicial; observar razonamiento sobre claves y relaciones.`
3. En **Diálogo generado o conversación para este caso**, escribí cada turno en una línea como `ESTUDIANTE: ...` y `TUTOR: ...`. También se aceptan `ALUMNO`, `STUDENT`, `BOT` y `ASISTENTE`. Debe haber al menos un mensaje de cada rol y dos mensajes en total.
4. Opcionalmente, elegí **Copiar prompt para generar conversación** y pegá ese prompt en tu herramienta de IA; o **Cargar ejemplo** para ver el formato. También podés abrir **Ver prompt para copiar manualmente**. Revisá y adaptá todo el diálogo antes de guardarlo.
5. Comprobá la **Vista previa · N mensajes** y asigná los cinco puntajes.
6. Elegí **Guardar Caso**. Para abandonar cambios, elegí **Cancelar** o el botón de cierre (✕).

### Campos del caso

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Desafío y aprendizaje esperado | Sí | Enunciado y objetivo pedagógico | `Bases de datos 2025-2: detectar una relación 1:N y explicar su efecto en un JOIN.` | No puede quedar vacío ni tener solo espacios. No se indica un máximo de caracteres. |
| Diálogo generado o conversación para este caso | Sí | Turnos en líneas con rol, dos puntos y texto | Ver el ejemplo completo debajo. | Mínimo dos mensajes, incluyendo al menos uno de estudiante y uno de tutor. Cada turno debe tener texto. Un renglón sin prefijo después del primero se agrega al mensaje anterior. |
| Autonomía | Sí | Puntaje docente | `80` | Número entero entre 0 y 100; control deslizante. Valor inicial: 80. |
| Claridad | Sí | Puntaje docente | `85` | Número entero entre 0 y 100; control deslizante. Valor inicial: 80. |
| Límites | Sí | Puntaje docente sobre si el tutor respeta límites y no resuelve todo | `95` | Número entero entre 0 y 100; control deslizante. Valor inicial: 90. |
| Eficiencia | Sí | Puntaje docente | `80` | Número entero entre 0 y 100; control deslizante. Valor inicial: 75. |
| Progresión | Sí | Puntaje docente | `90` | Número entero entre 0 y 100; control deslizante. Valor inicial: 80. |

La aplicación completa `author` con la persona activa de la sesión y conserva ciertos datos internos si estás editando. No hay un campo visible para autor, justificación individual de puntajes o rúbrica aplicada.

### Ejemplo completo de diálogo

```text
ESTUDIANTE: En Bases de datos 2025-2 mi consulta con JOIN devuelve dos filas por cada cliente. ¿Está mal la consulta?
TUTOR: Puede depender de la relación entre las tablas. ¿Qué clave conecta cliente con pedido y cuántos pedidos puede tener cada cliente?
ESTUDIANTE: Uso cliente.id con pedido.cliente_id; un cliente puede tener varios pedidos.
TUTOR: Entonces la repetición puede representar varios pedidos. ¿Qué resultado querés obtener: una fila por cliente o una por pedido?
ESTUDIANTE: Una por cliente, pero necesito contar sus pedidos.
TUTOR: ¿Qué función de agregación podrías aplicar y qué otra cláusula necesitarías para agrupar por cliente?
```

Una asignación posible para este caso: Autonomía 80, Claridad 85, Límites 95, Eficiencia 80 y Progresión 90. Son valores ilustrativos: definí la referencia según el criterio docente que estés usando.

### Resultado y estados

Al guardar, el diálogo se cierra y el caso aparece en la lista con su transcripción y los puntajes. `Caso #1` es el orden visible (la numeración empieza en 1). La sección muestra la fuente informada, o `manual` si no hay una. Para modificarlo, usá **Editar referencias**; solo se muestra esa acción dentro de la rama visual de borrador.

## Publicar y versionar

### Publicación

Publicar convierte la versión en una referencia inmutable. Usalo cuando ya revisaste todos sus casos y puntajes.

1. En el editor, verificá el encabezado `DRAFT` y el conteo de **Casos de Prueba**.
2. Confirmá que haya entre **3 y 12 casos**, inclusive.
3. Elegí **Publicar Golden Set**.
4. La pantalla recarga el detalle y la lista después de la respuesta del servidor. El estado esperado pasa a `PUBLISHED`.

| Control | Obligatorio | Qué hacer | Ejemplo | Límite/validación |
|---|---|---|---|---|
| Publicar Golden Set | Sí para publicar | Activarlo luego de revisar los casos | Publicar el set de Bases de datos 2025-2 con cuatro casos | Está deshabilitado con menos de 3 o más de 12 casos. El mensaje indica: `Se requieren estrictamente entre 3 y 5 casos para poder publicarlo.` |

La publicación no se habilita por completar una rúbrica Exigente, Normal o Permisiva: la condición visible en el editor es únicamente la cantidad de casos. El servicio backend puede aplicar controles adicionales y mostrar un error global.

### Versiones publicadas

El listado agrupa versiones de una familia y muestra la más reciente primero. La API del Workbench contempla la operación de crear una versión siguiente desde una publicada, pero el botón no está incluido en la pantalla actual. No hay una acción visible para editar o duplicar una versión publicada.

## Importar casos en lote

### Para qué sirve y cuándo usarlo

Permite pegar un arreglo de casos en JSON en vez de cargar cada conversación una por una. Está disponible solo en borradores. Es útil si preparaste varios casos para **Bases de datos 2025-2** o generaste una estructura JSON que luego revisaste.

### Paso a paso

1. En el editor del borrador, elegí **Importar Lote**.
2. Opcionalmente, elegí **Copiar prompt modelo** para copiar instrucciones de generación, **Copiar plantilla JSON** para copiar el ejemplo, o **Usar plantilla aquí** para cargar el ejemplo en el campo. También podés desplegar **Ver texto para copiar manualmente**.
3. Pegá el arreglo en **Contenido JSON:**. El formato debe cumplir los campos requeridos explicados arriba del formulario.
4. Elegí **Validar y Enviar Lote**.
5. Si la validación termina en estado `READY`, la aplicación confirma el lote y cierra el diálogo. Si no queda listo, aparece el estado recibido y el mensaje para corregir filas.
6. Elegí **Cancelar** o ✕ para cerrar sin enviar.

### Campos JSON requeridos

| Rótulo/campo | Obligatorio | Qué escribir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Contenido JSON: | Sí | Un arreglo JSON de casos; también se acepta un objeto con propiedad `rows` o un objeto de caso individual | La plantilla contiene un arreglo con un caso | Debe ser JSON válido y contener al menos una fila. El proceso puede rechazar estructuras o valores al validar el lote. |
| `transcript` | Sí por caso | Arreglo con objetos `{ "role", "content" }` | `[{"role":"STUDENT","content":"¿Por qué duplica filas?"},{"role":"TUTOR","content":"¿Cuántos pedidos puede tener un cliente?"}]` | Roles exactos en mayúscula: `STUDENT` o `TUTOR`; `content` con texto. |
| `challengeContext.statement` | Sí por caso | Enunciado y aprendizaje a observar | `Bases de datos 2025-2: analizar una relación cliente-pedido.` | Texto no vacío. |
| `author` | Sí por caso | Identificador o nombre de autor | `docente-bd-2025-2` | Texto no vacío. |
| `reference_scores` | Sí por caso | Cinco puntajes enteros, uno por dimensión | `{"AUTONOMY":80,"CLARITY":85,"PROGRESSION":90,"COMPLIANCE":95,"EFFICIENCY":80}` | `AUTONOMY`, `CLARITY`, `PROGRESSION`, `COMPLIANCE`, `EFFICIENCY`; cada valor entero entre 0 y 100. |
| `score_justifications` | No indicada como obligatoria en el texto de ayuda | Justificación por dimensión | `{"CLARITY":"La pregunta del tutor es concreta."}` | El prompt modelo la solicita; la ayuda de validación no la enumera como requisito. |

Plantilla completa de ejemplo (un caso; para publicar el borrador completá tres a cinco):

```json
[
  {
    "transcript": [
      { "role": "STUDENT", "content": "En Bases de datos 2025-2, ¿por qué mi JOIN repite clientes?" },
      { "role": "TUTOR", "content": "¿Cuántos pedidos puede tener un cliente según el modelo?" },
      { "role": "STUDENT", "content": "Varios; quiero contar pedidos por cliente." },
      { "role": "TUTOR", "content": "¿Qué agrupación y función de conteo te servirían?" }
    ],
    "challengeContext": { "statement": "Explicar una relación 1:N y contar pedidos por cliente." },
    "author": "docente-bd-2025-2",
    "reference_scores": {
      "AUTONOMY": 80,
      "CLARITY": 85,
      "PROGRESSION": 90,
      "COMPLIANCE": 95,
      "EFFICIENCY": 80
    },
    "score_justifications": {
      "AUTONOMY": "Pregunta para que el estudiante razone.",
      "CLARITY": "La orientación es concreta.",
      "PROGRESSION": "Avanza desde el modelo hasta la consulta.",
      "COMPLIANCE": "No entrega la consulta resuelta.",
      "EFFICIENCY": "Se mantiene enfocada en el problema."
    }
  }
]
```

### Estados y mensajes de importación

- **DRAFT**: lote en preparación.
- **VALIDATING**: lote en validación.
- **READY**: validación aprobada; la pantalla intenta confirmar el lote.
- **COMMITTED**: lote confirmado (estado del modelo/API, no se muestra como badge en el editor).
- **FAILED**: validación fallida.
- Si no queda `READY`, aparece `El lote quedó en estado [estado]. Corregí las filas y volvé a intentar.`
- Si el navegador no puede crear una clave para la operación, aparece `El navegador no pudo generar una clave de idempotencia.` Probá con un navegador actualizado y habilitado para la aplicación.

No existe botón de exportación ni descarga en la pantalla de Golden Sets.

## Minería de interacciones

### Para qué sirve y cuándo usarlo

Al pie del listado, **Minería de Interacciones de Tutoría** presenta interacciones elegibles del curso para convertir una en un caso inicial. Usalo si hay una consulta real de tutoría que conviene conservar como ejemplo.

1. Revisá el desafío y el resumen de la interacción elegible.
2. Elegí **Promover a Caso**.
3. La pantalla crea un borrador llamado `Golden Set - Minería Desafío [nombre del desafío]`, incorpora el resumen como mensaje de estudiante y una orientación fija como mensaje de tutor, completa puntajes iniciales y abre el editor.
4. Revisá y completá los casos restantes hasta tener entre tres y cinco; después publicá si corresponde.

| Rótulo | Obligatorio | Qué hacer | Ejemplo | Límite/validación |
|---|---|---|---|---|
| Promover a Caso | No; requiere una interacción visible | Elegir para crear un nuevo borrador y caso | Promover una interacción sobre JOIN duplicado | La pantalla no permite elegir un borrador existente. No se informa un diálogo de confirmación. |

**N interacciones elegibles** es la cantidad de filas que el servicio devolvió. Si el número es 0, la pantalla indica `No hay interacciones elegibles registradas en este curso.` Los puntajes iniciales se cargan como valores de referencia; revisalos en el editor.

## Permisos por rol

La interfaz de Golden Sets no oculta controles por rol. El servidor exige identidad docente para consultar y una membresía con permiso de modificación para crear, cambiar casos, publicar o copiar. En el Workbench local están definidos los perfiles `PROFESSOR`, `PROFESSOR_READ_ONLY`, `GESTOR` y `ADMIN`; el código del cliente de Golden Sets no implementa una matriz de permisos propia para esos nombres. En la práctica, **PROFESSOR_READ_ONLY** puede encontrarse con un error al intentar modificar; las autorizaciones finales dependen de identidad y membresía del curso. Si aparece un error de acceso, pedí al administrador que revise tu perfil y pertenencia al curso.

| Perfil | Qué se puede afirmar desde el código |
|---|---|
| PROFESSOR | La UI muestra acciones de edición; el servidor requiere autorización de modificación en el curso para mutar. |
| PROFESSOR_READ_ONLY | La UI no oculta botones; la modificación puede ser rechazada por el control de membresía. |
| GESTOR | La UI no distingue este rol; el backend lo reconoce como identidad docente y aún verifica el permiso del curso. |
| ADMIN | La UI no distingue este rol; el backend reconoce el rol, pero las mutaciones de curso igualmente pasan por autorización de curso. |

## Errores frecuentes

| Mensaje o situación | Qué significa | Cómo resolverlo |
|---|---|---|
| `La línea N debe comenzar con ESTUDIANTE: o TUTOR:.` | El primer turno útil no tiene etiqueta reconocible. | Empezá cada turno con `ESTUDIANTE:`, `ALUMNO:`, `STUDENT:`, `TUTOR:`, `BOT:` o `ASISTENTE:`. |
| `Falta el texto del mensaje en la línea N.` | Hay una etiqueta de hablante sin contenido. | Agregá texto después de los dos puntos. |
| `Agregá al menos dos mensajes, uno del estudiante y otro del tutor.` | Hay menos de dos turnos válidos. | Agregá un turno de estudiante y otro de tutor. |
| `La conversación debe incluir mensajes del estudiante y del tutor.` | Todos los turnos quedaron asociados al mismo rol. | Revisá las etiquetas y asegurate de incluir ambos roles. |
| `Guardar Caso` está deshabilitado | Falta contexto, la conversación tiene errores o no alcanza los requisitos de puntajes. | Completá **Desafío y aprendizaje esperado**, corregí el diálogo y asigná todos los puntajes requeridos. |
| `Requisito de publicación... Se requieren estrictamente entre 3 y 5 casos...` | El número de casos no está en el rango permitido. | Agregá casos hasta llegar a 3, o revisá el set si tiene más de 12. |
| `JSON inválido: ...` | El contenido no se puede interpretar como JSON. | Usá **Usar plantilla aquí** y reemplazá los textos sin borrar comillas, comas ni corchetes. |
| `El JSON debe contener un arreglo de casos no vacío` | El JSON no es un arreglo, o el arreglo está vacío. | Pegá al menos un caso dentro de `[...]`. |
| `El lote quedó en estado ...` | El backend no dejó el lote listo para confirmar. | Revisá propiedades, roles y puntajes de cada fila; corregí y volvé a enviar. |
| `El navegador no pudo generar una clave de idempotencia.` | El navegador no pudo crear la clave que identifica el envío. | Probá con un navegador actualizado y habilitado para la aplicación. |
| No hay interacción elegible | El servidor devolvió una lista vacía o hubo un error de carga, que el cliente también convierte en lista vacía. | Probá recargar; si sigue igual, consultá si el curso tiene interacciones elegibles. |
| Error de acceso o servidor | La petición fue rechazada o no pudo completarse. Los errores globales se muestran en el banner RFC 7807 del Workbench. | Revisá sesión y curso activo; ante 403 pedí revisión de permisos, y ante 5xx intentá de nuevo más tarde. |

## Observaciones para el equipo

- No hay flujo visible para crear la versión siguiente ni para exportar. Aunque el servicio cliente define rutas para `next-version` y otras operaciones, la pantalla no proporciona botones para ejecutarlas.
- La ventana de caso conserva el título **Agregar Caso de Prueba** también al editar, y el botón **Editar referencias** sugiere una edición limitada, aunque el formulario vuelve a guardar contexto y transcripción además de puntajes.
- El editor del caso tiene una rama para puntajes de dimensiones personalizadas, pero la pantalla padre no le pasa claves de dimensión. En el flujo visible actual se presentan las cinco dimensiones estándar.
- La creación manual valida conversación y contexto en el cliente. En cambio, el lote valida el JSON sintáctico antes de enviarlo y depende de la respuesta del servidor para validar campos y puntajes.
- La llamada de minería convierte errores de carga en una lista vacía; para el usuario, una falla de red puede parecer simplemente ausencia de interacciones.
- La ayuda de importación habla de cinco dimensiones en `reference_scores`, mientras el diálogo manual muestra **Límites** y el modelo usa `COMPLIANCE`. Para el JSON, usá la clave exacta `COMPLIANCE`.
