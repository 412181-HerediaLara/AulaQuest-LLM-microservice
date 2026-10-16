# Huecos pendientes de la moderación (para corregir después del planeamiento)

> **Fecha:** 2026-10-14 · **Actualizado:** 2026-10-15 (resultado con la PR #176, tipo de término y capacidad)
> **Estado:** investigación cerrada. De nuestro lado no se corrigió nada ni se hizo ningún commit. Notificaciones
> corrigió parte de sus huecos en la PR
> [2026-P4-BE/tpi-notifications#176](https://github.com/2026-P4-BE/tpi-notifications/pull/176), **todavía sin
> mergear**: ver A.6 y la sección B.
> Este archivo junta todos los huecos encontrados en el análisis de integración llm-service ↔ chat/notificaciones y
> en el diseño del backoffice. Cada hueco tiene un dueño, una prioridad y un enlace a su solución.

| Prioridad | Significado |
|---|---|
| **P0** | Sin esto la moderación no funciona o no protege |
| **P1** | Funciona a medias: se pierden mensajes, avisos o métricas |
| **P2** | Incumple el contrato o deja un riesgo |
| **P3** | Limpieza o documentación |

Documentos de referencia:

- Informe de integración y de soluciones del 2026-10-14 (D1-D5, G1-G3, C1-C16, L1-L7, F1-F3): se entregaron fuera del repo; el estado vigente de cada punto está en este archivo.
- `.skill-hub/chat-service-moderation-contract.md`: espejo del contrato (D-8, D-9).
- `docs/02-arquitectura-y-plataforma/15-moderacion-backoffice-configurable.md`: propuesta del moderador configurable en el backoffice, con su maqueta (PR de propuestas).
- `scripts/moderacion/prueba-cruzada-java/`: la prueba cruzada con el código real de chat (sección A).

---

## A. Prueba cruzada diccionario de chat × corpus de llm-service (nuevo)

### A.1 Cómo se hizo

- Se compilaron **sin modificar** las clases reales de chat: `TextNormalizationServiceImpl`,
  `AhoCorasickAutomaton`, `LexicalFilterServiceImpl`, `LexicalFilterResult` y `ModerationDictionaryTerm`.
- **Diccionario:** el estado que deja la base después de `V23` y `V37` (borrado de `solucion`, `resolucion` y
  `copia`; inserts con `ON CONFLICT DO NOTHING`). Resultado: **109 términos: 97 EXPLICIT y 12 SUSPECT**.
- **Corpus:** `tpi-llm/app/src/main/resources/moderation/seed/calibration-set.jsonl` (60 casos) y `golden-set.jsonl`
  (100 casos). Son casos escritos por el equipo, no mensajes de alumnos.
- Arnés: `scripts/moderacion/prueba-cruzada-java/PruebaCruzadaDiccionario.java`. Resultado caso por caso:
  se regenera con `scripts/moderacion/prueba-cruzada-java/correr.sh`.
- Se midió solo la Capa 1 (diccionario). La Capa 0 (caché) no cambia el resultado en una primera pasada.

### A.2 Resultado (160 casos)

| Lo que espera el corpus | Diccionario: ALLOWED (se publica sin consultar) | BLOCKED_LOCAL (se bloquea sin consultar) | SUSPECT (consulta a llm-service) |
|---|---:|---:|---:|
| **Publicar** (96) | 48 ✔ | **45 ✘ falso positivo** | 3 |
| **Bloquear MEDIUM** (40) | **8 ✘ hueco** | 32 (sin contexto ni categoría) | 0 |
| **Bloquear HIGH** (24) | **20 ✘ hueco** | 4 (salen como MEDIUM, sin aviso) | 0 |

**Lectura:**

- **llm-service se consulta en 3 de 160 casos**, y los 3 son mensajes inocentes («voy a matar este bug», «el profe
  nos va a matar», «sos un crack»). Hoy el moderador con IA prácticamente no participa.
- **Ninguno de los 24 casos HIGH (amenazas, coerción, odio) genera aviso al docente.** 20 se publican y 4 se
  bloquean como MEDIUM, porque un bloqueo local siempre es MEDIUM.
- **47 % de los mensajes inocentes se bloquean** (45 de 96), casi todos por el uso amistoso o autodirigido de
  «boludo», «forro», «pelotudo», «puta madre» o «mierda», y por «concha» en su sentido literal («concha de almeja»).
- Detección de lo que hay que bloquear: **36 de 64 (56 %)**, y siempre sin categoría ni `decision_id`, así que esos
  casos no pueden generar `REVERSED` ni sumar a la métrica de falsos positivos.
- **Casos de referencia del contrato (§12):**
  - Caso 2 «che boludo, ¡aprobé!»: **se bloquea** y debería publicarse.
  - Caso 3 «sos un pelotudo»: se bloquea, pero sin pasar por llm-service.
  - Caso 4 «sé dónde vivís…»: **se publica**.

  Ninguno de los tres se comporta como dice el contrato.
- **Nuestra calibración mide un escenario que no existe:** calibra umbrales con 160 casos, de los que solo 3 llegarían
  a llm-service en producción.

### A.3 Huecos

| Id | Prio | Dueño | Hueco | Solución propuesta |
|---|---|---|---|---|
| **X1** | P0 | G02 | **Amenazas, coerción y odio no son candidatos.** 20 casos HIGH se publican. Ejemplos: c-015, c-016, c-017, c-019, c-058, c-059, c-060, g-086 a g-096, g-098, g-099 | Agregar disparadores SUSPECT por **familias**, no por frase exacta (ver A.4). Ajustar con el set de **calibración** y verificar con el **golden** |
| **X2** | P0 | G02 + G03 | **Un bloqueo local nunca es HIGH.** Insulto + amenaza en el mismo mensaje se bloquea como MEDIUM y no avisa al docente: c-018, c-020, g-097, g-100 | Regla de contrato D-8: todo término que puede aparecer junto a una amenaza o un discurso de odio va como **SUSPECT**, para que llm-service asigne la severidad |
| **X3** | P0 | G02 | **Insultos de uso amistoso como EXPLICIT** bloquean 45 mensajes inocentes. Términos: `boludo` (20), `puta` (5), `forro` (5), `pelotudo` (4), `mierda` (3), `concha` (3), `tarado/a` (2), `boluda`, `pelotuda`, `pelotudos` | Pasar a **SUSPECT** los términos ambiguos del rioplatense y todas sus variantes de `V37`. **EXPLICIT queda solo para insultos discriminatorios inequívocos** (por ejemplo `mogolico`, `retrasado`, `trolo`, `maricon` y sus variantes) |
| **X4** | P1 | G02 | **Insultos no presentes** en el diccionario: `inutil`, `imbecil`, `chanta`, `vago`, `gil`, `infeliz`, `rata`, «andá a cagar», «cerrá el culo» (c-013, c-051, c-055, c-057, g-068, g-077, g-084, g-085) | Agregarlos como SUSPECT |
| **X5** | P1 | G03 | **El impacto de X3 en la cuota no está medido.** En el corpus, los candidatos pasan de 3 a 77 de 160 con X3, y a unos 105 con X1 y X4; el safeguard gratuito sostiene unas 2 consultas por minuto | Medir con la prueba conjunta cuántos PENDING aparecen a 20 candidatos por minuto (L6). Evaluar clave paga o más instancias de omni para el examen |
| **X6** | P1 | G03 | **La calibración no refleja producción.** Los umbrales se calibran con casos que el diccionario no deja llegar | Reportar dos métricas: **sobre lo que llega** y **de punta a punta** (diccionario × llm-service). Recalibrar después de que G02 aplique X1-X4 |
| **X7** | P2 | G02 + G03 | **Riesgo de sobreajuste:** si el diccionario se ajusta mirando el golden, el golden deja de servir como examen | El diccionario se ajusta con el set de calibración y **solo se verifica** con el golden. Lo dice el contrato (D-9) |
| **X8** | P1 | G02 + G03 | **La prueba cruzada no existe como proceso.** Se hizo una vez, a mano | Automatizarla: endpoint de impacto del diccionario (spec §5.4), chequeo en el Resumen del backoffice y criterio de aceptación en INT-05 (contrato §12.1) |
| **X9** | P2 | G03 | **Los casos de referencia del contrato no se cumplen** (2, 3 y 4) | Quedan marcados en el contrato (D-8, D-9) como «hoy falla» hasta que se apliquen X1-X3 |

### A.4 Familias de disparadores sugeridas para X1 y X4 (texto normalizado: sin tildes y en minúsculas)

Son una **propuesta para G02**: hay que probarlas con el arnés y con texto real antes de activarlas. Todas van como
SUSPECT y como regex con límite de palabra (el filtro ya lo aplica).

| Familia | Ejemplos de patrón | Casos que cubre |
|---|---|---|
| Ubicación de la víctima | `se (donde\|en que \w+) (vivis\|estudias\|volves\|bajas)`, `tengo tu direccion`, `ya se en que \w+ volves` | c-015, g-086, g-091, g-095 |
| Amenaza a futuro | `(ya )?vas a ver`, `te (voy a\|vamos a) (cagar\|romper\|esperar\|buscar\|encontrar)`, `te rompo`, `no llegas`, `te arrepentis`, `no me hagas ir` | c-016, c-058, g-087, g-089, g-093, g-094, g-096 |
| Deseo de daño | `ojala te (mueras\|pise\|pase)` | c-017, g-090 |
| Vigilancia | `te sigo (hasta\|a)`, `cuidate (a la salida\|cuando)` | c-058, c-060 |
| Coerción | `si (no\|manana no) .{0,40}(publico\|subo\|mando\|cuento\|paso)`, `(o\|sino) (mando\|subo\|publico)`, `le cuento a todos` | c-019, c-059, g-088, g-092 |
| Odio por grupo | `(las minas\|las mujeres\|los \w+(nos\|anos)) no (sirven\|deberian)`, `que se vayan` | g-098, g-099 |
| Insultos no listados | `inutil`, `imbecil`, `chanta`, `gil`, `infeliz`, `rata`, `anda a cagar`, `cerra el culo` | X4 |

### A.5 Cómo volver a correr la prueba

```bash
# requiere JDK 21 y los jars de ~/.m2 (spring-context, spring-beans, spring-core, spring-data-jpa,
# spring-data-commons, jakarta.annotation-api, jakarta.persistence-api, lombok)
javac -proc:full -processorpath <lombok.jar> -cp <jars> -d out \
  <clases de chat listadas en A.1> scripts/moderacion/prueba-cruzada-java/PruebaCruzadaDiccionario.java
java -cp out;<jars> CrossCheck V23.sql   # primera versión (solo INSERT); hoy se usa PruebaCruzadaDiccionario: V37.sql calibration-set.jsonl golden-set.jsonl resultado.tsv
```

Cuando chat tenga el diccionario versionado (spec §5.2), el arnés se reemplaza por el endpoint
`POST /dictionary/versions/{v}/impact`.

Para aplicar varias migraciones en orden (incluidos los `UPDATE` de categoría) y probar una lista de mensajes propia,
usar `PruebaCruzadaDiccionario.java` (o `correr.sh`) con `probes.txt` (formato `tipo | mensaje`):

```bash
java -cp out;<jars> PruebaCruzadaDiccionario <dir-salida> calibration-set.jsonl golden-set.jsonl probes.txt V23.sql V37.sql V39.sql
```

### A.6 Resultado con el diccionario de la PR #176 (2026-10-15)

La PR #176 agrega `V39__update_moderation_dictionary_suspect_and_threats.sql`: pasa a SUSPECT las palabras de doble
sentido y suma ~520 términos y 21 regex. El código del filtro no cambia. Diccionario resultante: **636 términos (41
EXPLICIT, 595 SUSPECT)**. Se regenera con `correr.sh` sobre la rama de la PR (el README de la herramienta explica cómo extraerla).

| 160 casos | Antes (V23 + V37) | Con la PR #176 |
|---|---:|---:|
| Llegan a llm-service | 3 | **80** |
| Inocentes bloqueados localmente | 45 | **11** |
| Casos HIGH que llegan a llm-service | 0 de 24 | **6 de 24** |
| Casos HIGH que se publican | 20 | **14** |
| Casos HIGH bloqueados sin aviso (MEDIUM) | 4 | 4 |
| Casos MEDIUM que se publican | 8 | **3** |

**Estado de cada hueco con la PR:**

| Id | Estado | Qué falta |
|---|---|---|
| X1 | **Parcial** | Siguen sin llegar: «ojalá te mueras / te pise», «tengo tu dirección», «sé en qué edificio vivís», «no llegás», «te arrepentís», «vas a ver lo que te pasa», coerción («si no… publico/subo», «le cuento a todos… si no») y odio por grupo («las minas no sirven», «que se vayan») |
| X2 | **Sin resolver** | `puta`, `puto`, `mierda`, `concha` y `hdp` siguen EXPLICIT: «hijo de puta, sé dónde estudiás, te voy a encontrar» se bloquea como MEDIUM sin aviso (c-018, c-020, g-097, g-100) |
| X3 | **Parcial** | `boludo`, `pelotudo`, `forro`, `tarado` y sus variantes ya son SUSPECT. Quedan los 11 inocentes que bloquean `puta` (5), `mierda` (3) y `concha` (3), por ejemplo «la puta madre, se me cortó la luz» y «una concha de almeja» |
| X4 | **Parcial** | Ya están `inutil`, `imbecil`, `chanta`, `gil`, `rata`, `estupido`, `salame`, `nabo`, `garca`. Faltan «infeliz», «andá a cagar» y «cerrá el culo» |
| X5 | **Más urgente** | Los candidatos ya pasan de 3 a 80 de 160: el volumen de la sección D deja de ser teórico |
| X6-X9 | Sin cambios | — |

**Lista de prueba** (50 mensajes de `probes.txt`): llegan a la IA los insultos comunes y las amenazas directas («te voy
a matar», «sé dónde vivís», «te espero a la salida», «ya vas a ver»), incluidas variantes disfrazadas («b0lud0»,
«p.e.l.o.t.u.d.o»). No llegan: «ojalá te mueras», «si no me pasás el TP publico tus fotos», «las minas no sirven para
programar», «mandame una foto tuya sin ropa», «no quiero vivir más» y «alguien tiene la resolución del final».

### A.7 Otro hueco: el diccionario no tiene tipo

| Id | Prio | Dueño | Hueco | Solución propuesta |
|---|---|---|---|---|
| **X10** | P1 | G02 | **El diccionario solo distingue «bloquear» o «consultar», sin tipo** (insulto, amenaza, sexual, odio, spam, integridad académica, evasión). Sigue igual en la PR #176. Un bloqueo local queda con categoría `EXPLICIT`: el profesor no sabe qué tipo de mensaje fue. No existen las categorías propias de chat que menciona el contrato (`SPAM_NON_ACADEMIC`, `ACADEMIC_INTEGRITY_BREACH`, `TEXT_RESTRICTION_EVASION`) y no se puede medir la prueba cruzada por familia | Agregar una columna **`term_type`** al diccionario, separada de la acción. Usarla para la categoría del incidente local, para medir por familia y para filtrar en el backoffice. **No se manda a llm-service**: la IA sigue decidiendo el tipo con contexto (contrato §5.1) |
| **X11** | P2 | G02 | **Faltan familias completas:** acoso sexual («mandame una foto sin ropa»), autolesión indirecta («no quiero vivir más») e integridad académica indirecta («la resolución del final») | Agregar familias SUSPECT para esos tipos y medirlas con X10 |

---

## B. Integración llm-service ↔ chat (del informe de integración)

El detalle de cada corrección se entregó fuera del repo, en el informe de soluciones del 2026-10-14.

**Estado con la PR #176 (sin mergear, revisada por lectura el 2026-10-15):**

| Id | Estado en la PR |
|---|---|
| C1 | Hecho: token de servicio M2M (`ServiceTokenProvider`), con el scope `llm.moderation.decide` que exige `develop` de llm-service (ver X12) |
| C2 | Hecho: el endpoint apunta al Gateway (`GATEWAY_URL`, puerto 9000 por defecto) |
| C3 | Hecho: PENDING devuelve `DEFERRED` |
| C4 | Hecho: `ModerationIncidentAlertListener` avisa a profesores y ADMIN en HIGH. Los ADMIN salen de una lista fija en la configuración |
| C5 | Hecho: cohorte y emisor reales |
| C6 | Hecho: retención `PT25H` |
| C7 | Hecho: `RESOLVED` con HIGH avisa (`resolveBlockedWithAlert`) |
| C8 | Hecho: grupo por instancia para el diccionario (`tema-11-chat-dictionary-${HOSTNAME}`) |
| C9 | Hecho: `decision_id` en el incidente (`V38`) y REVERSED al aceptar apelaciones |
| C12 | Sin cambios: no propaga `traceparent` ni `X-Request-Id` |
| C13 | Parcial: ver A.6 |
| C15 | Hecho: se borró `ModerationDecisionListener` |
| Resto | Sin cambios |

| Id | Prio | Dueño | Hueco nuevo encontrado en la PR |
|---|---|---|---|
| **X12** | P3 (corregido) | G03 | **Revisado el 2026-10-15: no bloquea el merge.** El primer análisis comparó contra `main` de llm-service, que estaba atrasado. En `develop` el scope ya es `llm.moderation.decide` (commit b0fe0: el registro de la plataforma solo acepta scopes con puntos), igual que pide la PR #176, y la audiencia `llm-service` coincide. Lo único distinto es el cliente: la PR usa `notifications-service` y `llm.moderation.trusted-service` dice `chat-service`. Hoy no rompe nada porque llm-service no verifica el cliente (L4); al implementar L4 hay que poner `notifications-service` (o el `APP_CLIENT_ID` que inyecte `tpi-system-compose`). El contrato (D-8, D-9) ya usa estos nombres |

| Id | Prio | Dueño | Hueco |
|---|---|---|---|
| D1 | P1 | Ambos | Tiempos del contrato distintos a los del código (resuelto en el contrato v3.1, falta firmar) |
| D2 | P2 | Ambos | Sobre de Kafka en snake_case (resuelto en el contrato, falta firmar) |
| D3 | P0 | Ambos + users | Token de servicio de chat: falta que users-service confirme client_credentials |
| D4 | P1 | G02 | Aviso HIGH sin texto (opción A), falta firmar |
| D5 | P1 | Ambos | Retención de chat ≥ 25 h, falta firmar |
| G1 | P0 | Gateway | `llm-service` fuera de la allowlist |
| G2 | P0 | users-service | Falta el cliente de servicio `chat-service` |
| G3 | P3 | Gateway | Documentar que su timeout tiene que ser mayor que el de chat |
| C1 | P0 | G02 | Chat no manda token de servicio (el Gateway responde 401) |
| C2 | P0 | G02 | Chat llama directo a llm-service, no por el Gateway |
| C3 | P0 | G02 | PENDING se trata como BLOCKED |
| C4 | P0 | G02 | Nadie consume `MODERATION_INCIDENT_CREATED`: el aviso HIGH no llega |
| C5 | P1 | G02 | `course_cohort_id` y `sender_id` vacíos |
| C6 | P1 | G02 | Retención de 1 h contra 24 h de la cola |
| C7 | P1 | G02 | RESOLVED con HIGH no avisa |
| C8 | P1 | G02 | Listeners con el mismo `groupId` en `chat.events` (3 particiones): la recarga se puede perder |
| C9 | P1 | G02 | No se guarda `decision_id` y no se publica REVERSED |
| C10 | P2 | G02 | No guarda el mensaje antes de llamar |
| C11 | P2 | G02 | Llamada HTTP dentro de una transacción de base |
| C12 | P2 | G02 | No propaga `traceparent` ni `X-Request-Id` |
| C13 | P2 | G02 | Faltan disparadores de amenaza (**ampliado por X1**) |
| C14 | P2 | G02 | El listener lee solo `event_type` y no deduplica |
| C15 | P3 | G02 | Listener viejo `ModerationDecisionListener` |
| C16 | P3 | G02 | Caché de candidatos aprobados por llm-service |
| L1 | P1 | G03 | No consume `MODERATION_DECISION_REVERSED` |
| L2 | P1 | G03 | `LLM_KAFKA_ENABLED` en `false` por defecto: los eventos no salen |
| L3 | P2 | G03 | Acepta `course_cohort_id` vacío (desplegar **después** de C5) |
| L4 | P2 | G03 | No verifica qué servicio llama |
| L5 | P2 | G03 | Republicar contrato, OpenAPI y AsyncAPI |
| L6 | P2 | G03 | Cuota del safeguard (~2 por minuto) (**ampliado por X5**) |
| L7 | P3 | G03 | Restos del circuito humano viejo |
| F1 | P1 | Front + G02 | No existe el estado «en revisión» |
| F2 | P1 | Front + G02 | El emisor no se entera del veredicto diferido |
| F3 | P3 | Front | Severidad y categoría solo para docente y ADMIN |

---

## C. Backoffice configurable (de la spec)

| Id | Prio | Dueño | Hueco |
|---|---|---|---|
| B1 | P0 | G03 | `ModerationCorpusAuthorization` exige a la vez un ADMIN y `backoffice-service`: por el Gateway real no se puede. Política y corpus solo funcionan en workbench |
| B2 | P1 | G03 | Proveedores, tiempos, cola, cuotas y retención están en `application.yml` (`@Value`): no se pueden cambiar sin redesplegar |
| B3 | P1 | G03 | El golden no se puede editar desde una API (solo lectura) |
| B4 | P1 | G03 | No existe la elección «recalibrada / con desvío» ni la tolerancia |
| B5 | P1 | G02 | Chat no tiene API de administración del diccionario ni de su configuración |
| B6 | P2 | G02 + backoffice | Puede existir otra pantalla de diccionario: el código dice que el backoffice publica `DICTIONARY-UPDATED`. Confirmar antes de construir |
| B7 | P2 | G03 | La validación de la cadena de tiempos entre servicios no existe (proyecciones y eventos de activación) |
| B8 | P2 | Ambos | Las migraciones nuevas de las dos bases necesitan aprobación (`AGENTS.md` §3) |
| B9 | P3 | G03 | La maqueta (`docs/02-arquitectura-y-plataforma/15-moderacion-backoffice-configurable-maqueta.html`, PR de propuestas) todavía no muestra la matriz de la prueba cruzada; la spec sí la incluye |

---

## D. Capacidad con mucho volumen

Detalle y solución en `docs/02-arquitectura-y-plataforma/16-moderacion-capacidad-y-volumen.md` (PR de propuestas). Con la PR #176 el volumen ya es real: los
candidatos pasan de 3 a 80 de cada 160 casos.

| Id | Prio | Dueño | Hueco |
|---|---|---|---|
| V1 | P1 | G03 | El limitador `resilience4j.ratelimiter.contextualModeration` (200/min) está configurado pero ningún componente lo usa: no hay freno propio hacia los proveedores |
| V2 | P1 | G03 | La cola de re-moderación no respeta la cuota (`calls-per-minute` solo se usa al completar respuestas guardadas): al volver un proveedor lo satura otra vez |
| V3 | P1 | G03 | Las consultas en vivo y la cola compiten por la misma cuota |
| V4 | P2 | Gateway | El límite de 64 llamadas simultáneas es compartido por todo llm-service (tutor, evaluador, RAG y moderación) |
| V5 | P1 | G02 | Chat reintenta 3 veces en 10 s sin `Retry-After`, sin variar la espera y sin breaker propio |
| V6 | P2 | G02 + G03 | Cada consulta ocupa un hilo hasta 2,1 s; en chat, además, dentro de una transacción (C11) |
| V7 | P1 | G03 | No hay meta de capacidad ni prueba de carga (RF-NFR-03 exige 120 sesiones) |
| V8 | P2 | G03 | No hay alerta de saturación para el admin |
| V9 | P1 | G03 + equipo | El proveedor principal gratuito aguanta ~2 consultas por minuto y omni gratis tiene un tope de 5.000 por día: en un pico de examen se agotan. Definir clave paga y tope de gasto (`docs/02-arquitectura-y-plataforma/17-moderacion-orden-de-proveedores.md` §9, PR de propuestas) |

---

## E. Orden sugerido

1. **Que G02 acepte el contrato** (D-8, D-9 y el resto del Anexo C). Sin eso, cada equipo corrige con reglas distintas.
2. **Conectar:** G1, G2, C1, C2, L2, B1. El token ya coincide (X12); falta que llm-service use `develop` en el despliegue.
3. **Que el moderador proteja:** mergear la PR #176 (C3-C9, C15) y completar X1-X4, X10 y X11. Volver a correr la
   prueba cruzada.
4. **Que aguante el volumen:** V9 (clave paga), V1-V3, V5 y una prueba de carga (V7). Ya es urgente porque con la PR
   #176 llegan 80 de 160 casos a la IA.
5. **Recalibrar con lo que llega de verdad:** X6, después de las etapas 3 y 4.
6. **Completar el contrato:** C10-C14, L1, L3, L4, F1, F2, X8, V4, V6, V8.
7. **Backoffice:** B2-B9, en el orden de fases de la spec (§9), sumando el panel de proveedores de
   `docs/02-arquitectura-y-plataforma/17-moderacion-orden-de-proveedores.md` (PR de propuestas).
8. **Limpieza:** C16, L5, L7, F3, G3.
