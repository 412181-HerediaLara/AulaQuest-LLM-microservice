# Skill Hub — entradas de `llm-service`

Registro de las entradas del Skill Hub que publica el equipo de `llm-service` (`owning_team: Evaluación LLM`).
Las entradas están en **inglés** (el índice de búsqueda del hub es en inglés). El texto vigente de cada una está
en el espejo local [`.skill-hub/`](../../../.skill-hub/), copiado tal cual del campo `file` de `get_skill`: no se
edita a mano, se vuelve a bajar cuando el hub publica una versión nueva.

## Estado (verificado con `get_skill` el 2026-09-27)

Los adjuntos se compararon por tamaño y `sha256` completo con los archivos del repo en la rama
`feature/contratos-kafka`: son idénticos byte a byte.

| Entrada | Versión | Adjunto (archivo del repo) | Espejo |
|---|---|---|---|
| `llm-service-http-contract` | v6 | [`../llm-service.openapi.yaml`](../llm-service.openapi.yaml) · 66.614 bytes · `sha256 44639a3b00a882e5fe8ac7686b5d1678d93250428ee8c38fdb63b7cbec457dc4` | [`llm-service-http-contract.md`](../../../.skill-hub/llm-service-http-contract.md) |
| `llm-service-kafka-contract` | v10 | [`../llm-service.asyncapi.yaml`](../llm-service.asyncapi.yaml) · 17.022 bytes · `sha256 a7a38cfd4f2558cffc8ccddf2c32b5c61248c8ed3b7723b1db8804644c093358` | [`llm-service-kafka-contract.md`](../../../.skill-hub/llm-service-kafka-contract.md) |
| `building-the-practice-service-tutor-client-and-score-consumer` | v5 | [`../equipos/llm-service-contrato-para-desafios-practicos.md`](../equipos/llm-service-contrato-para-desafios-practicos.md) (guía v3) · 55.065 bytes · `sha256 e7580b90e7e8357c830079eb8b16f68ce299f93528c0bf22c275807db62e3f1c` | [`building-the-practice-service-tutor-client-and-score-consumer.md`](../../../.skill-hub/building-the-practice-service-tutor-client-and-score-consumer.md) |
| `chat-service-moderation-contract` | v2 | [`../equipos/tema-11-chat.md`](../equipos/tema-11-chat.md) · 14.657 bytes · `sha256 064a08f5a7ae83cc05caaf75282f697426cf783659d6db5b62306d59f410ffda` | [`chat-service-moderation-contract.md`](../../../.skill-hub/chat-service-moderation-contract.md) |
| `practice-deferred-evaluation-resilience-contract` | v4 | **Reemplazada** por `llm-service-kafka-contract`: la v4 es solo un aviso para que nadie la siga. Falta que un admin la dé de baja | — (sin copia local) |

La plataforma Kafka la define el grupo de Notificaciones en `contratos-kafka` (v3), que no es nuestra; su copia
local está en [`.skill-hub/contratos-kafka.md`](../../../.skill-hub/contratos-kafka.md).

## Si cambia un contrato del repo

Cualquier cambio en uno de los archivos adjuntos deja al hub desactualizado. Para resincronizar:

1. `get_skill` de la entrada, para tomar su `version` como `base_version`.
2. `propose_revision` con el texto nuevo y el archivo del repo como adjunto, copiado de `git show HEAD:<ruta>`
   (finales de línea LF).
3. Cuando un admin acepta la revisión, `get_skill` otra vez: el `size_bytes` y el `sha256` del adjunto tienen que
   coincidir con el archivo del repo. El hub no muestra el hash mientras la revisión está pendiente.
4. Guardar el campo `file` en el espejo `.skill-hub/` y actualizar la tabla de arriba.

## Pendiente

- **Revisión v11 de `llm-service-kafka-contract` (propuesta el 2026-09-27, sin revisar).** Quita la "brecha
  conocida" de `timestamp`/`producer`/`traceparent`/`X-Request-Id`: desde el commit `9831fb7` se rechazan a
  `event_dead_letter` y la correlación del `ATTEMPT_CLOSED` pasa a los `SCORE_*`. No reenvía el adjunto (el
  AsyncAPI no cambió). Cuando un admin la acepte: `get_skill`, confirmar que el adjunto sigue siendo 17.022 bytes
  con el mismo `sha256`, guardar el `file` en `.skill-hub/` y pasar la tabla a v11.
- **Revisión v6 de `building-the-practice-service-tutor-client-and-score-consumer` (propuesta el
  2026-09-27, sin revisar).** Suma a las pruebas del paso 3 los rechazos por envelope y headers y la
  correlación del `SCORE_*`, y adjunta la guía corregida (commit `72e426e`: sin brechas de validación ni de
  correlación, y sin las dos frases viejas de la tabla "Qué se puede probar hoy" y del Anexo A). El adjunto
  se mandó como texto; al aceptarse, confirmar que mide 55.793 bytes con `sha256
  fcd52058e804a5668d960ac53531aa2046377c9daf4251902c7e151afa8aaef8` y, si no coincide, reenviarlo. La guía registra la corrida del
  script del evaluador ampliado (23 de 23 casos OK contra el compose local, 2026-09-27).

- **Baja de `practice-deferred-evaluation-resilience-contract`.** Su contenido propio pasó a
  `llm-service-kafka-contract` v10 (no bloquear la entrega, RF-IA-27; el modificador de XP PAR-05 lo aplica el
  motor de desafíos, Tema 03; ideas propuestas de reintento y reanudación). La v4 quedó como aviso de
  "reemplazado"; falta que un admin borre la entrada del hub.
- **Acortar.** El skill de Tema 05 y el contrato de chat podrían remitir a los contratos en vez de repetir
  tópico, keys y envelope.

## Notas

- El detector de duplicados del hub compara el **título** con el texto de las entradas existentes. Un título
  como "Integrating practice-service with llm-service" repite casi palabra por palabra el `when_to_use` de
  `llm-service-http-contract`, y por MCP se rechaza sin permitir justificar. Por eso el skill se llama
  "Building the practice-service tutor client and score consumer".
- `propose_revision` no borra ni depreca entradas: eso lo hace un admin del hub.
