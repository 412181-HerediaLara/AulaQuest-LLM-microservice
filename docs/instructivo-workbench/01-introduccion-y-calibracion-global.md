# Workbench LLM: introducción y Calibración Global

## Índice

1. [Qué es el Workbench y cómo empezar](#1-qué-es-el-workbench-y-cómo-empezar)
2. [Barra lateral y navegación](#2-barra-lateral-y-navegación)
3. [Sesión de trabajo](#3-sesión-de-trabajo)
4. [Calibración Global: asistente de cuatro pasos](#4-calibración-global-asistente-de-cuatro-pasos)
   1. [Paso 1: Rúbrica](#paso-1-rúbrica)
   2. [Paso 2: Golden Set](#paso-2-golden-set)
   3. [Paso 3: Skills](#paso-3-skills)
   4. [Paso 4: Revisión](#paso-4-revisión)
5. [Qué ocurre al iniciar la corrida](#5-qué-ocurre-al-iniciar-la-corrida)
6. [Permisos por rol](#6-permisos-por-rol)
7. [Errores frecuentes y cómo resolverlos](#7-errores-frecuentes-y-cómo-resolverlos)
8. [Observaciones para el equipo](#8-observaciones-para-el-equipo)

## 1. Qué es el Workbench y cómo empezar

El Workbench LLM es la herramienta para preparar y revisar la evaluación del asistente de un curso. El flujo general del producto es: definir una **rúbrica** (criterios y pesos), preparar un **Golden Set** (casos de prueba con puntajes de referencia del equipo docente), configurar **skills** (instrucciones adicionales), ejecutar una **calibración** contra esos casos y luego **revisar** los resultados antes de activar o ajustar la calibración. Esta guía cubre la entrada al Workbench, la sesión de trabajo y el asistente de Calibración Global.

Para abrir la aplicación local, entrá a [http://localhost:4200](http://localhost:4200). El Workbench es una aplicación Angular que se comunica con el fake Gateway local cuando está en modo `LIVE`.

1. En la barra lateral, elegí la persona de prueba en **Sesión de laboratorio**.
2. En modo `LIVE`, elegí el curso/cohorte en **Curso**.
3. Confirmá el modo de datos y entrá a **Calibración**.
4. Completá **Rúbrica**, **Golden Set**, **Skills** y **Revisión**.
5. En la revisión, iniciá la corrida. El Workbench te lleva a su pantalla de seguimiento.

El contexto de modo y curso se recuerda en la sesión del navegador. La persona elegida se recuerda entre recargas y se vuelve a autenticar al abrir la app; si la sesión no está activa, elegí el perfil otra vez.

## 2. Barra lateral y navegación

La pantalla principal tiene una barra lateral izquierda y un área de contenido a la derecha. El encabezado de la barra dice **Workbench LLM** y **Calibración & evaluación**. La barra permanece visible mientras cambiás de sección; el contenido se carga en el área principal.

| Grupo | Opción visible | Para qué sirve y cuándo usarla |
|---|---|---|
| Diseñar | **Calibración** | Preparar corridas, seguir resultados y revisar la calibración del curso. Es la entrada recomendada para iniciar una Calibración Global. |
| Diseñar | **Golden Sets** | Consultar y gestionar conjuntos de casos de prueba del curso. Usala para preparar casos con puntajes de referencia antes de calibrar. |
| Diseñar | **Rúbricas** | Consultar y gestionar criterios y ponderaciones. Usala para crear/publicar la versión que va a evaluar la corrida. |
| Diseñar | **Packs de rúbrica** | Consultar y gestionar packs de rúbrica disponibles para el curso. Un pack puede aparecer como opción de rúbrica si está publicado. |
| Configurar | **Presets** | Consultar configuraciones prearmadas. |
| Configurar | **Skills** | Consultar y gestionar instrucciones adicionales que pueden adjuntarse al perfil de evaluación. |
| Configurar | **Modelos & Shadow** | Configurar modelos y el objetivo de calibración. El wizard aclara que usa el modelo fijado allí; no ofrece selector de modelo propio. |

Las opciones se muestran en la barra lateral para todos los perfiles. El frontend no oculta estas entradas en función del rol; el permiso efectivo de cada operación se valida en el Gateway/backend.

## 3. Sesión de trabajo

**Sesión de trabajo** aparece en el pie de la barra lateral. Reúne el perfil de laboratorio, el curso/cohorte, el modo de datos y el identificador breve de trazabilidad.

### Selector «Sesión de laboratorio»

Sirve para probar la aplicación como una persona de laboratorio distinta. Elegí un perfil cuando necesitás autenticarte, recuperar acceso luego de una sesión vencida o comprobar permisos. El menú contiene:

| Opción exacta | Rol que muestra la interfaz |
|---|---|
| **Sin sesión** | Sin perfil activo. Al elegirla, la app cierra la sesión de laboratorio. |
| **Admin de plataforma** | `ADMIN` |
| **Profesor** | `PROFESSOR` |
| **Gestor académico** | `GESTOR` |
| **Profesor (solo lectura)** | `PROFESSOR_READ_ONLY` |

| Campo/control | Obligatorio | Qué elegir o escribir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Sesión de laboratorio** | Para las acciones autenticadas | Elegí una persona de la lista; no se escribe texto. | **Profesor** (`PROFESSOR`). | Mientras aparece **Cambiando sesión…** no se puede cambiar de nuevo. Ante un error, el selector vuelve a reflejar la sesión real. |
| **Sin sesión** | No | Elegila para cerrar la sesión actual. | Salir del perfil **Profesor**. | Envía la solicitud de logout; si falla, se informa el error y no se confirma el cierre. |
| Rol visible | No editable | Verificá qué rol tiene el perfil activo. | `PROFESSOR_READ_ONLY`. | Es informativo; no se elige por separado del perfil. |

**Paso a paso**

1. Abrí el desplegable **Sesión de laboratorio**.
2. Elegí, por ejemplo, **Profesor** para trabajar como docente.
3. Esperá a que termine el cambio. Mientras tanto aparece **Cambiando sesión…** y el desplegable queda deshabilitado.
4. Verificá que aparezca la etiqueta del rol debajo del selector, por ejemplo `PROFESSOR`.
5. Para cerrar la sesión, elegí **Sin sesión**.

No hay campos de texto en este control. La selección es obligatoria para las acciones que requieren autenticación, aunque en modo `MOCK` varias pantallas pueden mostrar datos de demostración sin una sesión activa. El componente no aplica reglas de acceso localmente; un error de autorización se muestra como mensaje.

### Selector «Curso»

En modo `LIVE`, la app carga los cursos/cohortes a los que tiene acceso la persona activa. El rótulo exacto es **Curso** y cada opción se presenta como nombre del curso, un punto medio y nombre de cohorte. Por ejemplo, si está disponible, **Bases de datos · 2025-2**.

**Paso a paso**

1. Activá una persona en **Sesión de laboratorio**.
2. Esperá que termine de cargar la lista de cursos.
3. Abrí **Curso** y elegí la cohorte que vas a trabajar, por ejemplo **Bases de datos · 2025-2**.
4. Entrá o volvé a **Calibración**. La selección del curso actualiza el contexto; si estás en una ruta de calibración que incluye el curso, también actualiza esa ruta.
5. Si falla la carga, usá **Reintentar** junto al mensaje **No se pudieron cargar los cursos**.

| Control/campo | Obligatorio | Qué elegir o escribir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Curso** | Sí para trabajar sobre datos de un curso en `LIVE` | Elegí una cohorte de la lista de la persona activa. No se escribe texto. | **Bases de datos · 2025-2** | Solo se puede elegir una opción cargada por el Gateway. Durante la carga o cuando no hay opciones, el selector queda deshabilitado. La app intenta conservar el curso actual; si no pertenece a la lista, usa el curso de Workbench disponible o el primero. |

### Botón de modo, badge y trace

El badge de modo muestra `LIVE` o `MOCK`. El botón es dinámico: **Cambiar a MOCK** cuando estás en `LIVE`; **Cambiar a LIVE** cuando estás en `MOCK`.

1. Leé el badge para confirmar el modo activo.
2. Si necesitás fixtures de demostración sin consultar los servicios de datos del Workbench, presioná **Cambiar a MOCK**.
3. Para volver a consultar el backend mediante el Gateway local, presioná **Cambiar a LIVE**.
4. Después del cambio a `LIVE`, esperá la carga de cursos y volvé a seleccionar el curso si hace falta.

No hay campos que completar. El modo se recuerda en la sesión del navegador. En `MOCK`, las pantallas usan fixtures en memoria; en `LIVE`, los catálogos y operaciones se consultan al backend. La sesión de laboratorio es un control separado del modo.

Cuando ya se generó un identificador de trazabilidad, la barra puede mostrar `trace` seguido de sus primeros ocho caracteres. Ese texto es un dato de diagnóstico para informar al equipo si reportás un problema; no es un campo editable. El trace se genera al salir una petición y se propaga en las llamadas para poder correlacionarlas.

| Elemento visible | Obligatorio | Qué significa | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Badge `LIVE` / `MOCK` | No se completa | Fuente de datos activa. | `LIVE` consulta servicios; `MOCK` usa fixtures. | Cambia con el botón; no representa un rol ni un permiso. |
| **Cambiar a MOCK** / **Cambiar a LIVE** | No | Alterna la fuente de datos. | Pulsar **Cambiar a MOCK** para recorrer una demo. | La etiqueta cambia según el modo actual. |
| `trace XXXXXXXX` | No | Prefijo del trace de la sesión de navegación. | `trace a1b2c3d4` | Solo lectura; puede no aparecer hasta que haya una petición. |

## 4. Calibración Global: asistente de cuatro pasos

### Para qué sirve y cuándo usarlo

El título del wizard es **Nueva calibración de curso**. Usalo cuando quieras evaluar cómo se comporta el modelo objetivo de un curso frente a un Golden Set y una rúbrica publicados. Antes de empezar, confirmá el curso y prepará al menos una rúbrica publicada y un Golden Set publicado con tres o más casos. Las skills son opcionales.

El wizard presenta cuatro pasos: **Rúbrica**, **Golden Set**, **Skills** y **Revisión**. Podés volver a los pasos anteriores libremente. Para avanzar, primero completá la selección requerida del paso actual. No hay un campo para elegir el modelo dentro del asistente: se utiliza el objetivo fijado en **Modelos & Shadow**.

| Control | Obligatorio | Qué hacer | Ejemplo | Límites/validaciones |
|---|---|---|---|---|
| Pasos **Rúbrica**, **Golden Set**, **Skills**, **Revisión** | No se completan como campos | Presioná el paso para navegar cuando esté habilitado. | Volver a **Golden Set** para cambiar la selección. | Se puede volver a cualquier paso anterior; los pasos futuros se habilitan solo cuando los anteriores están completos. |
| **Atrás** | No | Volvé un paso. | De **Revisión** a **Skills**. | Deshabilitado en el primer paso. |
| **Siguiente** | Sí, para avanzar antes del último paso | Confirmá el paso actual y continuá. | De **Rúbrica** a **Golden Set**. | Deshabilitado hasta elegir una rúbrica en el paso 1 o un set en el paso 2. El paso 3 no exige skills. |

En `MOCK`, la ruta de demostración aporta una rúbrica **Rúbrica ponderada base v2**, un **Golden Set semilla v1** con cinco casos y dos skills: **Refuerzo de claridad v1** y **Foco en autonomía v1**. En `LIVE`, el catálogo se consulta para el curso elegido; los nombres **Exigente**, **Normal** o **Permisiva** sirven como ejemplos de perfiles docentes cuando existen publicados en ese curso, pero la aplicación solo permite seleccionar los recursos realmente devueltos por el catálogo.

### Paso 1: Rúbrica

**Para qué sirve:** elegir la rúbrica publicada que define qué dimensiones se puntúan y cómo se ponderan. **Cuándo usarlo:** en toda corrida global; la rúbrica es obligatoria.

**Paso a paso**

1. En **Paso 1 · Rúbrica publicada**, revisá las opciones, sus versiones, estado y descripción de dimensiones/pesos cuando esté disponible.
2. Seleccioná el botón de opción correspondiente a la versión publicada que querés usar. Por ejemplo, elegí **Exigente** si ese recurso está publicado en el catálogo de **Bases de datos · 2025-2** y querés aplicar ese criterio.
3. Si necesitás preparar o cambiar una rúbrica, abrí **Gestionar rúbricas**. El wizard indica que una rúbrica publicada se conserva como historial; para modificarla, creá una nueva versión, ajustá sus ponderaciones hasta sumar 100 % y publicala.
4. Cuando haya una opción elegida, presioná **Siguiente**.

| Campo/control | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Paso 1 · Rúbrica publicada** (opciones de selección) | Sí | Elegí una rúbrica o pack de rúbrica publicado. | **Exigente v1**, si aparece publicado para Bases de datos · 2025-2. | Solo `PUBLISHED` es seleccionable. `DRAFT` se muestra como **Borrador** y `SUPERSEDED` como **Reemplazada**, pero quedan deshabilitados. No hay texto libre en este paso. |
| **Gestionar rúbricas** | No | Enlace a la gestión de rúbricas. | Crear una versión Normal ajustada al criterio de la cátedra. | Navega a la sección Rúbricas; al volver, revisá/seleccioná la versión publicada deseada. |

**Qué ves:** nombre y número de versión; badge **Publicada**, **Borrador** o **Reemplazada**; descripción y, si se cargaron, dimensiones con ponderación. Los pesos describen cuánto aporta cada dimensión. El wizard no muestra campos editables de ponderación.

### Paso 2: Golden Set

**Para qué sirve:** elegir los casos de prueba publicados contra los que se va a evaluar el modelo. **Cuándo usarlo:** en toda corrida global; el Golden Set es obligatorio.

**Paso a paso**

1. En **Paso 2 · Golden Set publicado**, revisá nombre, versión, estado y cantidad de casos.
2. Elegí un Golden Set **Publicada** que tenga al menos tres casos. Como ejemplo de dominio, usá un conjunto del curso **Bases de datos · 2025-2** que cubra consultas SQL, claves e integridad referencial, si esos casos existen en el conjunto publicado.
3. Si todas las opciones están deshabilitadas o no hay opciones, prepará/publicá un Golden Set desde **Golden Sets** y volvé al wizard.
4. Presioná **Siguiente**.

| Campo/control | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Paso 2 · Golden Set publicado** (opciones de selección) | Sí | Elegí un Golden Set publicado del curso. | **Golden Set · Distribución equilibrada v1**, si está publicado allí. | Debe estar en estado `PUBLISHED` y tener como mínimo 3 casos. Sin recursos, aparece **No hay Golden Sets publicados para este curso.**. No hay campos de texto. |

**Qué ves:** nombre, versión, estado y cantidad de casos. Un estado no publicado no se puede seleccionar. Si un set tiene menos de tres casos, aparece deshabilitado con una explicación de la cantidad actual y el mínimo requerido.

### Paso 3: Skills

**Para qué sirve:** adjuntar instrucciones adicionales y ordenar su prioridad. **Cuándo usarlo:** cuando el perfil del curso necesite pautas extra; podés dejar todas las casillas sin marcar.

**Paso a paso**

1. En **Paso 3 · Skills adjuntas**, revisá las skills disponibles y sus descripciones.
2. Marcá la casilla junto a cada skill que quieras adjuntar. Por ejemplo, en una calibración de Bases de datos, podrías usar **Refuerzo de claridad** para pedir explicaciones concisas si esa skill está disponible.
3. Revisá **Orden de aplicación**: el orden define la prioridad de las instrucciones adjuntas.
4. Usá **Subir** o **Bajar** para mover una skill una posición. El botón **Subir** está deshabilitado para la primera; **Bajar**, para la última.
5. Presioná **Siguiente**. Este paso no requiere seleccionar ninguna skill.

| Campo/control | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Casilla de cada skill | No | Marcá para adjuntar; desmarcá para quitar. | **Refuerzo de claridad v1**. | Solo se listan las skills disponibles del catálogo del curso; si no hay, se muestra **Sin skills disponibles** y “El curso no tiene skills configuradas para adjuntar.” |
| **Subir** | No | Mueve una skill una posición hacia arriba. | Poner Refuerzo de claridad antes de Foco en autonomía. | Deshabilitado si ya ocupa el primer lugar. |
| **Bajar** | No | Mueve una skill una posición hacia abajo. | Poner Foco en autonomía después de Refuerzo de claridad. | Deshabilitado si ya ocupa el último lugar. |

**Qué ves:** el nombre, versión y, si existe, descripción. La lista **Orden de aplicación** se numera empezando en 1. En `LIVE`, el modelo de selección muestra una versión `v1` para cada skill devuelta por el catálogo; el servidor es quien usa las skills activas del curso al ejecutar.

### Paso 4: Revisión

**Para qué sirve:** verificar el **Perfil efectivo** y el presupuesto estimado de contexto antes de iniciar. **Cuándo usarlo:** siempre antes de crear la corrida.

**Paso a paso**

1. Confirmá **Rúbrica base**, versión y dimensiones/pesos visibles.
2. Confirmá **Golden Set**, versión y cantidad de casos seleccionados.
3. Confirmá **Skills (n)** y su orden; si no adjuntaste ninguna, verás **Sin skills adjuntas**.
4. Revisá **Puntajes del docente por caso** cuando aparezcan. La tabla muestra un renglón por caso y columnas por dimensión; los valores son referencias del equipo docente, no resultados del modelo.
5. Revisá **Presupuesto de contexto (D-153)** y sus componentes. Si el estado advierte o excede el máximo, volvé a los pasos anteriores y reducí recursos o skills.
6. Si todo está correcto y el total no excede el máximo, presioná **Iniciar Calibración**.

| Elemento/campo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| **Perfil efectivo** | No editable; obligatorio revisar | Resumen de rúbrica, Golden Set y skills elegidos. | Exigente v1 + Golden Set de Bases de datos + Refuerzo de claridad v1. | Si falta rúbrica o set, aparece **Perfil incompleto** con la indicación de elegir ambos publicados. |
| **Puntajes del docente por caso** | No editable | Consultá los puntajes de referencia por dimensión cuando estén disponibles. | AUTONOMY 90, CLARITY 90, etc., en el caso de demo que tiene referencia cargada. | Puede no aparecer si los detalles no se cargaron o no existen puntajes. |
| **Presupuesto de contexto (D-153)** | Sí, debe quedar dentro del máximo para iniciar | No se escribe; es una estimación de prompt + casos + skills. | Demo: 520 tokens de prompt, 600 por cinco casos (120 cada uno), y hasta 210 de las dos skills: 1.330 estimados si ambas están adjuntas. | Valores por defecto: advertencia 8.000 y máximo 16.000 tokens. La estimación es orientativa y el servidor/Gateway valida el contexto final. |

**Estados y números del presupuesto**

| Etiqueta visible | Significado |
|---|---|
| **Dentro del presupuesto de contexto** | El total estimado no supera 8.000 tokens. |
| **Cerca del límite de contexto** | Supera 8.000, pero no supera 16.000. La pantalla recomienda revisar skills o caso de prueba. |
| **Excede el límite de contexto** | Supera 16.000; **Iniciar Calibración** queda deshabilitado porque el backend rechazaría la corrida. |
| **Prompt de sistema** | Tokens estimados del prompt base. |
| **Caso de prueba** | Número de casos del Golden Set × estimación de tokens por caso. |
| **Skills adjuntas** | Suma de tokens estimados de las skills elegidas. |
| **Total estimado** | Suma de los tres componentes. La barra visual expresa uso en relación con el límite de advertencia y llega al 100 % al alcanzarlo. |
| **Advertencia** / **Máximo** | Umbrales configurados para la estimación; en la ruta demo son 8.000 y 16.000. |

No hay diálogo de confirmación adicional en este paso. En una calibración por desafío (otra ruta, fuera del alcance de esta guía), el cierre ofrece **Guardar subcalibración** y mantiene deshabilitado **Iniciar calibración**; no confundir esa pantalla con la global.

## 5. Qué ocurre al iniciar la corrida

Al presionar **Iniciar Calibración**, el botón pasa a **Iniciando…** y se deshabilita mientras se procesa la solicitud. El wizard valida que haya rúbrica y Golden Set elegidos, que el presupuesto no supere el máximo y que exista un curso. Si seleccionaste skills, primero intenta actualizar las skills del curso y después solicita la corrida. Si no seleccionaste skills, solicita la corrida directamente. La pantalla no permite elegir el modelo: se usa el objetivo de **Modelos & Shadow**.

Cuando el servidor acepta la creación (`202 Accepted`), la app abre la pantalla **Corrida de calibración**, con el identificador de la corrida, un badge de estado, una barra y el porcentaje de casos evaluados. El porcentaje puede derivarse del estado cuando el backend no envía un progreso real: `QUEUED` puede mostrar 15 %, `RUNNING` 65 % y estados terminales 100 %. Usá **Actualizar estado** para pedir una actualización puntual.

El resultado distingue una corrida que termina sin alcanzar la precisión (**No aprobada**) de una falla técnica (**Fallida**). Para la primera, el mensaje es **No alcanzó la precisión requerida** y la pantalla indica que la corrida terminó sin errores técnicos. Ante un fallo técnico, aparece **La corrida falló** y el detalle disponible. No hay cancelación ni reintento automático; si corresponde, volvé al asistente e iniciá una nueva calibración.

| Estado/badge | Qué significa para vos |
|---|---|
| `QUEUED` | La corrida está en cola. |
| `RUNNING` | El modelo está evaluando casos. |
| `PASSED` | Aprobó; aparece **Activar calibración** para continuar con la activación. |
| `NOT_APPROVED` / **No aprobada** | La ejecución terminó, pero no alcanzó la precisión requerida. Revisá los casos donde se apartó del criterio docente. |
| `FAILED` / **Fallida** | Hubo un problema técnico; leé el motivo y detalle mostrados. No hay reintento automático. |
| `CANCELLED` | La corrida figura cancelada. El monitor no ofrece un botón para cancelarla. |

## 6. Permisos por rol

El selector de laboratorio distingue estos perfiles y muestra sus roles: **Profesor** (`PROFESSOR`), **Profesor (solo lectura)** (`PROFESSOR_READ_ONLY`), **Gestor académico** (`GESTOR`) y **Admin de plataforma** (`ADMIN`). En la UI inspeccionada, la barra lateral y el wizard no contienen condiciones que oculten controles o cambien el wizard según esos roles. Por eso, el código de frontend no establece una matriz distinta de permisos para esta pantalla. El acceso efectivo depende de la respuesta del Gateway/backend; si una acción no está autorizada, se informa el error correspondiente. No des por hecho que cambiar de perfil concede permisos reales fuera del fake Gateway de laboratorio.

## 7. Errores frecuentes y cómo resolverlos

| Mensaje o situación | Qué significa | Cómo resolverlo |
|---|---|---|
| **No se pudieron cargar los cursos** | Falló la consulta de cursos/cohortes. Puede mostrarse el código HTTP entre paréntesis. | Confirmá que haya una **Sesión de laboratorio** válida y que el fake Gateway esté disponible; presioná **Reintentar**. |
| **La sesión de laboratorio no es válida o expiró. Elegí una persona de nuevo.** | El login devolvió 401 o venció la sesión. | En **Sesión de laboratorio**, elegí nuevamente **Profesor** u otro perfil habilitado. |
| **La persona elegida no tiene permiso para esta operación.** | El Gateway/backend rechazó la acción para el perfil elegido (403). | Probá con un perfil que tenga autorización en el entorno o consultá al responsable del laboratorio. |
| **El Gateway de laboratorio no está disponible. Reintentá en unos minutos.** | El login respondió 503. | Verificá que el fake Gateway esté levantado y volvé a elegir la persona. |
| **No hay rúbricas publicadas para este curso.** | No hay una rúbrica publicable en el catálogo actual. | En **Rúbricas**, prepará una versión y publicala; luego volvé al wizard. |
| **No hay Golden Sets publicados para este curso.** | El catálogo no devuelve Golden Sets publicados. | En **Golden Sets**, completá y publicá un conjunto con al menos tres casos; luego volvé. |
| Una rúbrica o Golden Set aparece como **Borrador** o **Reemplazada** y no se puede marcar | Solo se admiten recursos con estado `PUBLISHED`. | Publicá la versión que querés usar o elegí otra versión publicada. |
| Golden Set deshabilitado con “Requiere al menos 3 casos” | No cumple la cantidad mínima del selector. | Elegí otro set o completá/publicá uno con al menos tres casos. |
| **Sin skills disponibles** | El catálogo del curso no ofrece skills adjuntables. | Podés continuar sin skills; si necesitás una, revisá **Skills** y la configuración del curso. |
| **Error {código HTTP}** en el wizard | Falló la carga/actualización/inicio; el detalle se traduce desde el problema del backend cuando hay un mensaje conocido. | Revisá el detalle. Si indica sesión vencida, elegí perfil; si es un error de red/servidor, verificá el Gateway y reintentá. Si persiste, informá el `requestId` visible en el banner y el trace de la barra. |
| **La estimación excede el límite máximo de contexto. El backend rechazará la corrida: reducí el perfil antes de continuar.** | Total estimado superior a 16.000 tokens. | Volvé a **Skills** y desmarcá skills innecesarias o elegí un Golden Set más acotado. |
| **Ocurrió un error inesperado. Reintentá la operación o revisá los logs de correlación.** | La respuesta no trajo un código o detalle reconocible. | Reintentá una vez; si vuelve a ocurrir, reportá `requestId` y `trace` al equipo. |
| **No alcanzó la precisión requerida** | El proceso técnico terminó, pero la corrida no superó el criterio de precisión. | Revisá las métricas/casos en el detalle y ajustá el perfil o las referencias antes de iniciar otra corrida. |
| **La corrida falló** | La ejecución terminó por error técnico. | Leé el motivo y detalle. No se reintenta automáticamente; iniciá una nueva calibración cuando el problema esté resuelto. |

Los errores globales se muestran en el banner superior con el estado HTTP y, cuando existe, un identificador `requestId`. En los 401 aparece además **Elegir perfil de laboratorio**. Podés cerrar el banner con **Cerrar**; eso oculta el aviso, no revierte una operación.

## 8. Observaciones para el equipo

- La página de inicio del menú dice **Calibración & evaluación**, pero el título de la pantalla global dice **Nueva calibración de curso**. Se describe cada rótulo según el componente que lo muestra.
- La ruta demo del wizard (`calibration.routes.ts`) aporta **Rúbrica ponderada base**, **Golden Set semilla** y dos skills. Los fixtures mock de otras pantallas incluyen **Exigente**, **Normal** y conjuntos con otros nombres; esa lista no coincide con los recursos entregados directamente a esta ruta del wizard. Por eso los nombres Exigente/Normal/Permisiva se presentan como ejemplos condicionales, no como opciones garantizadas de la demo.
- El selector **Curso** se alimenta de la lista del Gateway y queda deshabilitado si no hay cohortes. En la implementación inspeccionada, esa lista se carga cuando el modo es `LIVE`; la barra no realiza la consulta de cohortes al pasar a `MOCK`. En un estado MOCK sin lista disponible, el curso puede quedar deshabilitado aunque haya datos de demostración para la calibración.
- Al activar skills desde el wizard, el código actual actualiza las skills del curso antes de iniciar la corrida. El payload de inicio de calibración contiene rúbrica y Golden Set, mientras que la estimación de tokens las cuenta como parte del perfil. Conviene que el equipo confirme que la activación de skills durante este paso es el comportamiento de producto esperado.
- El texto del selector de recursos dice que solo pueden seleccionarse recursos `PUBLISHED`, aunque los badges traducen esos estados al español como **Publicada**, **Borrador** y **Reemplazada**. La diferencia entre el mensaje técnico deshabilitado y los badges podría confundir a docentes.
- La pantalla de corrida traduce una falla de precisión a badge **No aprobada**; las fallas técnicas conservan el estado de fallo. El porcentaje visual se infiere del estado cuando no llega un progreso real, así que no siempre es una medición detallada de casos concluidos.

