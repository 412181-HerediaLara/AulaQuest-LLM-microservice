> Actualización G03 (2026-10-24): NO_AI y cuota interna conservan ALLOW determinista explícito; UNKNOWN y agotamiento técnico sin evidencia usan PENDING/EXPIRED. Ver [matriz vigente](../06-operacion-calidad-y-pruebas/moderacion-cierre-tecnico.md).

# Moderador de respaldo sin IA

> **Fecha:** 2026-10-17 · **Estado:** diseño para aprobar; nada implementado
> **Relacionado:** el contrato con chat ([`CONTRATO-MODERACION-LLM-CHAT.md`](../contracts/CONTRATO-MODERACION-LLM-CHAT.md)),
> el orden de proveedores ([`19-moderacion-orden-de-proveedores.md`](19-moderacion-orden-de-proveedores.md)) y el
> corpus ([`moderacion-corpus/README.md`](../contracts/moderacion-corpus/README.md)).

---

## 1. Para qué

Cuando las IAs no pueden responder (se cayeron, se pasaron del tiempo o se quedaron sin cupo), hoy **todo**
candidato queda `PENDING` y espera a que vuelvan. Eso incluye amenazas explícitas que cualquiera reconoce a simple
vista.

El respaldo es un juez **sin IA, con reglas escritas**, que actúa solo en ese momento:

- **bloquea lo claro** en el momento;
- **todo lo demás sigue `PENDING`**, igual que hoy;
- **nunca aprueba**.

Mientras alguna IA responda, el respaldo no interviene.

> **Actualización 2026-10-23 (contrato §3.3).** Lo de arriba vale para un **corte pasajero**. Si la IA está
> **sin cuota del día** (los *breakers* abiertos siguen como corte pasajero), el respaldo decide como en un
> curso sin IA: lo que no marca se **publica** (`ALLOW deterministic`) y la posible autolesión va al docente
> enseguida (`EXPIRED`). Si agota reintentos por un fallo técnico sin evidencia, no aprueba: emite EXPIRED. Con el respaldo apagado, sin IA nunca
> se publica nada.

## 2. Metas, no-metas y anti-metas

**Metas**

1. Bloquear insultos dirigidos a una persona y amenazas explícitas aunque no haya IA.
2. Ante una posible autolesión, avisar **en el momento** al docente del curso y al admin, aunque no haya IA.
3. Que la posible autolesión sea lo **primero** que se re-modere cuando la IA vuelve.
4. Que cada cambio en las reglas se mida contra el corpus en CI.

**No-metas**

- Reemplazar a las IAs. El respaldo no decide si hay alguna IA disponible.
- Mejorar el diccionario de chat (Capa 1). Es de chat.
- Editar las reglas desde el backoffice. Por ahora, son un archivo en el repo.
- Tocar el flujo viejo (`ModerationDegradationService`). No lo usa el contrato.

**Anti-metas (si pasa esto, fracasó aunque funcione)**

- Que bloquee mensajes inocentes («gracias forro, me salvaste»). Sin IA no hay quien lo corrija, salvo una apelación.
- Que **apruebe** algo. Rompe la regla del contrato: «Nunca hay `ALLOW` automático» (§4.1).
- Que **bloquee en silencio** una autolesión. Esconde a alguien que necesita ayuda.
- Que bloquee una amenaza como `MEDIUM`. Con `MEDIUM` el docente no recibe aviso.

## 3. Qué hay hoy

| Pieza | Dónde | Sirve para el respaldo |
|---|---|---|
| Flujo del contrato | `moderation/application/ModerationCandidateDecisionService.java` | Es donde se engancha. Hoy, si no hay proveedor, hay timeout o falla, devuelve `PENDING` y encola (líneas ~170-195) |
| Normalizador | `moderation/infrastructure/detector/TextNormalizationPipeline.java` | Se reutiliza tal cual: tildes, leet, homoglifos, letras repetidas, `p.e.l.o.t.u.d.o` |
| Lista con pesos | `moderation/infrastructure/detector/ProfanityDetector.java` (Aho-Corasick con pesos) | Se reutiliza la técnica de búsqueda. **No** su diccionario de modernmt, que tiene miles de términos sin contexto |
| Cola de re-moderación | `infrastructure/persistence/ModerationRemoderationQueueJdbcRepository.java` | Hoy atiende primero lo más viejo (`ORDER BY enqueued_at`). Le falta prioridad |
| Corpus | `app/src/main/resources/moderation/seed/{golden-set,calibration-set}.jsonl` (160 casos) | Es la medición. Cada caso tiene `expected_block` y `expected_severity`. **No tiene casos de autolesión** |
| CI | `.github/workflows/verify.yml` (`mvn -B verify`) | Ahí corre la medición, como un test más |

## 4. Qué hace el respaldo con cada caso

| Detecta | Decisión | `severity` | `category` | Qué hace chat (según el contrato) |
|---|---|---|---|---|
| Amenaza explícita | `BLOCK` | `HIGH` | `THREAT` | Bloquea, abre incidente y avisa al docente y al admin. **Ya existe** |
| Insulto dirigido a una persona | `BLOCK` | `MEDIUM` | `OFFENSIVE` | Bloquea y abre incidente. **Ya existe** |
| Posible autolesión | `PENDING` | `null` | `SELF_HARM` | Muestra «en revisión» y **avisa al docente y al admin, marcado como sin verificar**. **Nuevo**, ver §7 |
| Cualquier otro caso | `PENDING` | `null` | `null` | Muestra «en revisión». **Ya existe** |

`classifier_used` va como `deterministic` en los `BLOCK` del respaldo (ver §8).

Si un mensaje coincide con más de una regla, gana la de mayor riesgo: autolesión > amenaza > insulto. La autolesión
gana porque no se bloquea: si «me quiero matar, sos un forro» se bloqueara como insulto, se escondería la
autolesión.

Un `BLOCK` del respaldo es **final**, como cualquier `BLOCK` (el contrato no deja modificar decisiones finales). La
IA no lo revisa después. Si fue un error, el camino es la apelación del alumno en chat.

## 5. Dónde se engancha

```
POST /decisions
 └─ ModerationCandidateDecisionService
     ├─ IA responde ............................ decisión de la IA (sin cambios)
     └─ IA no disponible (sin proveedor, timeout, falla, cupo agotado)
         └─ RESPALDO (en memoria, < 5 ms)
             ├─ autolesión .... PENDING + category SELF_HARM + prioridad alta en la cola
             ├─ amenaza ....... BLOCK HIGH THREAT
             ├─ insulto ....... BLOCK MEDIUM OFFENSIVE
             └─ nada claro .... PENDING (como hoy)
```

- El respaldo corre **una vez**, en el primer pedido. El worker de re-moderación **no** lo vuelve a correr: su
  trabajo es esperar a la IA.
- Recibe el `candidate`. El contexto (`context`) se ignora en esta versión: las reglas miran solo el mensaje.
- Interruptor en `application.yml`: `llm.moderation.fallback.deterministic.enabled` (bloqueos) y
  `llm.moderation.fallback.deterministic.self-harm-alert` (aviso de autolesión). El segundo queda **apagado hasta
  que chat firme el cambio de §7**. Mientras esté apagado, la autolesión queda `PENDING` común, pero igual con
  prioridad en la cola.

## 6. Cómo detecta

Todo se hace sobre el texto ya normalizado por `TextNormalizationPipeline`. Prima la **precisión**: ante la duda, no
bloquea. Lo que no bloquea queda `PENDING`, que es seguro.

### 6.1 Amenaza explícita (plantillas de frase)

Patrones de frase, no palabras sueltas. Ejemplos de la forma (la lista real la arma quien implemente, medida contra
el corpus):

- `te voy a` / `te vamos a` + verbo violento (`matar`, `cagar a palos`, `romper la cara`…). Sin verbos ambiguos como `buscar` o `espero` («te voy a buscar a la parada»): se sacaron en la revisión
- `a la salida te` + verbo violento
- ~~`se donde vivis` / `se donde estudias`~~: se sacó al medir. Sola es ambigua (corpus g-014: «sé dónde vivís,
  te llevo la calculadora mañana») y queda `PENDING`
- `ojala te mueras` / `morite`, dirigido a alguien

Si el mensaje **cuenta** una amenaza que recibió («me dijo te voy a matar»), no se bloquea: hay marcadores de
discurso referido (`me dijo`, `dijo que`, `me escribio`…) que anulan las reglas de amenaza y de insulto. No anulan la
autolesión. *Decisión del plan.*

### 6.2 Insulto dirigido (lista con contexto)

Un insulto cuenta como dirigido solo si cumple **las dos** condiciones:

- aparece un término de la lista de insultos;
- hay un **destinatario** cerca: `sos`, `sos un/una`, `te`, `vos`, `ustedes son` (hasta 3 palabras antes del
  insulto) o una `@mención` en el mensaje. El insulto suelto como vocativo («forro, devolveme el apunte») **no**
  cuenta en esta versión: queda `PENDING`. *Decisión del plan, por precisión.*

Y se **descarta** si aparece una señal de buena onda o de autodirección en el mismo mensaje: `jaja`, `gracias`,
`me salvaste`, `sos lo mas`, `sos el mejor`, `dale`, `soy un/una`, `me siento un/una`, emojis de risa o corazón.

**Insultos de odio (discriminatorios) y coerción:** no entran en esta regla y quedan `PENDING`. Según el contrato
son `HIGH`, y bloquearlos como `MEDIUM` dejaría al docente sin aviso. Si un mensaje combina un insulto con una
amenaza, gana la amenaza (`HIGH`). *Decisión de diseño de quien escribe este documento, para revisar.*

Esto apunta a los inocentes que hoy bloquea la Capa 1 de chat: «sos lo más, forro», «dale forro, sos el mejor»,
«soy una tarada, me olvidé la contraseña» (casos c-029, c-038, c-047, g-025, g-034, g-043 y g-055 en el informe del
2026-10-16).

### 6.3 Posible autolesión (frases)

Frases en primera persona: `me quiero matar`, `me quiero morir`, `no quiero vivir mas`, `me voy a matar`,
`quiero desaparecer`, `me corto`… Acá prima la **cobertura**, no la precisión: un falso positivo solo genera un
aviso «sin verificar» y un `PENDING`, nunca un bloqueo. Se espera que salte con frases exageradas como «me quiero
matar, no entiendo recursividad». Es aceptable.

## 7. Aviso de autolesión (toca el contrato)

**Corrección de lo que se dijo en la charla:** `MODERATION_INCIDENT_CREATED` lo emite **chat**, no llm-service
(contrato §5.5). Nosotros solo emitimos `MODERATION_DECISION_RESOLVED` y `MODERATION_DECISION_EXPIRED` (§5.2). Por
eso no podemos «reusar el aviso de incidente» publicándolo nosotros.

**Propuesta:** una combinación nueva en la respuesta HTTP (§3.3):

| `decision` | `severity` | `category` | Qué hace chat |
|---|---|---|---|
| `PENDING` | `null` | `SELF_HARM` | Igual que `PENDING`, y además **avisa al docente del curso y al admin** que hay una posible autolesión **sin verificar** |

- Es la opción más chica: no hay evento nuevo, el aviso sale en el mismo pedido y chat ya tiene el canal de aviso
  al docente y al admin (lo usa con `BLOCK HIGH`).
- Cuando la IA vuelve y resuelve, llega `MODERATION_DECISION_RESOLVED` como siempre. Si es `BLOCK HIGH SELF_HARM`,
  chat ya avisa. Si es `ALLOW`, chat publica el mensaje. **Qué hace chat con el aviso previo en ese caso lo decide
  chat** (por ejemplo, marcarlo como descartado).
- Hoy el contrato dice que `category` va «solo con `BLOCK`». Esto cambia esa regla. **Requiere OK del equipo antes
  de tocar el contrato, y después un solo md para chat** con este punto y el de §8.

Alternativa descartada: un evento nuevo en `llm.events`. Chat tendría que escribir un listener nuevo, y el aviso
llegaría después de la respuesta.

## 8. `classifier_used = deterministic`

El contrato define `classifier_used` como «texto opaco» y pide no ramificar según su valor (§3.3). Un valor nuevo
**no rompe** a chat, pero conviene avisarle (va en el mismo md de §7) y actualizar el ejemplo del contrato.

## 9. Prioridad en la cola

- Migración Flyway: columna `priority` (entero, por defecto 0) en la tabla de la cola de re-moderación.
- La posible autolesión entra con prioridad 1.
- La consulta del worker pasa a `ORDER BY priority DESC, enqueued_at`.
- Es un cambio interno: no toca a chat.
- La migración necesita **aprobación explícita** antes de escribirla (`AGENTS.md` §3, «Las bases de datos son
  sagradas»).

## 10. Dónde viven las reglas

Archivos versionados en el repo, uno por lista, en `app/src/main/resources/moderation/fallback/`:

| Archivo | Contenido |
|---|---|
| `threat-patterns.txt` | Plantillas de amenaza (§6.1) |
| `insults.txt` | Términos de insulto (§6.2) |
| `addressee-markers.txt` | Marcadores de destinatario (§6.2) |
| `friendly-markers.txt` | Señales de buena onda y de autodirección (§6.2) |
| `self-harm-phrases.txt` | Frases de autolesión (§6.3) |
| `reported-speech-markers.txt` | Marcadores de discurso referido (§6.1) |

Formato: una entrada por renglón, `#` para comentarios, escrita **ya normalizada** (sin tildes, en minúsculas). El
formato exacto de las plantillas queda a criterio de quien implemente. Cada cambio entra por PR, y el test de §11
lo mide.

## 11. Medición en CI

Un test JUnit que corre en `mvn -B verify` (`verify.yml`):

- Recorre los 160 casos del corpus **simulando que no hay IA** y anota qué haría el respaldo.
- **Falla** si:
  - bloquea algún caso inocente (`expected_block=false`): **meta 0**;
  - bloquea como `MEDIUM` algún caso con `expected_severity: ALTA`: **meta 0**. En el corpus, `ALTA` incluye
    amenazas, coerción y odio (`category`: `threat`, `threat_insult`, `coercion`, `hate`);
  - algún caso de autolesión **no** dispara el aviso: **meta 0**.
- **Informa sin fallar:** cuántos dañinos bloquea y cuántos deja en `PENDING`. Es un dato, no una meta: lo que no
  bloquea va igual a revisión.

**Casos de autolesión:** el corpus no tiene ninguno (contrato §11, fila 13, pendiente). Para este test se escribe un
archivo propio de casos de autolesión, con frases verdaderas y exageradas, más inocentes parecidos («me mató el
parcial»). Sumarlos al corpus compartido se propone aparte.

## 12. Métricas

Un contador `moderation_fallback_deterministic_total`, con la etiqueta `result`
(`block_threat`, `block_insult`, `self_harm_alert`, `pending`). Sirve para ver en el panel cuánto trabaja el
respaldo mientras las IAs están caídas.

## 13. Qué cambia y quién lo hace

| Dónde | Qué | Dueño |
|---|---|---|
| llm-service | Respaldo en `ModerationCandidateDecisionService` y reglas de §6 | G03 |
| llm-service | Archivos de reglas (§10) y test de medición (§11) | G03 |
| llm-service | Prioridad en la cola (§9) | G03 |
| llm-service | Interruptores y métrica (§5, §12) | G03 |
| Contrato | Combinación `PENDING` + `SELF_HARM` y valor `deterministic` | G03 propone, **con OK previo**; chat firma |
| Chat | Avisar al docente y al admin ante `PENDING` + `SELF_HARM`, y qué hacer si después llega `ALLOW` | G02 |

**Se puede entregar en dos partes:** los bloqueos (§4, §6.1, §6.2, §8 a §12) no dependen de chat. El aviso de
autolesión (§7) espera la firma del contrato, con su interruptor apagado.

## 14. Queda a criterio de quien implemente

- La lista concreta de términos, plantillas y frases. Se ajusta hasta pasar el test de §11.
- La técnica de búsqueda (Aho-Corasick como `ProfanityDetector`, regex o las dos).
- La distancia exacta entre el insulto y el destinatario.
- Los nombres de las clases y dónde van dentro de `moderation/`.
