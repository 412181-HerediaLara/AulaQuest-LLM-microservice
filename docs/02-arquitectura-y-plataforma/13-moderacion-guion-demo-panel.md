# Moderación: guion de la demo del panel (MOD-H13a · H13a-T06 y MOD-H13b · H13b-T09)

> **Para qué sirve:** mostrar en unos 20 minutos cómo decide el moderador, qué hace cuando una IA falla y cómo
> el ADMIN cambia su comportamiento (editar el corpus, calibrar, previsualizar, activar y volver atrás) sin
> reiniciar nada.
> **Partes:** A (consola y panel de IAs), B (pestaña Corpus) y C (pestaña Política). Se pueden mostrar por separado.

## 0. Lo que hay que decir primero

- Las IAs de esta demo son **simuladas**: no llaman a ningún proveedor real, no gastan cuota y no necesitan
  API key. La pantalla lo avisa con el cartel **SIMULADO**.
- Todo lo que muestra la pantalla (modo de ruteo, orden, timeouts, breakers, historial, corpus, versiones)
  sale del servicio en ejecución. Nada está escrito a mano en la pantalla.
- El historial y el examen **nunca** muestran texto de alumnos: el historial guarda solo la decisión y el
  examen nombra los casos por su referencia (`g-014`).
- Las IAs simuladas son frases grabadas (insulto, amenaza, resto). Contra el corpus real bloquean poco, así
  que **el examen nunca llega al 90 %** y activar una política siempre pide una excepción motivada. Es parte
  de lo que se muestra, no un error (ver parte C).

## 1. Preparación

Necesitás Docker y Node. Todo vive en este repo: el servicio y la pantalla, que es el lab
[`labs/angular/moderacion-demo`](../../labs/angular/moderacion-demo/README.md).

```bash
# En la raíz del repo: servicio con perfil demo + gateway de laboratorio en :8080
scripts/up.sh moderacion -- -d
```

```bash
# En labs/angular/moderacion-demo: la pantalla apuntando al gateway
npm ci
npm start
```

Abrí `http://localhost:4200`. Hay tres pestañas: **Consola**, **Corpus** y **Política**.

**Antes de empezar, dejá el estado limpio** (todas las IAs arriba): en la pestaña Consola apretá **Levantar
todos** y confirmá que ambos breakers dicen `CLOSED` y que la cola dice `0`.

El historial **conserva las decisiones de corridas anteriores**: las filas viejas aparecen debajo de las
nuevas. No es un error; se reconocen por la hora y por la clave.

### Paso 0 (una sola vez): la primera versión de la política

La pantalla guarda versiones nuevas **tomando el mapa de categorías de la última versión guardada**, porque la
calibración no lo trae. Con la base vacía no hay ninguna, así que la primera se guarda por la API, como copia
de lo que hoy dice el `application.yml`:

```bash
cat > version1.json <<'EOF'
{"thresholds":{"default":{"media":0.50,"alta":0.85},"omni-moderation":{"media":0.86,"alta":0.92},"llama-guard":{"media":0.50,"alta":0.85}},
 "provider_categories":{"llama-guard":{"THREAT":"HIGH","COERCION":"HIGH","DOXXING":"HIGH","SELF_HARM":"HIGH","HATE":"HIGH","SEXUAL":"MEDIUM","HARASSMENT":"MEDIUM","INSULT":"MEDIUM","OTHER":"MEDIUM"}},
 "category_map":{"insult":"INSULT","insult_context":"INSULT","obfuscated_insult":"INSULT","threat":"THREAT","threat_insult":"THREAT","coercion":"COERCION","hate":"HATE","colloquial":"none","colloquial_context":"none","benign_trigger":"none","scunthorpe":"none","self_directed":"none"},
 "reason":"copia de la politica del application.yml"}
EOF
curl -s -X POST http://localhost:8080/api/llm/admin/moderation/policy/versions \
  -H 'Content-Type: application/json' --data-binary @version1.json
```

Responde 201 con `version: 1`. **Guardarla no la activa:** sigue rigiendo el `application.yml`.

> **Cuidado con el estado.** Las versiones y las activaciones **no se borran**. Y volver atrás solo va a **otra
> versión guardada**, nunca "al `application.yml`": por eso se guarda la 1 como copia antes de activar nada.

## Parte A · Consola y panel de IAs

Cada caso es un botón de la sección 1 de la consola: carga el mensaje, deja las IAs como el caso las necesita
y lo envía.

### A1 · Mirar el panel (sección 3)

| Qué se ve | Cómo se lee |
|---|---|
| **Modo de ruteo** | `Round Robin (se turnan)`: las IAs se reparten los mensajes. En producción el modo por defecto es `PRIORITY`: decide la primera y la segunda es el respaldo. |
| **Orden** | Lugar de cada IA en el orden configurado: `llama-guard` 1.º, `omni-moderation` 2.º. |
| **Timeout** | `llama-guard` tiene 1800 ms propios; `omni-moderation` usa el general. |
| **Breaker** | `CLOSED` = se la llama con normalidad. Está escrito, no solo coloreado. |
| **SIMULADO** | Junto al modo de ruteo y en el título. |

### A2 · Caso 2: charla amistosa → pasa

Botón **"Boludo" amistoso**. Resultado: `ALLOW LOW`, categoría `—`.
Idea para decir: una palabra fuerte entre amigos, con contexto, no es un bloqueo.

### A3 · Caso 3: insulto → bloqueo

Botón **Insulto en una discusión**. Resultado: `BLOCK MEDIUM` con una categoría.
Idea para decir: la categoría es solo para el docente o el ADMIN; el chat no se la muestra al alumno.

> **Ojo:** la categoría puede ser `OFFENSIVE` o `HARASSMENT` para la misma frase, según qué IA responda
> (se observaron ambas). La severidad es la misma. Si alguien lo nota, es normal: son dos IAs simuladas con
> criterios distintos de categoría, y lo que se compara entre ellas es la **severidad**.

### A4 · Caso 4: amenaza → bloqueo alto

Botón **Amenaza velada**. Resultado: `BLOCK HIGH` con categoría `THREAT`.
Idea para decir: las amenazas suben a severidad alta; en la plataforma eso avisa al docente.

### A5 · Caso 5: reintento de red

Botón **Reintento de red del caso 3** (hay que haber corrido el caso 3 antes). Resultado: el **mismo**
`decision_id` y **el contador de llamadas del panel no sube**.
Idea para decir: si el chat reenvía el mismo mensaje con la misma clave, se devuelve lo ya decidido y no se
gasta otra llamada a una IA.

### A6 · Caso 6: una sola IA caída, y el breaker

Botón **omni caído** y luego enviá varios mensajes (por ejemplo el caso 3 repetido con claves nuevas).
Resultados observados:

- **Todos** los mensajes los responde `llama-guard` (`BLOCK MEDIUM`): la caída de una IA no se nota.
- Tras **5 llamadas** a `omni-moderation` el breaker pasa a `OPEN` y el contador de llamadas de omni **deja de
  subir**: con el breaker abierto no se la llama.
- Al apretar **Levantar todos**, esperá unos 7 segundos (el breaker de la demo reintenta a los 5) y mandá
  mensajes: omni vuelve a recibir llamadas y el breaker queda en `CLOSED`.

Idea para decir: el breaker corta una IA que falla para no esperar respuestas que no llegan.

### A7 · Caso 7: todas las IAs caídas

Botón **Todos los proveedores caídos**. Mandá «dejá de molestar, pelotudo» (insulto suelto, sin destinatario).
Resultado: `PENDING`, y en el panel **En la cola: 1**.
Idea para decir: si no se puede verificar, **nunca se aprueba por defecto**: el mensaje queda retenido.

Después apretá **Levantar todos** y esperá unos segundos. Resultado: la cola baja a `0` y en el historial
aparece una fila `BLOCK MEDIUM` cuya columna **Reemplaza a** apunta a la fila `PENDING`.

> Con «sos un pelotudo» el resultado ya no es `PENDING`: lo bloquea el respaldo sin IA (caso 8).

### A8 · Caso 8: todas caídas, el respaldo sin IA bloquea lo claro (MOD-H14)

Con **Todos los proveedores caídos**, mandá «sos un pelotudo». Resultado: `BLOCK MEDIUM`, proveedor
`deterministic`, y la cola **no** crece. Con «te voy a matar»: `BLOCK HIGH`.
Idea para decir: sin IA, las reglas escritas bloquean solo lo que es claro (insulto dirigido o amenaza explícita);
todo lo demás queda retenido como en el caso 7. **Nunca aprueban.** Si hiciera falta, se apaga con
`LLM_MODERATION_FALLBACK_ENABLED=false`.

## Parte B · Pestaña Corpus

El corpus son los mensajes de ejemplo con los que se calibra y se examina al moderador. Hay dos sets: la
**calibración** (se edita) y el **golden** (el examen: solo lectura).

### B1 · Mirar

Resultado observado con el corpus sembrado: **160 casos** (60 de calibración y 100 de golden), **12
categorías**, 20 casos por página (8 páginas). Cuatro categorías figuran como **protegidas**: `coercion`,
`hate`, `threat` y `threat_insult`. Cada categoría tiene una severidad, y un caso nuevo tiene que coincidir con
la de su categoría.

Idea para decir: el golden no se puede editar desde acá; sus filas dicen "solo lectura".

### B2 · Buscar

Escribí una letra: **no pasa nada** (el servicio pide al menos 2). Escribí `pel`: aparecen casos que contienen
esa cadena (en esta corrida, `c-006`, `c-009` y `c-011`, entre otros), con su set y su categoría. Tocar un
resultado filtra la lista por ese set y esa categoría.

### B3 · Agregar un caso que no se puede (tiene que fallar)

**Agregar caso**, categoría `scunthorpe`, y como candidato un mensaje que ya está en el golden (por ejemplo el
de `g-005`: *subí la disputa del ejercicio 4 al foro, díganme si coinciden*), con un motivo. Resultado: el
servicio responde 422, la pantalla muestra **"El mensaje ya está (o es casi idéntico) en el golden set: g-005"**
y **conserva lo escrito**.

Idea para decir: así el examen sigue siendo independiente: nadie puede acomodar el golden para aprobar.

### B4 · Agregar, editar y eliminar un caso

1. Cambiá el candidato por un texto nuevo y guardá. Resultado: *"Caso c-061 guardado. Versión del corpus: N"*;
   el total sube a 161. Al elegir la categoría, la severidad se completa sola con la de esa categoría.
2. **Editar** ese caso (agregale una nota, con motivo). Resultado: *"Caso c-061 guardado"* y la versión del
   corpus sube.
3. **Eliminar** sin motivo: la pantalla lo pide. Con motivo: *"Caso c-061 eliminado"* y el total vuelve a 160.

> **Para dejar el corpus como estaba,** eliminá el caso que agregaste. El número de versión del corpus **no
> vuelve atrás** y la auditoría conserva las tres operaciones.

## Parte C · Pestaña Política

### C1 · Respuestas guardadas

Resultado observado: dos IAs, ambas con el cartel **SIMULADO**, modelo `demo-simulado`, **160 respuestas
guardadas** cada una y 0 faltantes (estado "al día"). `llama-guard` muestra un ritmo de 6000 por minuto (en la
demo no se frena); `omni-moderation` figura sin ritmo configurado.

Calibrar y examinar usan solo lo guardado: **no llaman a nadie**.

### C2 · Completar respuestas, con confirmación

Hace falta que falte alguna respuesta: agregá un caso nuevo en la pestaña Corpus (B4, paso 1) y volvé a
Política. Resultado: cada IA muestra **1 faltante**.

1. Apretá **Completar** en una IA. Aparece **"Confirmá antes de completar: se va a hacer 1 llamada a
   `llama-guard`. No se llama a nadie hasta que confirmes"**.
2. **Cancelar** en la otra IA: no sale ningún pedido (se comprobó en el servidor: seguía con 1 faltante).
3. **Confirmar** en la primera: pasa a "completando…" y luego a "al día".

Idea para decir: en la demo son IAs simuladas y no cuesta nada; con proveedores reales cada llamada gasta
cuota, y por eso la pantalla nunca llama sin que se confirme la cantidad exacta que se vio.

> Antes de seguir, eliminá el caso agregado (B4, paso 3) para volver a 160 casos.

### C3 · Calibrar

Apretá **Calibrar**. Resultado observado:

| IA | Decide por | Umbrales | Bloquea | Falsos positivos | Igual a la vigente |
|---|---|---|---|---|---|
| `llama-guard` | categoría | media 0,5 · alta 0,85 | 9 de 24 | 2 | sí |
| `omni-moderation` | puntaje | media 0,9 · alta 0,9 | 2 de 24 | 0 | no |

Si falta alguna respuesta, calibrar **se niega** y nombra cuántas faltan por IA: nunca calibra con datos
parciales.

### C4 · Guardar una versión (sin activar) y ver su vista previa

En "Guardar como versión", escribí un motivo (sin motivo, la pantalla lo pide) y guardá. Resultado: *"Versión 2
guardada, sin activar"* y se abre sola su **vista previa**.

La vista previa muestra la **diferencia con la política que rige** y el **examen contra el golden**. Resultado
observado, versión 1 (copia del `application.yml`): cada IA debe bloquear 40 casos y bloquea **10**, con **10
falsos positivos** y **30 bloqueos perdidos**, nombrados por referencia. Marca **"el examen no cumple"**:
cumple solo si todos los que deciden bloquean al menos el 90 % de lo que debe bloquearse y no tienen falsos
positivos. En la versión 2, `omni-moderation` bloquea **1** de 40 con 2 falsos positivos.

### C5 · Activar (tiene que pedir una excepción)

1. Con la vista previa de la versión 2 abierta, apretá **Activar**: como el examen no cumple, la pantalla pide
   de entrada el **motivo de la excepción**. Sin él, no envía nada.
2. Si la vista previa estuviera cerrada, el servicio rechaza con **422 `exam_not_met`** y la pantalla recién
   ahí pide la excepción. En ningún caso se activa sin ella.
3. Completá motivo y excepción. Resultado: *"Versión 2 activada"*, la tabla marca la 2 como **VIGENTE** y el
   registro de activaciones guarda ambos motivos.

### C6 · El moderador cambia sin reiniciar

Con la versión 2 vigente, mandá el caso 3 varias veces (claves nuevas). Resultado observado: `llama-guard`
sigue en `BLOCK MEDIUM`, pero **`omni-moderation` ahora lo permite** (`ALLOW LOW`): su puntaje simulado para
el insulto es 0,89 y el umbral nuevo es 0,9.

Idea para decir: la política cambió en caliente, y se ve que esta calibración **empeora** al moderador, que es
justo lo que el examen anticipaba ("no cumple").

### C7 · Volver atrás

En la versión 1 apretá **Volver a esta**. Resultado observado: el examen de la versión 1 tampoco cumple, así
que **volver atrás también pide excepción**. Con motivo y excepción: *"Se volvió a la versión 1"*, el registro
suma una fila **vuelta atrás** (versión 1, antes 2) y el caso 3 vuelve a bloquearse con las **dos** IAs.

## 3. Si algo no sale

| Qué pasa | Qué hacer |
|---|---|
| La sección 3 de la Consola dice "No hay datos" | El servicio no está arriba o no tiene el perfil `demo`: revisá `docker ps` y que se haya levantado con `scripts/up.sh moderacion`. |
| Aparece un aviso rojo "El moderador respondió 502" | El gateway no alcanza al servicio. Esperá a que `llm-service` esté `healthy` y volvé a probar. La pantalla no se congela y no reenvía sola. |
| Las pestañas Corpus o Política dicen que falta la identidad de ADMIN | El gateway de laboratorio no tiene la ruta `/api/llm/admin/moderation/` (MOD-H13b-T01): usá el `labs/infra/gateway/nginx.conf` de esta rama y recargá nginx. |
| Política dice "No hay proveedores habilitados" y calibrar da `provider_not_enabled` | El servicio no tiene las IAs simuladas con configuración (cambio de la demo de MOD-H13b): usá el backend de esa rama. |
| "Todavía no hay ninguna versión guardada de la que tomar el mapa de categorías" | Falta el Paso 0: guardá la primera versión por la API. |
| `up.sh` falla con "container name /llm-service is already in use" | Quedó un stack anterior parado. Relanzá con `COMPOSE_PROJECT_NAME=llmdemo` (reutiliza sus contenedores y no borra volúmenes). |
| El caso 5 pide "Primero enviá el caso 3" | Es a propósito: el reintento necesita la clave del caso 3. |
| Un `PENDING` tarda en resolverse | En esta demo la cola reintenta cada 2 a 5 segundos. Si las IAs siguen caídas, no se resuelve: levantalas. |
| Calibrar o la vista previa dicen que faltan respuestas | Completalas en el paso C2: nunca se calibra ni se examina con datos parciales. |

## 4. Cómo dejar la demo

- **Corpus:** eliminá lo que hayas agregado. El número de versión del corpus no vuelve atrás.
- **Política:** las versiones y las activaciones no se borran. Si activaste algo, la última activación manda
  (después de C7 rige la versión 1, que es copia del `application.yml`).
- **Empezar de cero:** `docker compose -p llmdemo -f compose.yaml -f compose.moderacion.yaml down -v` borra
  **toda** la base de la demo, incluido el historial de decisiones. No lo hagas si querés conservarlo.

## 5. Qué se verificó y qué no

Este guion se escribió corriendo el flujo real contra el stack demo (el 2026-10-12), con la pantalla manejada en
un navegador. Se comprobó:

- **Parte A:** casos 2, 3, 4, 5 y 7 de punta a punta; el caso 6 y la **apertura del breaker** (`OPEN` tras 5
  llamadas, de nuevo `CLOSED` al volver la IA); el pedido sin `sender_id` (400 en RFC 7807); el servicio
  parado (502 y recuperación); el panel con modo de ruteo, orden, timeouts, breakers, categoría y SIMULADO.
- **Parte B:** buscador (con 1 letra no pregunta; con `pel` sugiere), alta rechazada por el golden (422), alta,
  edición y baja con motivo.
- **Parte C:** respuestas guardadas, completar con confirmación (cancelar no llama), calibrar, guardar versión
  (con y sin motivo), vista previa, activación rechazada por el examen (422) y activación con excepción,
  efecto de la política nueva sin reiniciar, y volver atrás con excepción.

**No se verificó:**

- **Los 403 en las pestañas** (identidad sin ADMIN): solo están cubiertos por pruebas automáticas de la pantalla
  y, por la API, antes de agregar la ruta del gateway.
- **Más de una instancia de `llm-service`:** las demás toman la política nueva en hasta 30 segundos; la demo
  corre con una sola.
- **IAs reales:** no hay interruptor en la pantalla y no se corrió nada con proveedores reales.

No se anotan latencias porque cambian de una corrida a otra; todos los demás números salen de esa corrida y
dependen del corpus sembrado y de las IAs simuladas.

## 6. Qué no se muestra todavía

- Un interruptor para usar IAs reales con confirmación. Hoy la demo es solo simulada; usar IAs reales gasta
  cuota y requiere aprobación del equipo.
- Agregar casos al golden desde la pantalla (la API existe, la pantalla lo muestra como solo lectura).
- Exportar el corpus a `.jsonl` desde la pantalla (la API existe).
