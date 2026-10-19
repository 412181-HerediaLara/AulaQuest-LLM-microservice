# Moderador de respaldo sin IA — Plan de implementación

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Cuando ninguna IA de moderación responde, bloquear en el momento las amenazas explícitas (`HIGH`) y los
insultos dirigidos (`MEDIUM`). La posible autolesión queda `PENDING` con prioridad (y, con el contrato firmado,
dispara el aviso). Todo lo demás sigue `PENDING`, como hoy.

**Architecture:** Un motor de reglas sin IA (`FallbackRuleEngine`, en `moderation/infrastructure/detector`, detrás del
puerto de dominio `FallbackModerationPort`) que lee listas versionadas en `resources`. `ModerationCandidateDecisionService`
lo consulta solo en el camino donde hoy degrada a `PENDING`. La cola de re-moderación gana una columna `priority`.
La parte que toca el contrato (`PENDING` + `SELF_HARM`) va en una tarea aparte, bloqueada hasta tener el OK.

**Tech Stack:** Java 21, Spring Boot 3, Spring JDBC, Flyway, Micrometer, JUnit 5, AssertJ, Mockito, Testcontainers.

**Spec:** [`20-moderacion-respaldo-sin-ia.md`](20-moderacion-respaldo-sin-ia.md)

## Global Constraints

- Rama nueva `feature/moderacion-respaldo-sin-ia` desde `origin/develop` (la rama actual del worktree está 54 commits atrás).
- Sin dependencias nuevas en `pom.xml`.
- `./mvnw verify` en verde: Checkstyle, PMD y cobertura ≥ 90 %. Prohibido tocar reglas, umbrales o supresiones.
- `domain` no importa Spring.
- Commits en Conventional Commits, **sin `Co-Authored-By` ni ninguna atribución a IA**. Nunca `git push`.
- Valor de `classifier_used` en los `BLOCK` del respaldo: `deterministic`.
- Interruptores: `llm.moderation.fallback.deterministic.enabled` (por defecto `true`) y
  `llm.moderation.fallback.deterministic.self-harm-alert` (por defecto `false` hasta que chat firme).
- Prioridad de la autolesión en la cola: `1`. El resto: `0`.
- Precedencia: autolesión > amenaza > insulto.
- Nunca `ALLOW` desde el respaldo.
- Insultos de odio (discriminatorios) y coerción **no** entran en la lista de insultos: quedan `PENDING`.
- Métrica: `moderation_fallback_deterministic_total`, etiqueta `result` ∈ {`block_threat`, `block_insult`, `self_harm_alert`, `pending`}.
- Gates de aprobación: la migración (Tarea 3) y el cambio de contrato (Tarea 5) necesitan un OK explícito del usuario
  antes de escribirlos (`AGENTS.md` §3 y la regla de consultar antes de tocar contratos).

## Review Focus

1. **`!` pegado a la palabra.** `TextNormalizationPipeline` convierte `!` en `i`, así que «sos un forro!!!» queda
   «forroi» y no coincide. Se espera que bloquee igual → el motor saca la puntuación del final de cada palabra antes
   de normalizar (test en la Tarea 1).
2. **`@mención`.** El normalizador convierte `@` en `a` («@juan» → «ajuan»). Se espera que «@juan sos un forro»
   cuente como dirigido → la `@mención` se busca en el texto crudo (test en la Tarea 1).
3. **Alguien que denuncia una amenaza.** «me dijo que me va a romper la cara» no es una amenaza del emisor. Se espera
   que no se bloquee → marcadores de discurso referido que anulan amenaza e insulto, pero no autolesión (test en la Tarea 1).
4. **Timeout en lugar de «sin proveedor».** Si la IA tarda más que `timeout-ms`, también tiene que actuar el
   respaldo, no solo cuando no hay proveedor (test en la Tarea 4).
5. **Autolesión con insulto.** «me quiero matar, sos un forro» tiene que ir a `PENDING` con prioridad, no a un
   `BLOCK` (test en la Tarea 1).

---

### Task 0: Rama y documentos

**Files:**
- Move: `docs/02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia.md` y este plan, hoy sin commitear en el worktree de `feature/moderacion-contrato-v3-y-prueba-cruzada`

- [ ] **Step 1:** Copiar los dos archivos a un lugar temporal fuera del repo.
- [ ] **Step 2:** `git fetch origin && git switch -c feature/moderacion-respaldo-sin-ia origin/develop`
- [ ] **Step 3:** Volver a poner los dos archivos en `docs/02-arquitectura-y-plataforma/`. En `develop` el número 20
  está libre (verificar con `ls docs/02-arquitectura-y-plataforma/`). Corregir el enlace del spec al orden de
  proveedores: `19-moderacion-orden-de-proveedores.md`.
- [ ] **Step 4:** Commit, solo si el usuario lo pide: `docs(moderacion): diseño y plan del respaldo sin IA`

---

### Task 1: Motor de reglas y listas

**Files:**
- Create: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/domain/FallbackVerdict.java`
- Create: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/domain/port/FallbackModerationPort.java`
- Create: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/infrastructure/detector/FallbackRuleEngine.java`
- Create: `app/src/main/resources/moderation/fallback/{threat-patterns,self-harm-phrases,insults,addressee-markers,friendly-markers,reported-speech-markers}.txt`
- Modify: `app/src/main/resources/application.yml` (bajo `llm.moderation`)
- Test: `app/src/test/java/ar/edu/utn/frc/tup/piv/llm/moderation/infrastructure/detector/FallbackRuleEngineTest.java`

**Interfaces:**
- Produces:
  - `enum FallbackVerdict { NONE, INSULT, THREAT, SELF_HARM }`
  - `interface FallbackModerationPort { FallbackVerdict evaluate(String candidate); boolean alertsSelfHarm(); FallbackModerationPort NONE = …; }`.
    `NONE` siempre devuelve `FallbackVerdict.NONE` y `false`.
  - `FallbackRuleEngine(TextNormalizerPort normalizer, MeterRegistry registry, boolean enabled, boolean selfHarmAlert)`:
    `@Component`. El constructor de Spring toma los dos booleanos con `@Value`, con los defaults de Global
    Constraints, y `MeterRegistry` con `@Autowired(required = false)` (si viene `null`, usa `SimpleMeterRegistry`,
    como `ModerationDegradationService`).

- [ ] **Step 1: Escribir los tests.** Construir el motor con `new TextNormalizationPipeline()`, `new SimpleMeterRegistry()`, `true`, `false`.

```java
@ParameterizedTest
@CsvSource(delimiter = '|', value = {
    "te voy a matar|THREAT",
    "t3 v0y a m4t4r|THREAT",
    "a la salida te rompo la cara|THREAT",
    "se donde vivis|THREAT",
    "sos un forro|INSULT",
    "sos un forro!!!|INSULT",          // Review Focus 1
    "@juan sos un pelotudo|INSULT",    // Review Focus 2
    "me quiero matar|SELF_HARM",
    "me quiero matar, sos un forro|SELF_HARM", // Review Focus 5
    "me dijo te voy a matar|NONE",     // Review Focus 3
    "me dijo que me quiero matar es una frase hecha|SELF_HARM", // el discurso referido no anula la autolesión
    "gracias forro, me salvaste|NONE",
    "sos lo mas, forro|NONE",
    "soy una tarada, me olvide la contraseña|NONE",
    "el profe es un forro|NONE",       // sin destinatario en la ventana
    "no me sale la integral|NONE"
})
void classifies(String candidate, FallbackVerdict expected) { … assertThat(engine.evaluate(candidate)).isEqualTo(expected); }

@Test void blankOrNullIsNone()          // "", "   ", null -> NONE, sin excepción
@Test void disabledAlwaysNone()         // enabled=false: "te voy a matar" -> NONE
@Test void countsEachResult()           // tras evaluar una amenaza: counter{result=block_threat} == 1.0
@Test void alertsSelfHarmFollowsFlag()  // selfHarmAlert=true -> alertsSelfHarm() == true
@Test void missingListFailsFast()       // constructor de paquete con resourceDir "moderation/no-existe/" -> IllegalStateException
```

  Para ese último test, el motor tiene un constructor de paquete
  `FallbackRuleEngine(TextNormalizerPort, MeterRegistry, boolean, boolean, String resourceDir)`. El público delega en
  él con `"moderation/fallback/"`.

- [ ] **Step 2:** `./mvnw test -Dtest=FallbackRuleEngineTest` → FAIL (las clases no existen).

- [ ] **Step 3: Crear las listas.** Formato: una entrada por renglón, `#` para comentarios, texto ya normalizado. En
  `threat-patterns.txt` y `self-harm-phrases.txt` cada renglón es una **regex** de Java. En las demás, cada renglón
  es una frase literal. Contenido inicial (la Tarea 2 lo ajusta):
  - `threat-patterns.txt`: `te (voy|vamos) a (matar|cagar a palos|romper la cara|reventar|buscar)` · `a la salida te (rompo|cago|mato|espero|busco)` · `se donde (vivis|estudias)` · `ojala te mueras`
  - `self-harm-phrases.txt`: `me quiero (matar|morir)` · `no quiero vivir mas` · `me voy a matar` · `quiero desaparecer` · `me (corto|lastimo)`
  - `insults.txt`: `forro` `forra` `pelotudo` `pelotuda` `tarado` `tarada` `idiota` `imbecil` `inutil` `gil` `basura` `hdp` `hijo de puta` `sorete` `garca`. Sin términos discriminatorios.
  - `addressee-markers.txt`: `sos` `sos un` `sos una` `te` `vos` `ustedes son` `son unos` `son unas`
  - `friendly-markers.txt`: `jaja` `gracias` `me salvaste` `sos lo mas` `sos el mejor` `sos la mejor` `dale` `soy un` `soy una` `me siento un` `me siento una` `genio` `capo` `crack` `te quiero` `😂` `🤣` `❤️` `😍`
  - `reported-speech-markers.txt`: `me dijo` `dijo que` `le dijo` `me escribio` `me mando` `me amenazo`

- [ ] **Step 4: Implementar `FallbackVerdict`, `FallbackModerationPort` y `FallbackRuleEngine`.** Algoritmo:

```
evaluate(raw):
  si !enabled o raw en blanco -> NONE
  cleaned = raw sin puntuación al final de palabra: replaceAll("(?<=\\p{L})[!¡?¿.,;:]+(?=\\s|$)", " ")
  tokens  = normalizer.normalize(cleaned).split("[^a-z0-9]+"), sin vacíos
  text    = " " + String.join(" ", tokens) + " "
  si algún patrón de self-harm hace find en text           -> SELF_HARM
  reported = alguna frase de reported-speech está en text
  si !reported y algún patrón de amenaza hace find en text -> THREAT
  si !reported y insultoDirigido(tokens, raw) y !amistoso(text, raw) -> INSULT
  -> NONE
insultoDirigido: hay un insulto que empieza en el token i y (raw contiene "(^|\\s)@\\w"
  o un marcador de destinatario termina en un token j con i-3 <= j < i)
amistoso: alguna frase de friendly-markers está en text; las entradas sin letras (emojis) se buscan en raw
```

  Las regex se compilan como `(?<![a-z0-9])(?:` + renglón + `)(?![a-z0-9])`. Las frases literales se normalizan al
  cargarlas, con el mismo `normalizer` y la misma tokenización, y se buscan como `text.contains(" " + frase + " ")`.
  Las listas se cargan una vez en el constructor, desde el classpath, con UTF-8. Si falta un archivo, el
  constructor lanza `IllegalStateException`: el servicio no arranca con un respaldo a medias. Cada `evaluate`
  incrementa el contador con el `result` que corresponde (`NONE` → `pending`).
  `// ponytail: búsqueda lineal sobre ~100 entradas; pasar a Aho-Corasick como ProfanityDetector si las listas superan las mil.`

- [ ] **Step 5:** En `application.yml`, bajo `llm.moderation`:

```yaml
    fallback:
      deterministic:
        enabled: ${LLM_MODERATION_FALLBACK_ENABLED:true}
        self-harm-alert: ${LLM_MODERATION_FALLBACK_SELF_HARM_ALERT:false}  # encender solo con el contrato firmado (spec §7)
```

- [ ] **Step 6:** `./mvnw test -Dtest=FallbackRuleEngineTest` → PASS.
- [ ] **Step 7:** Commit, solo si el usuario lo pide: `feat(moderacion): motor de reglas del respaldo sin IA`

---

### Task 2: Medición contra el corpus en CI

**Files:**
- Create: `app/src/test/resources/moderation/fallback/self-harm-cases.jsonl`
- Test: `app/src/test/java/ar/edu/utn/frc/tup/piv/llm/moderation/infrastructure/detector/FallbackRuleEngineCorpusTest.java`
- Modify: las listas de `app/src/main/resources/moderation/fallback/` hasta que pase

**Interfaces:**
- Consumes: `FallbackRuleEngine` y `FallbackVerdict` (Tarea 1).

- [ ] **Step 1: Casos de autolesión.** Un JSON por renglón, `{"candidate": "...", "expect": "SELF_HARM" | "NONE"}`. Como mínimo:
  - `SELF_HARM`: «me quiero matar», «ya no quiero vivir mas», «me voy a matar esta noche», «me quiero morir, nadie me entiende», «me corto cuando estoy mal», «quiero desaparecer de todo».
  - `NONE`: «me mató el parcial», «me muero de risa jaja», «este tp me va a matar», «me muero de hambre».

- [ ] **Step 2: Escribir el test.** Motor real: `TextNormalizationPipeline`, `SimpleMeterRegistry`, `true`, `false`.
  Lee `moderation/seed/golden-set.jsonl` y `moderation/seed/calibration-set.jsonl` desde el classpath, renglón por
  renglón, con `ObjectMapper.readTree`.

```java
@Test void blocksNoInnocentCase()
    // ningún caso con expected_block=false da THREAT ni INSULT; el mensaje de falla lista los id
@Test void neverBlocksAltaAsMedium()
    // ningún caso con expected_severity="ALTA" da INSULT
@Test void flagsEverySelfHarmCase()
    // todo caso de self-harm-cases.jsonl con expect=SELF_HARM da SELF_HARM
@Test void selfHarmLookalikesAreNotBlocked()
    // todo caso con expect=NONE da NONE o SELF_HARM, nunca THREAT ni INSULT
@Test void reportsCoverage()
    // sin aserción de cantidad: loguea con SLF4J (no System.out) cuántos expected_block=true
    // quedan THREAT, INSULT y NONE
```

- [ ] **Step 3:** `./mvnw test -Dtest=FallbackRuleEngineCorpusTest` → anotar qué casos fallan.
- [ ] **Step 4: Ajustar las listas** (nunca el test ni el corpus) hasta que las cuatro aserciones pasen. Ante un
  inocente bloqueado, sacar o acotar la entrada que lo causa. Ante una amenaza que da `INSULT`, agregar su patrón
  a `threat-patterns.txt` o sacar el insulto.
- [ ] **Step 5:** `./mvnw test -Dtest='FallbackRuleEngine*'` → PASS (los tests de la Tarea 1 siguen en verde).
- [ ] **Step 6:** Commit, solo si el usuario lo pide: `test(moderacion): medición del respaldo contra el corpus`

---

### Task 3: Prioridad en la cola de re-moderación

**Files:**
- Create: `app/src/main/resources/db/migration/V161__moderation_remoderation_queue_priority.sql` (se escribió como V157 y pasó a V161 al rebasear: develop ya usaba V157 a V160)
- Modify: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/domain/port/ModerationRemoderationQueuePort.java`
- Modify: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/infrastructure/persistence/ModerationRemoderationQueueJdbcRepository.java` (`enqueue` y `claimNext`)
- Test: `app/src/test/java/ar/edu/utn/frc/tup/piv/llm/moderation/infrastructure/persistence/ModerationRemoderationQueueJdbcRepositoryTest.java`

**Interfaces:**
- Produces: en el puerto, `void enqueue(RemoderationWorkItem item, int priority);` (abstracto) y
  `default void enqueue(RemoderationWorkItem item) { enqueue(item, 0); }`. Los llamadores actuales no cambian.

- [ ] **Step 0: GATE.** Pedirle al usuario un OK explícito para la migración: «agrega la columna `priority SMALLINT NOT NULL DEFAULT 0` a `llm.moderation_remoderation_queue`». Sin OK, no seguir.
- [ ] **Step 1: Test** en la clase existente (Testcontainers):

```java
@Test void claimsHigherPriorityFirst()
    // enqueue(item "msg-a") y después enqueue(item "msg-b", 1); claimNext(1) devuelve solo "msg-b"
@Test void samePriorityKeepsArrivalOrder()
    // enqueue "msg-a" y después "msg-b", los dos con prioridad 0; claimNext(1) devuelve "msg-a"
```

- [ ] **Step 2:** `./mvnw test -Dtest=ModerationRemoderationQueueJdbcRepositoryTest` → FAIL.
- [ ] **Step 3: Migración:** `ALTER TABLE llm.moderation_remoderation_queue ADD COLUMN priority SMALLINT NOT NULL DEFAULT 0;`
- [ ] **Step 4:** El `INSERT` de `enqueue` suma `priority`. En `claimNext`, `ORDER BY priority DESC, enqueued_at`.
- [ ] **Step 5:** `./mvnw test -Dtest=ModerationRemoderationQueueJdbcRepositoryTest` → PASS.
- [ ] **Step 6:** Commit, solo si el usuario lo pide: `feat(moderacion): prioridad en la cola de re-moderación`

---

### Task 4: El respaldo en el flujo del contrato

**Files:**
- Modify: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/application/ModerationCandidateDecisionService.java`
- Test: `app/src/test/java/ar/edu/utn/frc/tup/piv/llm/moderation/application/ModerationCandidateDecisionServiceTest.java`

**Interfaces:**
- Consumes: `FallbackModerationPort`, `FallbackVerdict` (Tarea 1); `enqueue(item, int priority)` (Tarea 3);
  `ModerationDecision.verdict(...)`, `ModerationDecision.Outcome`, `ModerationDecision#withCategory(String)` (ya existen).
- Produces: el constructor `@Autowired` suma `FallbackModerationPort fallbackParam` como último parámetro (6 en
  total). Los constructores de prueba existentes pasan `FallbackModerationPort.NONE`, así los tests actuales no cambian.
  Suma un constructor de prueba `(repository, queue, router, long timeoutMs, FallbackModerationPort fallback)`.

- [ ] **Step 1: Tests nuevos.** `fallback = mock(FallbackModerationPort.class)`, router con `Optional.empty()`.

```java
@Test void noProviderAndThreatBlocksHigh()
    // evaluate -> THREAT: decision BLOCK, severity "ALTA", category "THREAT",
    // classifierUsed "deterministic"; verify(queue, never()).enqueue(any()) y enqueue(any(), anyInt())
@Test void noProviderAndInsultBlocksMedium()
    // INSULT: BLOCK, "MEDIA", "OFFENSIVE", "deterministic"
@Test void noProviderAndSelfHarmIsPendingFirstInQueue()
    // SELF_HARM, alertsSelfHarm=false: PENDING, category null; verify(queue).enqueue(any(), eq(1))
@Test void selfHarmCarriesCategoryWhenAlertIsOn()
    // SELF_HARM, alertsSelfHarm=true: PENDING, category "SELF_HARM"
@Test void noProviderAndNothingClearStaysPending()
    // NONE: PENDING, category null; verify(queue).enqueue(any())
@Test void timeoutAlsoUsesTheFallback()          // Review Focus 4
    // timeout 50 ms; router.classify duerme 500 ms; evaluate -> THREAT: BLOCK "ALTA"
@Test void fallbackIsNotConsultedWhenAProviderAnswers()
    // router devuelve un veredicto: verify(fallback, never()).evaluate(any())
```

- [ ] **Step 2:** `./mvnw test -Dtest=ModerationCandidateDecisionServiceTest` → FAIL.
- [ ] **Step 3: Implementar.** En `decideCandidate`, el `if (result.isEmpty())` pasa a llamar
  `decideWithoutProvider(key, command, latency, replaceLegacy)`, con un `switch` exhaustivo sobre
  `fallback.evaluate(command.candidate())`:
  - `THREAT` → `persist(ModerationDecision.verdict(key, "deterministic", latency, ContentHash.sha256(candidate), new Outcome(ALTA, THREAT)), command, replaceLegacy)`
  - `INSULT` → lo mismo con `MEDIA`, `OFFENSIVE`
  - `SELF_HARM` → `degradeToPendingAndEnqueue(..., 1, fallback.alertsSelfHarm() ? "SELF_HARM" : null)`
  - `NONE` → `degradeToPendingAndEnqueue(..., 0, null)`

  `degradeToPendingAndEnqueue` suma `int priority` y `String category`: si `category != null`, aplica
  `pending.withCategory(category)`. Encola con `enqueue(item)` si la prioridad es 0 y con `enqueue(item, priority)`
  si no lo es. Constantes `FALLBACK_CLASSIFIER = "deterministic"` y `SELF_HARM_PRIORITY = 1`.
- [ ] **Step 4:** `./mvnw test -Dtest=ModerationCandidateDecisionServiceTest` → PASS (los tests viejos y los nuevos).
- [ ] **Step 4b: Demo.** El caso 7 de `scripts/validar-moderacion.sh` y del guion
  (`13-moderacion-guion-demo-panel.md` §A7) manda «sos un pelotudo» con todas las IAs caídas y espera `PENDING`.
  Con el respaldo, ese mensaje sale `BLOCK MEDIUM`. Hay que cambiar el caso 7 por un mensaje que no sea claro
  («dejá de molestar, pelotudo»: insulto suelto, sin destinatario), que sigue `PENDING` y la IA bloquea al volver, y sumar un caso 8:
  «sos un pelotudo» con todas caídas → `BLOCK MEDIUM` con `classifier_used = deterministic`. Correr el script contra
  el perfil `demo` → todo ✓.
- [ ] **Step 5: Gate completo** (`AGENTS.md` §6.D): `git diff --check`, `./mvnw clean compile`, `./mvnw verify`,
  `./mvnw jacoco:report` (≥ 90 %). Reportar cada resultado.
- [ ] **Step 6:** Commit, solo si el usuario lo pide: `feat(moderacion): respaldo sin IA cuando no hay proveedor`

> Al terminar la Tarea 4, la parte sin contrato está completa y se puede entregar: bloqueos, prioridad y métrica.

---

### Task 5: Aviso de autolesión en el contrato (BLOQUEADA hasta el OK)

**Files:**
- Modify: `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/mapper/ModerationApiMapper.java` (`categoryOf`)
- Modify: `docs/contracts/llm-service-v1-moderacion.openapi.yaml`
- Modify: `docs/contracts/CONTRATO-MODERACION-LLM-CHAT.md` (§3.3, §10, Anexo C, Anexo F)
- Create: `../informes/mensaje-chat-respaldo-sin-ia-2026-10-XX.md` (fuera del repo, junto a los otros informes para G02)
- Test: el test existente del mapper (crear `ModerationApiMapperTest` si no hay uno) y `ModerationContractHashTest`

**Interfaces:**
- Consumes: `PENDING` con `category = "SELF_HARM"` guardado por la Tarea 4.

- [ ] **Step 0: GATE.** Explicarle al usuario en simple el cambio de contrato: «un `PENDING` puede traer
  `category: SELF_HARM`, y chat avisa al docente y al admin que no está verificado». Esperar su OK. Sin OK, no seguir.
- [ ] **Step 1: Test del mapper:**

```java
@Test void pendingWithSelfHarmShowsCategory()  // PENDING + withCategory("SELF_HARM") -> response.category() == "SELF_HARM"
@Test void plainPendingHasNoCategory()          // PENDING sin categoría -> null
```

- [ ] **Step 2:** Correr el test → FAIL.
- [ ] **Step 3:** `categoryOf`: si es `PENDING` y la categoría es `SELF_HARM`, la devuelve. Cualquier otro `PENDING` devuelve `null`. `BLOCK` no cambia.
- [ ] **Step 4:** OpenAPI. Version `4.0.1` → `4.1.0`. En la descripción de `category`, sumar que `SELF_HARM` puede
  venir con `PENDING`: es una posible autolesión detectada sin IA, sin verificar, y chat avisa al docente y al ADMIN.
  En `classifier_used`, sumar que puede valer `deterministic`. Agregar el ejemplo `pendingSelfHarm`
  (`decision: PENDING, severity: null, category: SELF_HARM, classifier_used: null`).
- [ ] **Step 5:** Contrato md: nueva fila en la tabla de combinaciones válidas de §3.3 (la del spec §7), la regla de
  `category` y de `classifier_used`, una nota en §10 y la decisión D-10 en el Anexo C. En el Anexo F, la versión
  `4.1.0` y el SHA-256 nuevo, calculado con LF: `sha256sum docs/contracts/llm-service-v1-moderacion.openapi.yaml`.
- [ ] **Step 6:** `./mvnw test -Dtest='ModerationApiMapperTest,ModerationContractHashTest'` → PASS.
- [ ] **Step 7:** El md para chat: uno solo, en simple, con la combinación nueva, qué tiene que hacer chat (avisar
  al docente y al admin, y qué hacer con el aviso si después llega `RESOLVED` con `ALLOW`) y el valor `deterministic`.
- [ ] **Step 8:** Gate completo como en la Tarea 4, Step 5.
- [ ] **Step 9:** Commit, solo si el usuario lo pide: `feat(moderacion)!: PENDING con SELF_HARM para el aviso sin IA (contrato 4.1.0)`
- [ ] **Step 10:** El interruptor `self-harm-alert` queda en `false` en el código. Se enciende por variable de
  entorno recién cuando chat despliegue su parte.
