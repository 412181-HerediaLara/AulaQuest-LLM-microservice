# SDD — Robustez del parser de manuales de ayuda (índice, títulos partidos y formato de respuestas)

> **Estado:** IMPLEMENTADO en la rama `feature/rag-centro-ayuda` (mensaje de error, índice del PDF y títulos
> partidos), pendiente de revisión. Ver §6 para el estado del gate.
> **Fecha:** 2026-11-10 · **Servicio:** `llm-service` (Tema 07)
> **Extiende:** [`12-sdd-rag-manuales-ayuda.md`](12-sdd-rag-manuales-ayuda.md) (§8.1 carga y §8.4 estructura
> esperada del manual). **Origen:** la carga de los manuales de Docentes, Gestores y Estudiantes terminó en
> `FAILED` el 2026-11-10.
> **Sin cambios de contrato ni de base de datos:** ninguna parte toca OpenAPI, AsyncAPI ni Flyway.

## 1. Problema

Tres de los cuatro manuales cargados el 2026-11-10 quedaron en `FAILED` con el mismo motivo:

| Manual | Funcionalidad reportada |
|---|---|
| Docentes (PROFESSOR) | 4.4 |
| Gestores (GESTOR) | 13.26 |
| Estudiantes (STUDENT) | 15.20 |

Motivo guardado en `help_manuals.failure_reason`: «La funcionalidad N aparece más de una vez en el
manual». El mensaje era engañoso: ninguno de los manuales repetía una funcionalidad en el cuerpo.

## 2. Causa raíz (reproducida)

Se descargó el PDF de Gestores desde `help_manuals.pdf_bytes` (solo lectura), se extrajo el texto con
PDFBox 3.0.5 y se corrió el `HelpManualParser` real sobre las 40 páginas. Reprodujo el error exacto.

1. El PDF empieza con un **índice** (páginas 1 a 4) con puntos de relleno y número de página:
   `13.26 Quitar un email… ......38` y debajo `1. Lógica del Sistema… ....38`.
2. El parser lee esas líneas como encabezados reales (`FEATURE` y `HelpBlockType.fromHeading`, que usa
   `startsWith`). Normalmente las entradas del índice quedan sin contenido y se descartan
   (`filter(f -> !f.blocks().isEmpty())`).
3. La **última** entrada del índice sigue «abierta» con su apartado 5. Todo lo que venga después se le
   agrega, hasta que aparece la siguiente funcionalidad.
4. El cuerpo empieza con el título del grupo, que en el PDF se parte en dos líneas
   (`3. Desafíos: seguimiento académico de los` / `cursos`). `opensGroup()` solo cierra la entrada abierta
   si la línea **siguiente** es una funcionalidad del mismo grupo; con el título partido no se cumple.
5. Esas líneas se agregan al apartado 5 del 13.26 **del índice**, que ya no está vacío, sobrevive al filtro
   y choca con el 13.26 real del cuerpo → `rejectDuplicates` falla.

Por eso solo falla la última entrada del índice (4.4, 13.26 y 15.20 serían la última de cada manual; solo se
verificó el caso de Gestores).

### 2.1 Variantes probadas con el parser real (texto de Gestores)

| Variante | Resultado |
|---|---|
| Texto tal cual se subió | Falla: 13.26 duplicada |
| Título del grupo unido en una línea | OK, 30 funcionalidades |
| Sin índice | OK, 30 funcionalidades |
| Títulos de funcionalidad unidos, pero título de grupo partido | Falla igual |

### 2.2 Hallazgo secundario: títulos de funcionalidad cortados

Gestores v2 (sin índice) se activó bien: 35 páginas, 30 funcionalidades × 5 apartados = 150 chunks, todos con
embedding. Pero en **18 de 30** funcionalidades el título guardado quedó cortado en la primera línea, porque
el parser toma solo la línea del encabezado. Ejemplos: 4.2 «Usar el banco de preguntas y saber qué»
(falta «corrección no te corresponde») y 13.26 «…reenviar el enlace de» (falta «invitación»). No rompe la
carga, pero el título se muestra incompleto en el índice de funcionalidades y en las respuestas.

## 3. Decisiones

| # | Parte | Decisión | Estado |
|---|---|---|---|
| 1 | Mensaje de error | El motivo del fallo indica los **dos títulos y las dos páginas** de la funcionalidad repetida y sugiere revisar el índice y los títulos partidos. Los títulos se recortan a 80 caracteres para respetar `failure_reason varchar(500)`. | Implementado |
| 2 | Índice | El parser **ignora las líneas de índice**: las que terminan en puntos de relleno (`....`) y número de página, o en un número tras 2 o más espacios. Un manual con índice se carga igual que uno sin él. | Implementado |
| 3 | Títulos partidos | Las líneas que continúan el encabezado de una funcionalidad o de un grupo (hasta 2 líneas) se **unen al título**. | Implementado |
| 4 | Guía de armado del PDF | Con (2) y (3) el índice y los títulos partidos ya no son un problema; §5 queda como buena práctica. | Vigente |
| 6 | Viñetas y caracteres invisibles | `HelpManualParser` quita los caracteres de ancho cero (`U+200B`, `U+200C`, `U+200D`, `U+2060`, `U+FEFF`) y la viñeta inicial (`●`, `○`, `■`…) de cada línea antes de interpretarla. | Implementado |
| 7 | Formato de las respuestas del chat | `HelpAnswerComposer` no repite las etiquetas del manual: «Cómo funciona» muestra el propósito sin «Propósito y Concepto:», «Dónde encontrarlo» muestra solo la ruta, y los demás apartados muestran sus listas con sangría. | Implementado |
| 8 | Números de sección en el chat | Las respuestas del chat **no muestran** el número de la funcionalidad ni del área: ni al abrir la respuesta, ni en las opciones, ni en los índices. El área se nombra en las opciones solo si provienen de áreas distintas. La persona puede seguir escribiendo un número (`12.2`) y se resuelve igual; la API del Centro de ayuda sigue devolviendo `number`. | Implementado |
| 9 | Tamaño de la respuesta | Propuesta en §4.6, a confirmar. | Propuesto |
| 5 | Índice del PDF y Centro de ayuda | El Centro de ayuda **no usa el índice del PDF**: su listado sale de `help_manual_chunks` (grupo, número y título leídos de los encabezados del cuerpo, por `HelpFeatureQueryService`). El índice del PDF es solo para lectura humana y se descarta al indexar. | Verificado en código |

## 4. Diseño

### 4.1 Mensaje de error (implementado)

`HelpManualParser.rejectDuplicates` guarda la primera aparición de cada número y, al encontrar la segunda,
lanza `HelpPdfExtractionException` con:

> La funcionalidad 13.26 aparece dos veces: «<título 1>» (página 5) y «<título 2>» (página 39). Cada número
> debe ser único. Si el manual tiene índice, puede que sus líneas se lean como funcionalidades: revisá que
> ningún título quede cortado en dos líneas.

Una aparición en una página baja, con puntos de relleno en el título, delata una línea de índice. El texto
sigue conteniendo el número (`hasMessageContaining("12.2")` se mantiene). Es la misma
`HelpPdfExtractionException` (mapeada a `422` en `ApiExceptionHandler`; en la carga asíncrona el texto se
guarda en `help_manuals.failure_reason`); cambia solo el texto.

### 4.2 Ignorar el índice (implementado)

- `pageLines` descarta, antes de evaluar `FEATURE` y `NUMBERED`, toda línea que cumpla `TOC_LINE`: termina en
  puntos de relleno (`.`, `…`, `·`, 3 o más) seguidos del número de página, o en un número de página tras 2 o
  más espacios. Así una entrada de índice nunca abre una funcionalidad ni un apartado, y nada se le pega.
- Una entrada de índice partida en dos líneas tampoco molesta: la primera mitad abre una funcionalidad sin
  apartados (se descarta por vacía) y la segunda termina en puntos de relleno (se descarta).
- Alternativa descartada: exigir un apartado antes de aceptar funcionalidades; es frágil si el manual abre con
  una introducción.

### 4.3 Unir títulos partidos (implementado)

- **Funcionalidad:** tras un encabezado `N.M Título` y antes del primer apartado, hasta 2 líneas siguientes que
  no terminen en punto se anexan al título (tope de 300 caracteres, el de `feature_title`). Un párrafo
  descriptivo, que termina en punto, no se confunde con el título.
- **Grupo:** `groupTitleExtraLines` mira hasta 2 líneas adelante; si la que sigue es una funcionalidad del mismo
  grupo, esas líneas forman el título del grupo (`consume` devuelve cuántas consumió).
- **Límite conocido:** un título partido cuya continuación termine en punto no se une. No es habitual en
  títulos.

### 4.4 Formato de las respuestas del chat (caso reportado 2026-11-10)

Un chat real sobre el manual de Estudiantes mostró cuatro defectos. Todos se reprodujeron con el PDF activo
(`help_manual_chunks` de 3.1 y el PDF descargado) y se corrigieron:

| Síntoma en el chat | Causa | Corrección |
|---|---|---|
| `1. 1. Entrá a Cursos…` | El PDF deja `1.\u200B Entrá`. `HelpBlockRenderer` no reconocía «1.» + carácter invisible como ya numerado y le anteponía otro número. | `clean()` en el parser quita los invisibles; el renderer ve `1. Entrá` y no renumera. |
| `● Propósito y Concepto: …` y `○ Te falta…` | La viñeta (con `U+200B` pegado) pasaba tal cual a la base y a la respuesta. | `clean()` quita la viñeta inicial. |
| `Cómo funciona:` + `Propósito y Concepto:` (etiqueta repetida); `Dónde encontrarlo:` + `Ruta de Navegación Exacta:` | El composer mostraba la línea completa del manual. | `readable()` usa `HelpBlockItems`: propósito sin etiqueta, ruta sin etiqueta, listas con sangría. |
| `(3.5, Área 3)` en la lista de opciones y títulos cortados | Título de grupo (`3. Desafíos: resolver, entregar y seguir tus` / `intentos`) y de funcionalidad partidos en dos líneas; el grupo no se leía y caía en «Área N». | Parte 3 (§4.3): unión de títulos partidos. |

Resultado con el PDF real de Estudiantes: 33 funcionalidades, grupo «Desafíos: resolver, entregar y seguir tus
intentos» y 3.1 «Encontrar un desafío del curso y saber por qué está bloqueado»; la respuesta de 3.1 sale sin
viñetas, con pasos `1.` a `5.` y sin etiquetas repetidas.

**Los manuales ya indexados siguen con el formato anterior** (el texto se guarda ya procesado en
`help_manual_chunks.content`): hay que **volver a subir** cada PDF para que el chat lo use. No se tocó la base.

### 4.5 Sin números de sección en el chat (implementado)

`HelpAnswerComposer` deja de imprimir `(3.1)`, `(3.5, Área 3)`, `- 3.1 Título` y `- 3. Área`. Las opciones se listan
como `1) Título`; si las opciones son de áreas distintas se agrega `(Área)`. El texto «decime el número de la
funcionalidad» pasa a «Contame qué querés hacer». No cambia la API ni la resolución de «12.2» escrito por la
persona. Los tests que identificaban la funcionalidad por el número del texto (`HelpAdminManualChatTest.feature`)
ahora la identifican por el título citado.

### 4.6 Respuestas más cortas (propuesta, sin código)

**Cómo se decide hoy qué apartado se muestra** (`HelpQuestionAnalyzer`, sin IA): por palabras clave y en este orden:
errores («error», «no puedo»…), resultado («qué pasa»…), ubicación («dónde», «encuentro»…), lógica («qué es», «para
qué sirve»…) y procedimiento («cómo», «pasos»). Con una palabra clave se muestra **un** apartado (el procedimiento
agrega la ubicación). Sin ninguna, o tras elegir una opción de una lista («2»), se muestra la respuesta completa:
propósito, ubicación y pasos.

**Por qué el chat respondió con toda la sección:** al elegir la opción «2» se pierde la intención de la pregunta
original y el mensaje «2» no tiene palabras clave.

**Propuesta:**
1. Recordar el apartado pedido en la pregunta original mientras hay opciones pendientes, para que «2» responda
   solo eso.
2. Sin palabra clave, responder **solo los pasos** con la ruta en una línea, y ofrecer el resto al final
   («Preguntame por qué es, qué esperar o los errores comunes»). El propósito se muestra solo si se pregunta
   «qué es / para qué sirve».
3. Mantener el corte de 700 caracteres con «seguir» como red de seguridad.

Sin cambios de contrato ni de datos. Decisión abierta: confirmar (1) y (2).

## 5. Buenas prácticas para armar el PDF

1. **Sin índice** dentro del PDF (la opción más segura; probada con el parser real).
2. Si se conserva el índice: el cuerpo arranca con el título del grupo **entero en una línea**
   (`3. Desafíos: seguimiento académico de los cursos`), seguido de inmediato por la primera funcionalidad
   (`3.1 …`). Nada entre el índice y ese título: un párrafo de introducción se pegaría a la última entrada.
3. Cada funcionalidad empieza una línea con `N.M Título`, con número único en el cuerpo.
4. Los cinco apartados se llaman `1. Lógica del Sistema…`, `2. Ubicación…`, `3. Procedimiento…`,
   `4. Resultado…` y `5. Errores Comunes…`, en ese orden.
5. Títulos de funcionalidad en una sola línea (acortar o reducir la fuente), para que no se guarden cortados.

## 6. Pruebas

- `HelpManualParserTest` (20 tests, 0 fallos; el último cubre viñetas, invisibles y numeración): mensaje de duplicados con títulos y páginas; mensaje por debajo de
  500 caracteres; índice ignorado aun con título de grupo partido; título de funcionalidad partido unido;
  párrafo terminado en punto no se une; funcionalidad repetida en el cuerpo sigue rechazada aun con índice.
- **Prueba con el PDF real de Gestores** (el que falló, 40 páginas, con índice): el parser real devuelve 30
  funcionalidades, con los 30 títulos y los 3 títulos de grupo completos. Antes fallaba con 13.26 duplicada.
- `HelpAnswerComposerTest`: dos casos nuevos (etiquetas y listas sin repetir; pasos sin doble numeración ni
  viñetas). Se actualizaron las aserciones de tres tests (`HelpAnswerComposerTest`, `HelpAdminManualChatTest`,
  `HelpChatServiceTest`) que fijaban el formato anterior con la etiqueta del manual repetida; ese era el
  comportamiento a cambiar, no se eliminó ni se comentó ningún test.
- Gate obligatorio (AGENTS.md §6.D): `git diff --check`, `./mvnw clean compile`, `./mvnw verify`,
  `./mvnw jacoco:report`. Resultado en la entrega.

## 7. Verificación en servidor (2026-11-10, solo lectura)

| Manual | Estado final |
|---|---|
| ADMIN v1 | ACTIVE, 29 páginas, 120 chunks |
| STUDENT v3 (`..._corregido_v3.pdf`) | ACTIVE, 42 páginas, 165 chunks |
| GESTOR v2 (`... Gestores (1).pdf`, sin índice) | ACTIVE, 35 páginas, 150 chunks, 30 funcionalidades |
| PROFESSOR v1 | FAILED (4.4 duplicada); pendiente de resubir sin índice |

Los intentos fallidos anteriores de STUDENT y GESTOR se borraron desde la consola.

## 8. Riesgos y decisiones abiertas

- **Falsos positivos en `TOC_LINE`:** una línea legítima del cuerpo que termine en un número tras 2 o más
  espacios, o en puntos suspensivos y un número, se descartaría. En PDF extraído con PDFBox los espacios
  internos suelen ser simples; se revisó el PDF de Gestores completo sin descartes indebidos (30 de 30
  funcionalidades, 5 apartados cada una).
- **Manuales ya cargados con títulos cortados:** Gestores v2 se indexó con 18 títulos cortados (parser anterior).
  Hay que **volver a subir** el PDF (con o sin índice) para que se guarden completos. No se hizo ninguna
  escritura en el servidor.
- **Docentes** sigue en `FAILED` (4.4 duplicada) hasta resubirlo; con el parser nuevo puede subirse con índice.
- **Fuera de alcance:** cambiar el tamaño máximo, el formato admitido o el flujo de reemplazo de manuales.
