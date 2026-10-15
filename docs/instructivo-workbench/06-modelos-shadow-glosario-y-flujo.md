# Modelos, Shadow, glosario y flujo recomendado

## Índice

1. [Modelos y Modo Shadow](#1-modelos-y-modo-shadow)
2. [Registrar proveedor y modelo](#2-registrar-proveedor-y-modelo)
3. [Ejecuciones en Modo Shadow](#3-ejecuciones-en-modo-shadow)
4. [Administración de Calibración y Auditoría](#4-administración-de-calibración-y-auditoría)
5. [Permisos](#5-permisos)
6. [Flujo recomendado de punta a punta](#6-flujo-recomendado-de-punta-a-punta)
7. [Solución de problemas](#7-solución-de-problemas)
8. [Glosario](#8-glosario)
9. [Observaciones para el equipo](#9-observaciones-para-el-equipo)

> Las pantallas de esta sección están bajo **Modelos**. Para operar el Workbench local, abrilo en `http://localhost:4200`; el fake gateway de laboratorio atiende en el mismo origen de la app mediante el proxy. Los ejemplos de identificadores de rúbrica y Golden Set son UUID de ejemplo: usá los que correspondan a tus versiones existentes. El nombre de curso “Bases de datos 2025-2” sirve como referencia humana; la corrida usa el curso/cohorte seleccionado en la barra de contexto.

## 1. Modelos y Modo Shadow

### Para qué sirve y cuándo usarla

La pantalla **Modelos y Modo Shadow** administra los modelos de plataforma, define el **Modelo Objetivo de Calibración** y permite asignar despliegues a las funciones `EVALUATOR` y `TUTOR`. Usala cuando un administrador necesite registrar un proveedor/modelo, cambiar el candidato que recibirá calibraciones o cambiar qué modelo cumple cada función.

La tabla **Despliegues de Modelos Registrados** muestra `Proveedor`, `Modelo ID`, `Credencial`, `Rol Evaluador` y `Objetivo Calibración`. `CANDIDATE` identifica un candidato; `ACTIVE`, un evaluador activo; `DISABLED`, uno deshabilitado. La estrella **★ OBJETIVO** señala el objetivo de calibración vigente. El objetivo puede ser distinto de la asignación EVALUATOR: son configuraciones distintas.

### Tutorial

1. Abrí **Modelos** desde la navegación del Workbench.
2. Para designar el modelo que recibirá calibraciones, en **Modelo Objetivo de Calibración** abrí **Seleccionar Modelo Candidato:**, elegí un candidato y tocá **Fijar como Objetivo**. Mientras se guarda, el botón puede decir **Fijando…**; al terminar la tarjeta muestra **ACTIVO:** y el nombre proveedor/modelo.
3. Para cambiar la asignación del evaluador, en **Asignación de Funciones de Plataforma**, elegí un despliegue en el selector **-- Reasignar modelo --** del bloque **Evaluador Automático** y tocá **Asignar**. La línea **Actual:** muestra la asignación resultante.
4. Para cambiar la del tutor, repetí el paso en **Tutor Virtual Socrático**. Esa función acompaña consultas en tiempo real.
5. Para consultar el historial comparativo, tocá **Ver Corridas Shadow →**. Para gestión institucional, tocá **⚙️ Admin Calibración & Auditoría →**.
6. Para dar de alta un proveedor/modelo, usá **+ Registrar Proveedor / Modelo / API Key** o **+ Registrar nueva credencial**. Seguí el diálogo de la sección 2.

### Campos y selecciones

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Seleccionar Modelo Candidato: | Sí para cambiar objetivo | Elegí un despliegue candidato | `fake / fake-evaluator-v1` (si aparece en tu entorno) | Solo lista candidatos y el objetivo actual; sin selección el botón queda deshabilitado. |
| -- Reasignar modelo -- (Evaluador Automático) | Sí para asignar | Elegí modelo de la lista | `openai-compatible / gpt-4.1-mini` si está registrado | Sin selección, **Asignar** queda deshabilitado. |
| -- Reasignar modelo -- (Tutor Virtual Socrático) | Sí para asignar | Elegí modelo de la lista | `fake / fake-socratic-v1` si está registrado | Sin selección, **Asignar** queda deshabilitado. |

No hay campos de texto en estas tarjetas. Los selectores listan despliegues que devuelve el backend; la pantalla no ofrece un filtro de cursos ni un botón para activar una calibración.

### Resultado, errores y estados

Al cargar se ve **Cargando modelos…**; sin resultados, **No hay modelos registrados en el catálogo.** El objetivo se ve como **ACTIVO:** o **Sin objetivo asignado**. En la tabla, **CANDIDATE**, **ACTIVE** y **DISABLED** son estados del evaluador; guion significa que ese despliegue no es el objetivo.

Si la solicitud de catálogo responde 403, aparece: **Tu sesión actual no tiene permiso para administrar modelos. Cambiá a «Admin de plataforma» en el selector de sesión del encabezado para ver y registrar modelos.** Cambiá la **Sesión de laboratorio** a **Admin de plataforma** y volvé a entrar. Un listado vacío por sí solo puede significar que no hay despliegues; revisá el modo de datos y la sesión.

## 2. Registrar proveedor y modelo

### Para qué sirve y cuándo usarlo

El diálogo **Registrar Proveedor / Modelo** agrega primero una credencial y luego un despliegue de modelo. Usalo si el modelo que necesitás no está en el catálogo. Los campos de credencial dependen del proveedor que informa el sistema: no todos piden API Key; por ejemplo, adaptadores instalados como `fake` o `onnx-local` pueden no requerir credenciales.

### Tutorial paso a paso

1. Tocá **+ Registrar Proveedor / Modelo / API Key**. Se abre **Registrar Proveedor / Modelo** en el paso de proveedor/credencial.
2. En **Proveedor**, elegí uno de los proveedores instalados. Si ves **Cargando catálogo de proveedores instalados…**, esperá a que cargue.
3. Completá **Nombre visible**; por ejemplo `Groq personal - Bases de datos`. Completá además los campos que aparezcan. Los marcados con `*` son requeridos. Para un proveedor compatible con OpenAI, **baseUrl** puede sugerir URL conocidas (OpenAI, Groq, OpenRouter, Together AI, DeepSeek) o podés ingresar una URL HTTPS.
4. Si el valor secreto está oculto, **Mostrar** permite verlo momentáneamente y **Ocultar** vuelve a enmascararlo. Tocá **Siguiente: elegir modelo**.
5. La credencial ya queda creada en este punto. En el paso siguiente elegí **Modelo descubierto** si hay descubrimiento, o completá **Modelo ID** a mano si el proveedor no ofrece descubrimiento o no encontró opciones. La lista puede marcar **sin parámetros deterministas**.
6. En **Tarjeta de candidato**, elegí una tarjeta libre (1, 2 o 3) siempre que sea posible. Una tarjeta ocupada indica que el registro reemplazará y archivará el despliegue que la ocupa.
7. Tocá **Probar conexión** y esperá **Conexión operativa. Respuesta del modelo: …**. Solo una prueba exitosa habilita **Registrar Modelo**.
8. Tocá **Registrar Modelo**. El nuevo modelo debe aparecer en el catálogo. Si terminás antes de ese paso, la credencial creada permanece guardada.

### Campos del diálogo

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Proveedor | Sí | Proveedor instalado | `OpenAI compatible` (el nombre visible depende del catálogo local) | El formulario depende de los proveedores disponibles. |
| Nombre visible | Sí | Nombre para reconocer la credencial | `Groq personal - Bases de datos` | Debe tener texto; el código recorta espacios externos. |
| Campos dinámicos del proveedor | Según `*` | Valores solicitados por el proveedor | API key en el campo secreto y URL en `baseUrl`, si aparecen | Cada clave y obligatoriedad viene del catálogo real del proveedor. El secreto no vuelve a mostrarse en texto plano luego de guardar. |
| Modelo descubierto | Sí si aparece | Elegí un modelo ofrecido | `llama-3.3-70b-versatile` | Se ofrece si discovery devuelve modelos. Los no deterministas pueden advertirse. |
| Modelo ID | Sí si se pide ingreso manual | ID exacto aceptado por el proveedor | `llama-3.3-70b-versatile` | No vacío; el modelo se debe probar antes del alta. |
| Tarjeta de candidato | Sí | Tarjeta 1, 2 o 3 | `Tarjeta 2 · libre` | Si está ocupada, se reemplaza el modelo anterior; confirmá cuidadosamente la selección. |

**Cancelar**, **Cerrar** y los botones **Mostrar/Ocultar** no son datos del modelo. **Probar conexión** requiere credencial ya creada e ID de modelo no vacío. La UI no expone límites de longitud para estos textos.

### Resultado y errores frecuentes

La prueba exitosa muestra el texto de respuesta del modelo; el alta termina con el aviso **Modelo y credencial registrados exitosamente.** Si cancelás o falla el segundo paso después de crear credencial, la credencial permanece y aparece una nota con su ID. Reabrí el diálogo para completar el alta o verificá el catálogo antes de intentar crear otra credencial.

Si no aparece ningún proveedor, confirmá que el fake gateway esté disponible y la sesión sea **Admin de plataforma**. Si falla la conexión, revisá que el secreto esté bien copiado, que el ID exista para ese proveedor y, si corresponde, que la URL base sea HTTPS. El mensaje de error que entrega el servidor aparece en el diálogo. Un modelo sin temperatura/semilla determinista puede dar puntajes distintos en corridas repetidas y dificultar apelaciones; el aviso recomienda revisar su estabilidad durante calibración.

## 3. Ejecuciones en Modo Shadow

### Qué compara y cuándo usarlo

La pantalla **Ejecuciones en Modo Shadow** reproduce la rúbrica candidata contra la baseline activa del curso seleccionado. Es un replay informativo: **no emite scores ni activa nada**. Usala para observar divergencias antes de decidir si llevás una rúbrica a calibración. No es una comparación de dos modelos; aunque esté dentro de Modelos, compara versiones de rúbrica.

### Tutorial para iniciar

1. Desde **Modelos**, tocá **Ver Corridas Shadow →**.
2. Tocá **+ Iniciar Corrida Shadow**.
3. En **Rúbrica Candidata (rubricVersionId):**, pegá el UUID de la versión candidata existente.
4. En **Fuente:** elegí **Conversaciones del tutor** o **Golden set**. Si elegís Golden set, completá **Golden Set (goldenSetVersionId):** con el UUID de la versión que querés comparar.
5. En **Muestras:** indicá la cantidad y en **Umbral de divergencia (puntos):** el valor que considerás relevante. Los valores iniciales son 100 y 10.
6. Tocá **Lanzar Ejecución**. El botón solo se habilita cuando hay un ID de rúbrica candidata escrito. **Cancelar** cierra el panel.
7. En el historial, seguí **Estado** y **Progreso**. Cuando termina, leé **Recomendación** y **MAE**. La recomendación orienta la revisión; no cambia el estado de la rúbrica ni inicia calibración.

### Campos

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Rúbrica Candidata (rubricVersionId): | Sí | UUID de una versión candidata existente | `11111111-1111-4111-8111-111111111111` (solo ilustrativo) | El botón exige texto no vacío; el servidor valida que exista y corresponda. El ejemplo no garantiza que exista en tu instalación. |
| Fuente: | Sí | `Conversaciones del tutor` o `Golden set` | Golden set para comparar sobre casos de referencia | Si cambiás a Conversaciones del tutor, se borra de la UI el ID de Golden Set ingresado. |
| Golden Set (goldenSetVersionId): | Condicional | UUID de la versión del Golden Set | ID de la versión del set preparado para Bases de datos 2025-2 | Se muestra solo con fuente Golden set. La UI lo incluye si no está vacío; no bloquea el lanzamiento cuando queda vacío. |
| Muestras: | Sí | Número de muestras a reproducir | `100` | El HTML declara mínimo 1 y máximo 100. El valor inicial es 100. |
| Umbral de divergencia (puntos): | Sí | Umbral numérico en puntos | `10` | El HTML declara mínimo 0,01 e incremento 0,01; inicial 10. |

### Cómo leer resultados y resolver errores

Cada fila muestra ID abreviado, `Estado`, `Fuente`, rúbrica candidata, baseline, muestras, progreso y recomendación. Los estados posibles son `QUEUED` (en cola), `RUNNING` (en curso), `COMPLETED` (finalizada) y `FAILED` (falló). El porcentaje representa progreso. MAE es el error absoluto medio agregado entre las puntuaciones comparadas; cuanto menor, menor divergencia promedio. No se muestra el detalle de casos divergentes en esta tabla.

Las recomendaciones son `PROCEED_TO_CALIBRATION` (seguir a calibración para evaluación formal), `REVIEW` (revisar las diferencias) e `INSUFFICIENT_DATA` (faltan datos para concluir). Son consejo informativo. Si falla, la columna muestra `NO_SAMPLES`, `INVALID_RUBRIC` o `SHADOW_EXECUTION_FAILED`: revisá que la fuente tenga datos y que el ID de rúbrica/Golden Set corresponda a una versión válida. **No hay ejecuciones shadow registradas para este curso.** significa que el historial está vacío para el curso actual, no que haya fallado.

> Aunque el formulario presenta `min`/`max`, la pantalla no muestra validación de error propia para valores fuera de rango; si el servidor rechaza la solicitud, revisá los campos y el banner de error global.

## 4. Administración de Calibración y Auditoría

Esta pantalla se abre con **⚙️ Admin Calibración & Auditoría →** y empieza en la pestaña **🏛️ Calibración Institucional**. Es administración de plataforma, no la calibración docente por curso. Sus pestañas son **🏛️ Calibración Institucional**, **🛡️ Política de Verificación**, **📑 Drafts Globales (Admin)**, **🔍 Auditoría de Eventos** y **⚡ Gateway Usage**. Para una sesión ADMIN aparece además la pestaña **Presupuesto del gateway**, que no ven los demás roles.

### Calibración Institucional

Sirve para configurar el perfil institucional (versión de Golden Set + versión de rúbrica) e iniciar una corrida institucional. Usala si el equipo administrador debe verificar ese perfil global.

1. Completá **Golden Set Version ID (UUID)** y **Rubric Version ID (UUID)** con versiones existentes.
2. Tocá **Guardar Perfil**. El mensaje de éxito es **Perfil institucional actualizado exitosamente.**
3. Con un perfil cargado, tocá **▶ Iniciar Corrida Institucional**.
4. En **Corridas Institucionales de Plataforma**, consultá estado, porcentaje, **MAE Final**, **Max Error** y fecha. Tocá **Detalle** para errores por dimensión; cerrá con **✕**.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Golden Set Version ID (UUID) | Sí | UUID de versión existente | Versión de Golden Set institucional vigente | Se exige texto no vacío; el backend valida la referencia. |
| Rubric Version ID (UUID) | Sí | UUID de versión existente | Versión institucional de rúbrica Exigente, Normal o Permisiva | Se exige texto no vacío; el backend valida la referencia. |

Estados de corrida y errores dependen de los valores que devuelva el backend. `Progreso` es porcentaje; `MAE Final` y `Max Error` aparecen como guion si aún no hay valor. Sin corridas, la pantalla indica **No hay corridas institucionales registradas.** Errores se presentan en el banner superior.

### Política de Verificación

Permite consultar y cambiar la periodicidad para una cohorte. 1) Escribí **Course Cohort ID (UUID)**, 2) tocá **Consultar Política**, 3) ajustá **Habilitar verificación periódica**, **Intervalo en segundos (mínimo 60)** y, si corresponde, **Motivo del cambio (Obligatorio si se deshabilita)**; 4) tocá **Actualizar Política**.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Course Cohort ID (UUID) | Sí | UUID de cohorte | ID de Bases de datos 2025-2, consultado al equipo/entorno | Sin texto no se consulta ni guarda. |
| Habilitar verificación periódica | Sí | Casilla activada/desactivada | Activada para conservar controles periódicos | Si se desactiva, se exige motivo. |
| Intervalo en segundos (mínimo 60) | Sí | Cantidad de segundos | `86400` (un día) | El campo declara mínimo 60; el servidor también valida. |
| Motivo del cambio (Obligatorio si se deshabilita) | Condicional | Justificación auditable | `Pausa coordinada para revisar la calibración del curso` | Obligatorio solo al deshabilitar según la UI. |

### Drafts Globales (Admin)

Consulta metadata minimizada de borradores y requiere motivo. Escribí **Motivo de Consulta (Obligatorio)** y tocá **Buscar Drafts**. Cada fila muestra IDs, tipo, revisión, estado y actualización; **Info** despliega metadata. El campo obligatorio debe tener texto; la UI informa **El motivo de consulta (reason) es obligatorio para auditar drafts.** si está vacío.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Motivo de Consulta (Obligatorio) | Sí | Razón para auditar la consulta | `Verificación técnica de auditoría de calibración docente` | No vacío; queda asociado a la consulta administrativa. |

### Auditoría de Eventos y Gateway Usage

**Auditoría de Eventos** permite consultar eventos con motivo obligatorio y acción opcional. Completá los campos y tocá **Consultar Auditoría**. La tabla muestra Evento ID, Acción, Actor, Rol, Request ID y Fecha; el total informa cuántos eventos encontró el backend. La UI no muestra filtro de fechas. **Gateway Usage** muestra el uso del AI Gateway y las últimas llamadas; al entrar en la pestaña carga datos y **🔄 Refrescar** los vuelve a pedir.

| Rótulo | Obligatorio | Qué escribir o elegir | Ejemplo concreto | Límites/validaciones |
|---|---|---|---|---|
| Motivo de Auditoría (Obligatorio) | Sí | Razón para la consulta | `Auditoría periódica de operaciones de modelos` | No vacío; se registra como razón de auditoría. |
| Acción (Opcional) | No | Código/nombre de acción para acotar | `CALIBRATION_RUN_STARTED` | Si queda vacío, no se envía filtro de acción. |

En **Gateway Usage**, `Llamadas` es cantidad de llamadas; `Errores` muestra fallos; `Tokens (In / Out)` son tokens de entrada/salida; `Latencia Prom.` es milisegundos promedio; `Costo USD` es costo reportado. **Límite Diario (Llamadas / Costo)** compara consumo con topes. En **Estado de Cuotas Diarias (Budgets)**, `Período`, consumo y límites detallan cada función. En **Últimas Llamadas Registradas (Buffer en Memoria)**, `Resultado` indica `OK` u otro resultado, `Latencia` está en ms y `Intentos` es cantidad de intentos informados. Los datos pueden estar vacíos porque el reporte y el buffer son del gateway en memoria. La pantalla no tiene campos de búsqueda para esta pestaña; **🔄 Refrescar** es su acción.

Los contratos de los filtros y resultados se reflejan en la implementación, pero el flujo visual de ambas pestañas puede variar según el panel de datos del entorno. Si una tabla está vacía, primero comprobá que seleccionaste la pestaña y que la sesión es ADMIN; las consultas fallidas aparecen en el banner superior.

### Presupuesto del gateway

La pestaña **Presupuesto del gateway** (visible solo para una sesión ADMIN) administra la **política de presupuesto diario por función** del AI Gateway. Las funciones configurables están fijas en el código y son dos: **EVALUATOR** y **TUTOR**. La pantalla muestra una tarjeta por función con la política **Vigente** y un bloque **Historial de versiones**.

El encabezado del panel aclara que son **políticas diarias por función en UTC** y que **cada guardado crea una nueva versión**. Una política no se edita en su lugar: al guardar se emite una nueva versión con `effectiveFrom` propio, la anterior pasa a tener `effectiveTo` y el historial conserva quién la cambió (`changedByUserId`), el motivo y los tres topes. La versión en curso es la que tiene `effectiveTo` nulo.

Los valores **1000 llamadas / 2 000 000 tokens / USD 20 por día** del **EVALUATOR** son los **defaults del backend** (`LLM_EVALUATOR_DAILY_QUOTA_MAX_CALLS`, `LLM_EVALUATOR_DAILY_QUOTA_MAX_TOKENS`, `LLM_EVALUATOR_DAILY_QUOTA_MAX_COST_USD`), no topes máximos: se editan desde el panel y admiten cualquier valor dentro de las validaciones de cada campo. No hay un límite superior impuesto por la UI ni por los valores por defecto.

1. Elegí la tarjeta de la función (**EVALUATOR** o **TUTOR**).
2. Si ya existe una política vigente, la tarjeta muestra **Vigente: N llamadas · N tokens · $N**; si no, **Sin política vigente.**
3. Completá **Llamadas máximas**, **Tokens máximos**, **Costo máximo USD** y **Motivo del cambio**.
4. Tocá **Guardar límites de EVALUATOR** (o de **TUTOR**). El panel **no envía nada todavía**: abre un paso de confirmación en línea que muestra la función, los valores **Anterior** (la política vigente o **Sin política vigente.**) y **Nuevo** (lo que se va a aplicar), el **Motivo** y los botones **Cancelar** y **Confirmar**.
5. **Confirmar** aplica el cambio (es el único camino que llama al backend); mientras se guarda, el botón pasa a **Guardando…** y los botones de guardado quedan deshabilitados durante el envío. **Cancelar** descarta la confirmación sin tocar el backend y **conserva lo que escribiste** en los campos.
6. Al terminar, el panel muestra **Presupuesto de EVALUATOR actualizado.** (o de **TUTOR**). La nueva versión queda arriba en el historial de esa función.

| Rótulo | Obligatorio | Qué escribir | Ejemplo concreto | Límites/validaciones reales de la UI |
|---|---|---|---|---|
| Llamadas máximas | Sí | Entero de llamadas permitidas por día | `10000` | Debe ser **entero mayor o igual a 0**. Se rechaza lo que no matchee solo dígitos o exceda el rango entero seguro. |
| Tokens máximos | Sí | Entero de tokens permitidos por día | `2000000` | Debe ser **entero mayor o igual a 0**, con la misma validación que las llamadas. |
| Costo máximo USD | Sí | Monto máximo diario en dólares | `25.5` | Debe ser **número mayor o igual a 0, con hasta 6 decimales**. No se aceptan signos, notación científica ni más de 6 decimales. |
| Motivo del cambio | Sí | Justificación auditable del cambio | `Ajuste de presupuesto del evaluador para el semestre` | **Obligatorio** y de hasta **500 caracteres**. |

Validaciones y errores observables (los textos son los que muestra el componente):

- **Llamadas/tokens:** `Las llamadas deben ser un entero mayor o igual a 0.` y `Los tokens deben ser un entero mayor o igual a 0.`
- **Costo:** `El costo debe ser un número mayor o igual a 0, con hasta 6 decimales.`
- **Motivo:** `El motivo es obligatorio y admite hasta 500 caracteres.`
- Al editar un campo se limpia el mensaje de validación previo de esa función.
- La carga inicial muestra **Cargando políticas…**; sin políticas, **No hay políticas de presupuesto configuradas.** y **El historial está vacío.**; una función sin versión vigente muestra **Sin política vigente.** y **Sin versiones.**

Errores del servidor que reporta la pantalla (según el estado HTTP de la respuesta):

| HTTP | Mensaje que muestra la UI | Significado |
|---|---|---|
| 400 | `El motivo del cambio es obligatorio y debe tener entre 1 y 500 caracteres.` | El motivo enviado no cumple la longitud exigida. |
| 401 | `Tu sesión venció. Iniciá sesión como ADMIN para continuar.` | No hay sesión válida. |
| 403 | `No tenés permiso para administrar el presupuesto del gateway. Se requiere ADMIN.` | La sesión no tiene rol administrador. |
| 422 | `La función indicada no es compatible. Solo se admiten EVALUATOR y TUTOR.` | La función no es una de las dos admitidas. |
| 0 | `No se pudo conectar con el servidor.` | No hubo respuesta del servidor. |

Para cualquier otro estado se muestran los textos genéricos de carga (`No se pudo cargar el historial de presupuestos.`) o de guardado (`No se pudo guardar el presupuesto.`). Antes de enviar cualquier cambio, el panel exige una **confirmación explícita** (paso en línea con **Confirmar**/**Cancelar**): la validación local corre al tocar **Guardar límites**, pero el backend recién se llama desde **Confirmar**.

## 5. Permisos

La pantalla de Modelos y las operaciones de credenciales/modelos son solo para `ADMIN`. La aplicación no oculta la ruta antes de navegar: el backend protege los endpoints; por eso un **Profesor** puede abrir la pantalla y recibir **403 / Rol requerido ausente** al cargar datos. En el laboratorio, el selector **Sesión de laboratorio** permite elegir **Admin de plataforma** (rol `ADMIN`), **Profesor** (`PROFESSOR`), **Profesor (solo lectura)** (`PROFESSOR_READ_ONLY`) y **Gestor académico** (`GESTOR`). Cambiá a **Admin de plataforma** para las tareas de esta sección.

El código de la UI no define una matriz de autorización separada para los otros tres roles ni distingue permisos entre ellos en estas rutas. No interpretes el 403 como falla de la rúbrica o del modelo: significa que falta el rol requerido para esa operación. Las corridas shadow usan el curso/cohorte del contexto y pueden tener políticas del servidor adicionales; si un rol no administrador obtiene 403, no intentes resolverlo cambiando UUIDs.

## 6. Flujo recomendado de punta a punta

1. Confirmá que estás en `http://localhost:4200` y elegí **Admin de plataforma** en **Sesión de laboratorio** cuando trabajes con Modelos.
2. En **Modelos**, verificá que haya un candidato de evaluador. Si no hay, registrá proveedor/modelo, probá conexión y completá el alta. Elegí tarjeta libre para evitar archivar otro modelo.
3. Fijá el modelo como **Modelo Objetivo de Calibración** con **Fijar como Objetivo**. Revisá que aparezca **ACTIVO:**.
4. Asigná el modelo adecuado a **Evaluador Automático** y al **Tutor Virtual Socrático** solo si corresponde a la operación prevista. La asignación no reemplaza el objetivo de calibración.
5. En las demás secciones del Workbench, prepará una rúbrica apropiada para Bases de datos 2025-2 (por ejemplo, perfil **Exigente**, **Normal** o **Permisiva**) y sus casos/Golden Set; elegí versiones existentes y coherentes con el curso.
6. Abrí **Ver Corridas Shadow →**. Pegá el UUID de la rúbrica candidata y ejecutá primero sobre **Golden set** cuando quieras una comparación reproducible con casos de referencia, o sobre **Conversaciones del tutor** cuando el objetivo sea revisar ese tipo de interacción. Ajustá muestras y umbral.
7. Interpretá recomendación y MAE: investigá `REVIEW`, y no avances con evidencia insuficiente (`INSUFFICIENT_DATA`). `PROCEED_TO_CALIBRATION` solo sugiere avanzar.
8. Volvé al flujo **Calibración** del curso para ejecutar una calibración formal con las versiones elegidas; revisá métricas y estabilidad y, según permisos, completá la activación allí. Shadow por sí solo nunca deja una calibración activa.
9. Si tu institución necesita además una comprobación global, usá **Admin Calibración & Auditoría → Calibración Institucional**. Esa corrida no reemplaza la calibración específica de Bases de datos 2025-2.

Los perfiles Exigente/Normal/Permisiva son ejemplos de rúbricas disponibles en el dominio; elegí la versión que efectivamente corresponda al curso. Esta pantalla no contiene un selector de perfil ni inventa versiones.

## 7. Solución de problemas

| Síntoma | Qué significa | Qué hacer |
|---|---|---|
| 403, CORS o `Rol requerido ausente` al abrir desde otro puerto | El laboratorio configura su origen para `http://localhost:4200`; abrir la app en otro puerto/origen provoca rechazo CORS. El 403 de administración también puede ser por rol. | Abrí exactamente `http://localhost:4200`. Para administración, elegí **Admin de plataforma**. No agregues headers de identidad a mano. |
| 401 o sesión vencida | No hay cookie de sesión válida o el login no se completó. | Recargá el Workbench y volvé a seleccionar la persona en **Sesión de laboratorio**. Si persiste, comprobá que el fake gateway esté activo y su sesión de laboratorio disponible. |
| Catálogo de modelos vacío | No hay modelos devueltos para esa sesión/modo, o falló el acceso. | Revisá sesión ADMIN, modo de datos y mensaje de error; luego registrá un proveedor/modelo si el catálogo realmente está vacío. |
| Historial Shadow vacío | No hay ejecuciones para el curso/cohorte del contexto actual. | Revisá la barra de contexto y lanzá una corrida; los historiales son por curso. |
| Proveedores vacíos o diálogo detenido cargando | No se recibió el catálogo de proveedores instalados. | Confirmá gateway, URL y sesión ADMIN; cerrá/reabrí el diálogo después de corregirlo. |
| `NO_SAMPLES` | La fuente seleccionada no produjo casos para comparar. | Probá el Golden Set correcto o seleccioná una fuente con conversaciones; verificá versión y curso. |
| `INVALID_RUBRIC` | La versión de rúbrica candidata no es válida para el replay. | Copiá el UUID de una versión existente y compatible con el curso. |
| `SHADOW_EXECUTION_FAILED` | Falló la ejecución shadow. | Revisá los datos de entrada, el estado del gateway y el mensaje de error disponible; si se repite, compartí el ID de corrida con soporte. |
| Falla **Probar conexión** | El proveedor no respondió con la credencial/modelo indicados. | Verificá credencial, URL base HTTPS e ID exacto del modelo. No se habilita **Registrar Modelo** hasta que la prueba sea exitosa. |
| Se canceló luego de guardar credencial | La credencial se persiste antes de crear el despliegue. | La credencial no se revierte al cancelar; reabrí el diálogo y completá un modelo o pedí al administrador que revise el alta existente. |
| Modo `MOCK` no coincide con el backend | `MOCK` responde con fixtures de semilla sin salir a la red; `LIVE` usa `/api/llm` a través del proxy. Los datos mockeados no son evidencia de persistencia real. | Para contrastar con el fake gateway/backend, cambiá a `LIVE` con el control **Cambiar a LIVE** de la barra de contexto. Para volver a fixtures, usá **Cambiar a MOCK**. |

## 8. Glosario

| Término | Significado en este Workbench |
|---|---|
| MAE | Error absoluto medio: promedio de las diferencias absolutas entre resultados comparados. En Shadow resume cuán lejos quedaron las puntuaciones de candidata y baseline. |
| Spread | Dispersión de resultados o métricas entre casos/repeticiones. No aparece como campo de la tabla Shadow; no lo confundas con MAE. |
| Golden Set | Colección/versionado de casos de referencia usados para evaluar comparativamente una rúbrica o calibración. |
| Rúbrica | Criterios y dimensiones con los que se evalúan respuestas. Exigente, Normal y Permisiva describen ejemplos de perfil; siempre elegí la versión concreta existente. |
| Pack | Paquete de rúbrica preparado para un curso, que agrupa/configura una rúbrica para reutilizarla en ese contexto. |
| Skill | Instrucción o capacidad reusable asociada al evaluador para orientar cómo interpreta/evalúa un tipo de tarea. |
| Preset | Configuración prearmada que facilita elegir parámetros iniciales. No es por sí sola una calibración activa. |
| Shadow | Replay paralelo e informativo de una rúbrica candidata contra la baseline activa; no emite scores ni activa cambios. |
| Rebase | Actualizar una rama de trabajo tomando como base cambios más recientes de otra rama/base; no es una acción de esta pantalla. |
| CANDIDATE | Modelo evaluador candidato, elegible en el selector de objetivo. |
| ACTIVE | Estado de modelo evaluador activo; se muestra como estado del evaluador, no equivale a la asignación de TUTOR. |
| DISABLED | Despliegue de evaluador deshabilitado. |
| QUEUED | Corrida Shadow creada y pendiente de ejecución. |
| RUNNING | Corrida Shadow en ejecución; el porcentaje indica progreso. |
| COMPLETED | Corrida finalizada; puede mostrar recomendación y MAE. |
| FAILED | Corrida fallida; el código de falla orienta la causa (`NO_SAMPLES`, `INVALID_RUBRIC`, `SHADOW_EXECUTION_FAILED`). |
| `PROCEED_TO_CALIBRATION` | Recomendación de considerar una calibración formal; no la inicia automáticamente. |
| `REVIEW` | Recomendación de revisar divergencias antes de decidir. |
| `INSUFFICIENT_DATA` | No hay evidencia suficiente para una recomendación concluyente. |

## 9. Observaciones para el equipo

- La ruta Shadow solicita `sampleSize` y `divergenceThreshold`, pero el HTML declara límites `min`/`max` sin validación visual propia; ante valores fuera de rango dependemos del servidor.
- En la pantalla de Shadow, **Golden Set (goldenSetVersionId)** no se exige antes de habilitar **Lanzar Ejecución**. El campo se omite del request si queda vacío aunque `Fuente` sea Golden set; el instructivo lo señala para que la persona lo complete.
- La pantalla y el modelo llaman “Modo Shadow” a un replay de rúbricas, y el propio modelo documentado aclara que no compara modelos. El nombre puede llevar a confusión.
- En Modelo Objetivo, la cabecera dice que recibe “corridas de calibración y ajustes de hiperparámetros”, mientras que Shadow es un replay de rúbrica, no del modelo objetivo. Conviene aclarar la relación exacta entre objetivo y calibración.
- El registro persiste la credencial antes de descubrir/probar/crear el deployment. La UI advierte que cancelar no la elimina; puede dejar credenciales sin modelo asociado.
- La pantalla Admin tiene filtros y resultados cuyos estados dependen de datos del entorno. El HTML y la lógica revisados no agregan una explicación de producto para cada estado arbitrario que devuelva backend.
- Los 403 no se previenen en el router: el usuario puede entrar a la ruta y recién recibir el mensaje al pedir el catálogo. El texto de error sugiere cambiar sesión, aunque conviene distinguir explícitamente permisos de cada operación.
