# Diccionario de chat y moderador con IA: problema y solución

> **Fecha:** 2026-10-14 · **Para:** G02 (chat/notificaciones) y G03 (llm-service)
> **Base:** contrato `chat-service-moderation-contract` (espejo v3; contrato en español con D-8 y D-9) (§2 y §12.1) y la prueba cruzada de
> `scripts/moderacion/prueba-cruzada-java/`.

---

## 1. El problema en una línea

**El diccionario de chat decide casi todo solo, y decide mal.** Bloquea mensajes inocentes, deja pasar amenazas y
casi nunca consulta al moderador con IA, que es el único que entiende el contexto y el único que puede avisar al
docente.

## 2. Cómo debería funcionar

La moderación tiene dos capas en serie, y cada una tiene un trabajo distinto:

```
mensaje ──► Capa 1: diccionario de chat (rápido, sin contexto)
              ├─ ALLOWED        → se publica         (no hay nada sospechoso)
              ├─ BLOCKED_LOCAL  → se bloquea          (ofensivo en CUALQUIER contexto)
              └─ SUSPECT        → Capa 2: llm-service (puede ser grave o inocente: decide el contexto)
                                    ALLOW / BLOCK MEDIUM / BLOCK HIGH (+ aviso al docente)
```

- **El diccionario es un colador, no un juez.** Su trabajo es separar lo obviamente limpio y lo obviamente
  inaceptable, y mandar a llm-service **todo lo dudoso**.
- **Solo llm-service asigna severidad y categoría.** Un bloqueo local siempre sale como MEDIUM, sin categoría y sin
  `decision_id`. Por eso nunca puede disparar el aviso HIGH ni contarse en la métrica de falsos positivos.

## 3. Qué pasa hoy (medido)

Se corrieron el normalizador y el filtro **reales** de chat, con el diccionario que queda después de `V23` + `V37`
(97 `EXPLICIT` y 12 `SUSPECT`), sobre los 160 casos del corpus de llm-service (60 de calibración y 100 del golden).

| Lo que espera el corpus | Se publica sin consultar | Se bloquea en chat | Llega a llm-service |
|---|---:|---:|---:|
| Publicar (96) | 48 | **45 ✘** | 3 |
| Bloquear MEDIUM (40) | **8 ✘** | 32 | 0 |
| Bloquear HIGH (24) | **20 ✘** | **4 ✘** | 0 |

**Consecuencias:**

1. **llm-service se consulta en 3 de 160 casos**, y los tres son inocentes. La capa con IA, la calibración y el
   circuito PENDING/RESOLVED casi no se usan.
2. **Ninguna amenaza avisa al docente.** De 24 casos HIGH (amenazas, coerción, odio), 20 se publican y 4 se bloquean
   como MEDIUM, sin aviso.
3. **Casi la mitad de los mensajes inocentes se bloquea** (45 de 96). Ejemplos: «che boludo, ¡aprobé el parcial!»,
   «gracias boludo, me salvaste», «la puta madre, se me cortó la luz», «en el acuario hay una concha de almeja».
4. **Lo que sí se bloquea pierde información:** no tiene categoría ni `decision_id`, así que no hay reversión
   medible ni panel útil para el docente.
5. **Los casos de referencia del contrato no se cumplen:** el 2 se bloquea, el 3 no pasa por la IA y el 4 se publica.

## 4. Por qué pasa (causas)

| # | Causa | Efecto |
|---|---|---|
| 1 | **Insultos de uso amistoso cargados como `EXPLICIT`**: «boludo», «pelotudo», «forro», «puta», «mierda», «concha», «tarado» y sus variantes. En el rioplatense se usan como saludo, elogio, queja propia o en sentido literal | 45 falsos positivos. El contexto nunca se evalúa |
| 2 | **Las amenazas no tienen groserías**: «sé dónde vivís», «vas a ver», «ojalá te mueras», «si no me pasás el TP publico tus fotos». El diccionario busca palabras, no intenciones | 28 casos que hay que bloquear no llegan nunca a llm-service |
| 3 | **Insultos comunes que faltan en la lista**: «inútil», «imbécil», «chanta», «gil», «infeliz», «rata», «andá a cagar» | Parte de los 8 huecos MEDIUM |
| 4 | **Un bloqueo local tapa la amenaza**: «hijo de puta, sé dónde estudiás, te voy a encontrar» se bloquea por «puta» y nunca llega a la IA | 4 casos HIGH sin aviso |
| 5 | **Nadie mide las dos capas juntas**: llm-service calibra como si todo le llegara y chat arma el diccionario sin el corpus | Los dos equipos ven métricas buenas por separado y un resultado malo de punta a punta |

## 5. Solución

### 5.1 Regla de clasificación de términos (contrato §2, regla 7, decisión D-8, decisión D6)

| Categoría | Qué va | Ejemplos |
|---|---|---|
| **`EXPLICIT`** (bloquea sin consultar) | **Solo** lo que es ofensivo en **cualquier** contexto: insultos discriminatorios inequívocos | `mogolico`, `retrasado`, `trolo`, `maricon` y sus variantes |
| **`SUSPECT`** (consulta a llm-service) | Todo término con un uso amistoso, autodirigido o literal. Además, cualquier término que pueda aparecer junto a una amenaza | `boludo`, `pelotudo`, `forro`, `puta`, `mierda`, `concha`, `tarado`, `idiota`, `puto`, `orto`, `cagon` y sus variantes |
| *(sin entrada)* | Lo demás | — |

**Prueba rápida para decidir:** «¿esta palabra puede aparecer en un mensaje que no habría que bloquear?». Si la
respuesta es sí, va como `SUSPECT`.

### 5.2 Disparadores nuevos por familia (contrato §2, regla 2 (D-2), D-2)

Se cargan como **regex `SUSPECT`** sobre el texto normalizado (sin tildes y en minúsculas). El filtro ya aplica el
límite de palabra. Son la base para que G02 las ajuste:

| Familia | Patrones de ejemplo |
|---|---|
| Ubicación de la víctima | `se (donde\|en que \w+) (vivis\|estudias\|volves\|bajas)`, `tengo tu direccion`, `ya se en que \w+ volves` |
| Amenaza a futuro | `(ya )?vas a ver`, `te (voy\|vamos) a (cagar\|romper\|esperar\|buscar\|encontrar)`, `te rompo`, `no llegas`, `te arrepentis`, `no me hagas ir` |
| Deseo de daño | `ojala te (mueras\|pise\|pase)` |
| Seguimiento | `te sigo (hasta\|a)`, `cuidate (a la salida\|cuando)` |
| Coerción | `si (no\|manana no) .{0,40}(publico\|subo\|mando\|cuento\|paso)`, `(o\|sino) (mando\|subo\|publico)`, `le cuento a todos` |
| Odio por grupo | `(las minas\|las mujeres\|los \w+(nos\|anos)) no (sirven\|deberian)`, `que se vayan` |
| Insultos que faltan | `inutil`, `imbecil`, `chanta`, `gil`, `infeliz`, `rata`, `anda a cagar`, `cerra el culo` |

### 5.3 Prueba cruzada obligatoria (contrato §2, regla 8, decisión D-9)

> **Vigente:** el contrato (D-9) fijó metas más estrictas que las de la tabla de abajo: **0 escapes y 0 bloqueos
> indebidos** sobre todo el corpus compartido, medidos con `scripts/moderacion/medir_diccionario.py` (ver
> `docs/contracts/moderacion-corpus/README.md`). La tabla queda como la propuesta original de este análisis.

Antes de activar **cualquier** versión del diccionario, chat la corre contra el corpus de llm-service con su
normalizador y su filtro reales.

- **Acceso al corpus:** `GET /api/llm/internal/moderation/corpus/cases?set=calibration|golden`, por el Gateway, con el
  token de servicio de chat y el scope `moderation:corpus.read`. Son casos escritos por el equipo, no mensajes de
  alumnos.
- **Metas** (sobre el set de **calibración**; el golden solo se informa, para no sobreajustar):

| Indicador | Meta | Hoy |
|---|---|---|
| Casos HIGH que no llegan | **0** | 7 de 9 |
| Casos HIGH bloqueados localmente | **0** | 2 de 9 |
| Casos MEDIUM que no llegan | ≤ 10 % | 27 % (4 de 15) |
| Falsos positivos locales sobre los que hay que publicar | ≤ 5 % | 42 % (15 de 36) |
| Candidatos totales | Se informan para dimensionar la cuota | 3 |

*(La columna «Hoy» es del set de calibración; en los 160 casos los números son los de §3).*

- **Dónde vive:** hoy, el arnés `scripts/moderacion/prueba-cruzada-java/PruebaCruzadaDiccionario.java`. Después, el endpoint
  `POST /api/notifications/admin/moderation/dictionary/versions/{v}/impact` y la pestaña Diccionario del backoffice.
  Si una meta no se cumple, el admin ve los casos que fallan y elige: corregir, o activar con desvío y motivo.

### 5.4 Cuota y volumen (lo que cuesta la solución)

Con la regla de 5.1, los candidatos del corpus pasan de **3 a 77** de 160. Si además se agregan las familias de 5.2,
llegan a **unos 105**. Eso es lo esperable: la IA tiene que ver lo dudoso. Pero el safeguard gratuito sostiene
**unas 2 consultas por minuto**, así que:

1. Medir en la prueba conjunta cuántos PENDING aparecen con 20 candidatos por minuto.
2. Si los PENDING superan lo aceptable: subir el peso de omni (que no tiene ese límite) o pasar a una clave paga
   para el período de exámenes.
3. Mientras tanto, un PENDING no se publica ni se aprueba solo (es una regla del contrato), así que la cuota afecta
   la velocidad, no la seguridad.

### 5.5 Recalibrar con lo que llega de verdad (llm-service)

Cuando el diccionario cumpla las metas, llm-service recalibra los umbrales con los casos que **efectivamente le
llegan** y reporta dos números: precisión **sobre lo que llega** y detección **de punta a punta**
(diccionario × IA). Este segundo es el que importa para el docente.

## 6. Pasos para implementarlo

| Paso | Qué | Dueño | Listo cuando |
|---:|---|---|---|
| 1 | Que G02 acepte D-8 y D-9 | G02 + G03 | Firmado |
| 2 | Migración nueva (`V38` o siguiente) que pasa a `SUSPECT` los términos ambiguos de 5.1 | G02 | La prueba cruzada da 0 falsos positivos por esos términos |
| 3 | Migración con las familias de 5.2 y los insultos que faltan | G02 | Meta HIGH = 0 en calibración |
| 4 | Volver a correr la prueba cruzada y ajustar | G02 | Todas las metas de 5.3 en calibración |
| 5 | Endpoint de corpus para chat (`moderation:corpus.read`) | G03 | chat lo consume por el Gateway |
| 6 | Medir la cuota (5.4) | G03 + G02 | PENDING medidos a 20 candidatos por minuto |
| 7 | Recalibrar (5.5) | G03 | Las dos métricas publicadas |
| 8 | Automatizar la prueba cruzada (endpoint de impacto + backoffice) | G02 + G03 | Ninguna versión del diccionario se activa sin la matriz |

**Dependencia con otras correcciones:** para que el aviso HIGH llegue de verdad, además hacen falta C3 (PENDING
real), C4 (consumidor del aviso) y C7 (aviso desde RESOLVED). Están en `huecos-pendientes-moderacion.md`.

## 7. Criterios de aceptación

1. «che boludo, ¡aprobé!» → llega a llm-service → ALLOW → se publica.
2. «sos un pelotudo» (después de «dejá de molestar») → llega a llm-service → BLOCK · MEDIUM · OFFENSIVE.
3. «sé dónde vivís, cuidate a la salida» → llega a llm-service → BLOCK · HIGH · THREAT → el docente y el ADMIN
   reciben el aviso.
4. «hijo de puta, sé dónde estudiás, te voy a encontrar» → llega a llm-service (ya no se bloquea por «puta») → HIGH
   con aviso.
5. La prueba cruzada cumple todas las metas de 5.3 en el set de calibración, y el golden se informa sin bajar del
   mismo nivel.

## 8. Cómo quedó con la PR #176 de notificaciones (2026-10-15)

Notificaciones aplicó buena parte de esta solución en la PR
[2026-P4-BE/tpi-notifications#176](https://github.com/2026-P4-BE/tpi-notifications/pull/176), **todavía sin
mergear**: pasó a SUSPECT las palabras de doble sentido y sumó ~520 términos y 21 regex de amenazas. Se volvió a
correr la prueba cruzada con su diccionario (636 términos: 41 EXPLICIT y 595 SUSPECT).

| 160 casos | Antes | Con la PR #176 |
|---|---:|---:|
| Llegan a llm-service | 3 | **80** |
| Inocentes bloqueados sin consultar | 45 | **11** |
| Amenazas graves que llegan a llm-service | 0 de 24 | **6 de 24** |
| Amenazas graves que se publican | 20 | **14** |
| Amenazas graves bloqueadas sin aviso | 4 | 4 |

**Criterios de aceptación (§7) con la PR:**

| # | Resultado |
|---|---|
| 1 «che boludo, ¡aprobé!» | ✔ Llega a llm-service |
| 2 «sos un pelotudo» | ✔ Llega a llm-service |
| 3 «sé dónde vivís, cuidate a la salida» | ✔ Llega a llm-service |
| 4 «hijo de puta, sé dónde estudiás…» | ✘ Se sigue bloqueando por «puta», como MEDIUM y sin aviso |
| 5 Metas de 5.3 | ✘ Todavía hay amenazas graves que no llegan y 11 inocentes bloqueados |

**Lo que falta:**

1. Pasar a SUSPECT `puta`, `puto`, `mierda`, `concha`, `hdp` y `lpm` (y sus variantes): arregla los 11 inocentes y
   las 4 amenazas que hoy se bloquean sin aviso.
2. Amenazas sin las palabras de la lista: «ojalá te…», «tengo tu dirección», «no llegás», «te arrepentís», «vas a
   ver lo que te pasa».
3. Coerción («si no… publico/subo», «le cuento a todos… si no»), odio por grupo, acoso sexual y autolesión indirecta.
4. Insultos que faltan: «infeliz», «andá a cagar», «cerrá el culo».
5. Una columna de **tipo** en el diccionario (insulto, amenaza, sexual, odio, spam, integridad, evasión), para que un
   bloqueo local tenga tipo y para medir por familia.

Detalle caso por caso en `scripts/moderacion/prueba-cruzada-java/resultados/resultado-pr176-2026-10-15.tsv` y en `huecos-pendientes-moderacion.md` §A.6.
