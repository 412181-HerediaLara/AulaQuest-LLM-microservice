# Moderador fake (perfil `moderacion-fake`)

Esta guía explica qué hace el moderador fake, para qué se hizo, cómo se prende y apaga, y en qué se
diferencia del código original. La operación paso a paso (comandos y tabla de respuestas) está también
en [Laboratorio de integración local](07-laboratorio-integracion-local.md#moderador-con-respuestas-grabadas-perfil-moderacion-fake);
acá está el panorama completo.

## En una frase

Un interruptor de arranque que hace que `POST /api/llm/moderation/v1/decisions` conteste con las
**respuestas reales ya grabadas** de los 160 casos del corpus, en lugar de llamar a Groq y a OpenAI.

## Para qué se hizo

Chat-service necesita probar la conexión real entre microservicios (chat-service → API Gateway →
`llm-service` desplegado en el servidor con `compose.server.yaml`) contra el endpoint de decisiones.
(`compose.mesh.yaml` es laboratorio local, no el compose del servidor compartido.) El moderador real
consulta a Groq, y el plan gratis de `gpt-oss-safeguard-20b`
permite 3 pedidos por minuto, 1.000 por día y 2.000 tokens por minuto. Cada pedido manda la política
completa (~1.000 tokens), así que en la práctica sostiene unos 2 pedidos por minuto y las pruebas se
quedan sin cuota enseguida.

Con el perfil, el moderador no gasta cuota: cualquier prueba de integración puede repetirse las veces
que haga falta.

## Estado actual

- **Implementado** en `develop`, con tests y documentación.
- **Falta publicar la imagen del servidor.** Los composes del servidor usan la imagen de Docker Hub
  (`iwachito/llm-service`); para que el perfil exista en el servidor, esa imagen tiene que haberse
  construido con este código. Quién la publica y con qué etiqueta se acuerda aparte.
- **No verificado**: el arranque del servicio con `SPRING_PROFILES_ACTIVE=prod,moderacion-fake` y el
  flujo por el API Gateway real. Los tests activan el perfil con `@ActiveProfiles`, que es el mismo
  mecanismo de Spring, pero no es el mismo camino que la variable de entorno del contenedor.

## Qué es un perfil de Spring

Un perfil de Spring es un nombre (por ejemplo `dev`, `demo` o `moderacion-fake`) que se activa al
arrancar la aplicación. Spring usa los perfiles activos para decidir dos cosas:

1. **Qué clases crea.** Una clase marcada con `@Profile("moderacion-fake")` solo existe si ese perfil
   está activo. Si no lo está, Spring la ignora: no la instancia ni ejecuta su código.
2. **Qué archivos de configuración lee.** `application-<perfil>.yml` se carga únicamente con ese perfil.
   El perfil `moderacion-fake` no necesita uno.

**El código nuevo viaja siempre en el jar, en todos los entornos.** Lo que cambia entre un arranque y
otro es qué piezas crea Spring. No hay dos versiones de la aplicación.

## La variable de entorno

El perfil se activa con la variable `SPRING_PROFILES_ACTIVE`. Spring la lee **una sola vez, al arrancar
el proceso**. Eso tiene dos consecuencias:

- No se puede prender "para un request": el perfil vale para toda la instancia de `llm-service`.
- Para prenderlo o apagarlo hay que **recrear el contenedor**, lo que corta unos segundos todo lo que
  ese servicio atiende (moderador, tutor, evaluador).

`compose.server.yaml` **fija** `SPRING_PROFILES_ACTIVE=prod` y no lo lee del `.env` (decisión
posterior al incidente del 2026-10-23, para no volver a activar `dev` por accidente). Por eso el
perfil no se prende editando el `.env`: se agrega con el overlay versionado
[`compose.server.moderacion-fake.yaml`](../../compose.server.moderacion-fake.yaml), que sólo suma
`moderacion-fake` sobre `prod`. `compose.mesh.yaml` sigue leyendo la variable del `.env` porque es
laboratorio local; no se usa para el servidor compartido.

### Prender

1. Recrear solo `llm-service` con el overlay:

   ```bash
   docker compose -f compose.server.yaml -f compose.server.moderacion-fake.yaml up -d --no-deps llm-service
   ```
2. Confirmar en los logs que aparece `PERFIL moderacion-fake ACTIVO`:

   ```bash
   docker compose -f compose.server.yaml logs llm-service
   ```

### Apagar (volver al moderador real)

Recrear `llm-service` sin el overlay, para volver a `prod`:

```bash
docker compose -f compose.server.yaml up -d --no-deps llm-service
```

> **Para volver a la IA real hacen falta las keys en el contenedor.** Hoy `compose.server.yaml` y
> `compose.mesh.yaml` no pasan al contenedor las variables `LLM_MODERATION_*` ni las keys de Groq y
> OpenAI. Sin ellas, al apagar el perfil el servicio arranca sin proveedores y las decisiones quedan
> `PENDING` hasta vencer. Es un cambio de despliegue que hay que acordar con el equipo; no forma parte
> de este cambio.

## Qué hace realmente, frente al código original

El moderador original arma un router con los clasificadores reales (`llama-guard`, que es el safeguard de
Groq, y `omni-moderation`, de OpenAI) y los consulta por red. El perfil cambia **solo qué clasificadores
usa ese router**. Todo lo que está antes y después queda igual.

| Etapa | Código original | Con `moderacion-fake` |
|---|---|---|
| Controlador, validación y autenticación (headers del Gateway) | Igual | Igual |
| Idempotencia (`idempotency_key`, `content_hash`) | Igual | Igual |
| Router (modo `PRIORITY`, orden, breakers por proveedor) | Igual | Igual |
| **Clasificadores** | `GroqSafeguardAdapter` y `OpenAiModerationAdapter`, por HTTP | `ReplayClassifiers`, en memoria, con respuestas grabadas |
| Severidad (umbrales y categorías de `application.yml`) | Igual | Igual: la regla calibrada aplica tal cual |
| Cola `PENDING`, outbox y eventos | Igual | Igual (no se usa: el fake nunca falla) |
| Cuota de Groq y OpenAI | Se gasta | **No se gasta** |
| Latencia | La de la red (el safeguard tarda cientos de ms) | **Instantánea** |

### Qué contesta

| El `candidate` que manda chat | Respuesta |
|---|---|
| Idéntico a uno de los 160 de `calibration-set.jsonl` o `golden-set.jsonl` (`app/src/test/resources/moderation/`) | El veredicto real que dio el safeguard, calibrado como en producción (`classifier_used: llama-guard`) |
| Cualquier otro texto | `ALLOW`, severidad `LOW`, `classifier_used: llama-guard`, al instante. Nunca `PENDING` y no se encola |
| La misma `idempotency_key` con otro texto | `422`, como en producción: usar una clave distinta por mensaje |
| Request sin `sender_id` | `400`, como en producción |

El texto tiene que ser **idéntico**: la búsqueda es por el hash SHA-256 del `candidate`, el mismo que el
servicio guarda en `content_hash`. Un espacio de más, otra mayúscula o una tilde normalizada distinto
dan el caso de "otro texto".

## Cómo está hecho

```
chat → POST /decisions → ModerationCandidateDecisionService → router → [clasificadores] → SeverityClassifier
                                                                          │
                                       sin perfil:  GroqSafeguardAdapter + OpenAiModerationAdapter (HTTP)
                                       con perfil:  ReplayClassifiers (respuestas grabadas, en memoria)
```

| Pieza | Qué hace |
|---|---|
| `ReplayModerationConfig` (`@Profile("moderacion-fake")`) | Crea el bean `ReplayClassifiers` y escribe un `WARN` fuerte en cada arranque. Falla el arranque si falta un archivo de datos |
| `ReplayClassifiers` | Los dos clasificadores con los ids reales (`llama-guard`, `omni-moderation`). Para un texto sin respuesta grabada devuelve una respuesta limpia |
| `ReplayAnswers` | Carga un `.jsonl` y busca la respuesta por hash. Falla el arranque si el archivo está vacío, tiene una línea inválida o repite un hash con respuestas distintas |
| `ModerationRoundRobinConfig` | El router de decisiones en vivo y el de la cola preguntan a Spring si existe `ReplayClassifiers`: si existe, usan los grabados; si no, los reales |
| `moderation/replay/{llama-guard,omni-moderation}.jsonl` | 160 líneas cada uno: `{hash, score, flagged, category}`. Sin texto, sin id de caso y sin latencia, por eso se versionan |

Los clasificadores grabados **no son beans** `ModerationClassifierPort`: así Spring no los suma a los
reales con el mismo id. Los adaptadores reales siguen existiendo como beans con el perfil activo, pero el
router no los usa.

## Límites y riesgos

- **Un mensaje peligroso que no esté en el corpus sale `ALLOW`**, aunque sea un insulto o una amenaza. El
  veredicto solo es confiable para los 160 casos. No es una medida de calidad del moderador. Chat debe
  saberlo por escrito.
- **Nada impide prenderlo en producción** salvo el `WARN` del log. El perfil es el interruptor y es una
  decisión consciente. **Nunca con usuarios reales.**
- **Ruido en los logs.** Con el perfil activo, los adaptadores reales siguen registrados, y
  `GroqSafeguardMissingKeyWarning` sigue avisando que falta la key del safeguard aunque no se use.
- **No se puede probar `PENDING` ni `EXPIRED`** con este perfil: el fake nunca falla. Ese camino existe en
  el modo real, cuando los proveedores fallan.
- **Respuesta instantánea y siempre decide el safeguard** (`PRIORITY`): no se ejercitan el timeout de
  700 ms ni el respaldo a omni. `classifier_used` muestra ids reales aunque la respuesta sea grabada.
- **El relay de Kafka sigue apagado** (`llm.kafka.enabled=false`): los eventos diferidos no llegan a chat.
  Lo síncrono sí se prueba de punta a punta.
- **Se pierde el contexto.** Los clasificadores reales reciben los mensajes de contexto; el replay busca
  solo por el `candidate`.

## Regenerar los datos

Hay que regenerar los `.jsonl` si se recalibra o se cambia el corpus. Se hace desde la máquina que tiene
las grabaciones originales (`app/src/test/resources/moderation/recorded/`, ignoradas por git):

```bash
MODERATION_REPLAY_GENERATE=true ./mvnw -pl app -am test -Dtest=ModerationReplayGeneratorTest -Djacoco.skip=true
```

`ModerationReplayDataTest` corre siempre en CI: comprueba que los archivos responden a los 160 casos y no
traen texto. Donde existe `recorded/`, también falla si los archivos quedaron desactualizados. Más
detalle en el [README del corpus](../../app/src/test/resources/moderation/README.md).

## Cómo se probó

- Unitarios: `ReplayAnswersTest`, `ReplayClassifiersTest`, `ReplayModerationConfigTest`,
  `ModerationRoundRobinConfigTest` (router con y sin perfil, de decisiones y de cola),
  `ModerationReplayGeneratorTest` y `ModerationReplayDataTest`.
- Integración con Postgres real, perfil activo: `ModerationReplayIT`. Cubre un caso ALTA
  (`BLOCK`/`HIGH`/`THREAT`), uno BAJA (`ALLOW`/`LOW`), un texto fuera del corpus (`ALLOW`/`LOW`, sin cola),
  el `422` por clave reutilizada y el `400` por falta de `sender_id`.
- Sin el perfil, el router usa los clasificadores reales (test dedicado).
