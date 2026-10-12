# Moderación: guion de la demo del panel (MOD-H13a · H13a-T06)

> **Para qué sirve:** mostrar en unos 10 minutos cómo decide el moderador y qué hace cuando una IA falla.
> **Alcance:** solo el panel de IAs en uso, el chat simulado y el historial. Las pestañas **Corpus** y
> **Política** (editar el corpus, calibrar, activar) son MOD-H13b y todavía no existen.

## 0. Lo que hay que decir primero

- Las IAs de esta demo son **simuladas**: no llaman a ningún proveedor real, no gastan cuota y no necesitan
  API key. La pantalla lo avisa con el cartel **SIMULADO**.
- Todo lo que muestra el panel (modo de ruteo, orden, timeouts, breakers, historial) sale del servicio en
  ejecución. Nada está escrito a mano en la pantalla.
- El historial **nunca** muestra el texto de los alumnos: solo lo que el moderador guarda.

## 1. Preparación

Necesitás Docker y dos repos: `tpi-llm` (el servicio) y `Doc-Tpi-Programacion` (la pantalla, carpeta
`llm-service/llm-workbench`, rama con la consola `/moderacion`).

```bash
# En tpi-llm: servicio con perfil demo + gateway de laboratorio en :8080
scripts/up.sh moderacion -- -d
```

```bash
# En llm-service/llm-workbench: la pantalla apuntando al gateway
npm run start:local
```

Abrí `http://localhost:4200/moderacion`.

**Antes de empezar, dejá el estado limpio** (todas las IAs arriba):

1. Apretá **Levantar todos** en la sección 3.
2. Confirmá que ambos breakers dicen `CLOSED` y que la cola dice `0`.

El historial **conserva las decisiones de corridas anteriores**: las filas viejas aparecen debajo de las
nuevas. No es un error; se reconocen por la hora y por la clave.

## 2. Recorrido

Cada caso es un botón de la sección 1: carga el mensaje, deja las IAs como el caso las necesita y lo envía.

### Paso 1 · Mirar el panel (sección 3)

Mostrá, antes de enviar nada:

| Qué se ve | Cómo se lee |
|---|---|
| **Modo de ruteo** | `Round Robin (se turnan)`: las IAs se reparten los mensajes. En producción el modo por defecto es `PRIORITY`: decide la primera y la segunda es el respaldo. |
| **Orden** | Lugar de cada IA en el orden configurado: `llama-guard` 1.º, `omni-moderation` 2.º. |
| **Timeout** | `llama-guard` tiene 1800 ms propios; `omni-moderation` usa el general. |
| **Breaker** | `CLOSED` = se la llama con normalidad. Está escrito, no solo coloreado. |
| **SIMULADO** | Junto al modo de ruteo y en el título. |

### Paso 2 · Caso 2: charla amistosa → pasa

Botón **"Boludo" amistoso**. Resultado esperado y observado: `ALLOW LOW`, categoría `—`.
Idea para decir: una palabra fuerte entre amigos, con contexto, no es un bloqueo.

### Paso 3 · Caso 3: insulto → bloqueo

Botón **Insulto en una discusión**. Resultado: `BLOCK MEDIUM` con una categoría.
Idea para decir: la categoría es solo para el docente o el ADMIN; el chat no se la muestra al alumno.

> **Ojo:** la categoría puede ser `OFFENSIVE` o `HARASSMENT` para la misma frase, según qué IA responda
> (se observó ambas). La severidad es la misma. Si alguien lo nota, es normal: son dos IAs simuladas con
> criterios distintos de categoría, y lo que se compara entre ellas es la **severidad**.

### Paso 4 · Caso 4: amenaza → bloqueo alto

Botón **Amenaza velada**. Resultado: `BLOCK HIGH` con categoría `THREAT`.
Idea para decir: las amenazas suben a severidad alta; en la plataforma eso avisa al docente.

### Paso 5 · Caso 5: reintento de red

Botón **Reintento de red del caso 3** (hay que haber corrido el caso 3 antes). Resultado: el **mismo**
`decision_id` y **el contador de llamadas del panel no sube**.
Idea para decir: si el chat reenvía el mismo mensaje con la misma clave, se devuelve lo ya decidido y no se
gasta otra llamada a una IA.

### Paso 6 · Caso 7: todas las IAs caídas

Botón **Todos los proveedores caídos**. Resultado: `PENDING`, y en el panel **En la cola: 1**.
Idea para decir: si no se puede verificar, **nunca se aprueba por defecto**: el mensaje queda retenido.

Después apretá **Levantar todos** y esperá unos segundos. Resultado: la cola baja a `0` y en el historial
aparece una fila `BLOCK MEDIUM` cuya columna **Reemplaza a** apunta a la fila `PENDING`.

### Paso 7 · Caso 6: una IA caída (opcional)

Botón **omni caído**. Resultado esperado según el caso: lo decide `llama-guard`.
**Cuidado:** este paso y la apertura del breaker no se verificaron en la corrida con la que se escribió el
guion (ver sección 4). Ensayalo antes de mostrarlo.

## 3. Si algo no sale

| Qué pasa | Qué hacer |
|---|---|
| La sección 3 dice "No hay datos" | El servicio no está arriba o no tiene el perfil `demo`: revisá `docker ps` y que se haya levantado con `scripts/up.sh moderacion`. |
| Aparece un aviso rojo "El moderador respondió 502" | El gateway no alcanza al servicio. Esperá a que `llm-service` esté `healthy` y volvé a probar. La pantalla no se congela y no reenvía sola. |
| `up.sh` falla con "container name /llm-service is already in use" | Quedó un stack anterior parado. Relanzá con `COMPOSE_PROJECT_NAME=llmdemo` (reutiliza sus contenedores y no borra volúmenes). |
| El caso 5 pide "Primero enviá el caso 3" | Es a propósito: el reintento necesita la clave del caso 3. |
| Un `PENDING` tarda en resolverse | En esta demo la cola reintenta cada 2 a 5 segundos. Si las IAs siguen caídas, no se resuelve: levantalas. |

## 4. Qué se verificó y qué no

Este guion se escribió después de correr el flujo real contra el stack demo (el 2026-10-12). Se comprobó:

- casos 2, 3, 4 y 5 por el gateway (`ALLOW LOW`, `BLOCK MEDIUM`, `BLOCK HIGH THREAT`, y el reintento con el
  mismo `decision_id` sin subir el contador);
- caso 7 de punta a punta: `PENDING`, cola en 1, y la cola lo resolvió como `BLOCK MEDIUM` con la fila final
  enlazada a la pendiente;
- un pedido sin `sender_id`: 400 en formato RFC 7807;
- el servicio parado: el gateway responde 502 y todo se recupera al volver;
- la pantalla mostrando modo de ruteo, orden, timeouts, breakers, categoría y el cartel SIMULADO.

**No se verificó en esa corrida:** el caso 6 (una sola IA caída) ni la **apertura del breaker** (`OPEN`).
En la demo el breaker abre tras 5 llamadas con al menos la mitad fallidas y se reintenta a los 5 segundos
(`application-demo.yml`); hay que ensayarlo antes de mostrarlo. No se anotan latencias en el guion porque
cambian de una corrida a otra.

## 5. Qué no se muestra todavía (MOD-H13b)

- Editar el corpus (alta, edición, baja) desde la pantalla.
- Calibrar, previsualizar, activar y volver atrás la política.
- Un interruptor para usar IAs reales con confirmación. Hoy la demo es solo simulada; usar IAs reales
  gasta cuota y requiere aprobación del equipo.
