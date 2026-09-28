# Skill Hub — entradas de `llm-service`

Registro de las entradas del Skill Hub que publica el equipo de `llm-service` (`owning_team: Evaluación LLM`).
Las entradas están en **inglés** (el índice de búsqueda del hub es en inglés). El texto vigente de cada una está
en el espejo local [`.skill-hub/`](../../../.skill-hub/), copiado tal cual del campo `file` de `get_skill`: no se
edita a mano, se vuelve a bajar cuando el hub publica una versión nueva.

## Estado (verificado con `get_skill` el 2026-09-28)

Los adjuntos se compararon por tamaño y `sha256` completo con los archivos del repo en la rama
`develop`: son idénticos byte a byte.

| Entrada | Versión | Adjunto (archivo del repo) | Espejo |
|---|---|---|---|
| `llm-service-http-contract` | v7 | [`../llm-service.openapi.yaml`](../llm-service.openapi.yaml) · 66.791 bytes · `sha256 dfc9c9e488232cfa9fc6818b0269ede407cc0adff435dbde3d8245aaedfdc588` | [`llm-service-http-contract.md`](../../../.skill-hub/llm-service-http-contract.md) |
| `llm-service-kafka-contract` | v12 | [`../llm-service.asyncapi.yaml`](../llm-service.asyncapi.yaml) · 17.022 bytes · `sha256 a7a38cfd4f2558cffc8ccddf2c32b5c61248c8ed3b7723b1db8804644c093358` | [`llm-service-kafka-contract.md`](../../../.skill-hub/llm-service-kafka-contract.md) |
| `building-the-practice-service-tutor-client-and-score-consumer` | v7 | [`../equipos/llm-service-contrato-para-desafios-practicos.md`](../equipos/llm-service-contrato-para-desafios-practicos.md) (guía v3) · 55.793 bytes · `sha256 fcd52058e804a5668d960ac53531aa2046377c9daf4251902c7e151afa8aaef8` | [`building-the-practice-service-tutor-client-and-score-consumer.md`](../../../.skill-hub/building-the-practice-service-tutor-client-and-score-consumer.md) |
| `chat-service-moderation-contract` | v2 | [`../equipos/tema-11-chat.md`](../equipos/tema-11-chat.md) · 14.657 bytes · `sha256 064a08f5a7ae83cc05caaf75282f697426cf783659d6db5b62306d59f410ffda` | [`chat-service-moderation-contract.md`](../../../.skill-hub/chat-service-moderation-contract.md) |
| `practice-deferred-evaluation-resilience-contract` | v4 | **Reemplazada** por `llm-service-kafka-contract`: la v4 es solo un aviso para que nadie la siga. Falta que un admin la dé de baja | — (sin copia local) |

La plataforma Kafka la define el grupo de Notificaciones en `contratos-kafka` (v3), que no es nuestra; su copia
local está en [`.skill-hub/contratos-kafka.md`](../../../.skill-hub/contratos-kafka.md).

## Revisiones enviadas, pendientes de aprobación (2026-09-28)

Propuestas con `propose_revision` sobre la versión publicada de cada entrada (v7, o v12 para Kafka). El adjunto es el archivo del commit que agrega
esta sección (`git show HEAD:<ruta>`, finales LF). Cuando un admin las acepte, verificar tamaño y `sha256` con
`get_skill`, bajar el espejo y pasar la fila a la tabla de arriba.

| Entrada | Versión propuesta | Adjunto | Qué cambia |
|---|---|---|---|
| `llm-service-http-contract` | v8 | [`../llm-service.openapi.yaml`](../llm-service.openapi.yaml) · 73.339 bytes · `sha256 bcc519d6f338dba58a94ea12fd89df8c9fe78e4ed3e72c9795fae477e1ac2e77` | El tutor toma al alumno del `learnerId` cuando no llega `X-Delegated-User` (así llama el Gateway con un token de servicio); `403` solo si el delegado es inválido o distinto de `learnerId`; los `400` son `problem+json`; el Gateway corta a los 3 s. El adjunto también pone al día el OpenAPI, que en la v7 ya era anterior al de `develop` (66.791 contra 73.305 bytes) |
| `building-the-practice-service-tutor-client-and-score-consumer` | v8 | [`../equipos/llm-service-contrato-para-desafios-practicos.md`](../equipos/llm-service-contrato-para-desafios-practicos.md) (guía v4) · 58.332 bytes · `sha256 b95df4ded2aa80d49eb9eebf4c22814abb044ac83c055b3d2f5f8e3635976090` | Lo mismo del tutor, más: identidad `practical-challenge-service`, broker desde la mesh `tpi-plataforma.tail767776.ts.net:9092`, `llm.events` y `llm.events.DLT` ya creados, y sin el timeout de 30 s |
| `llm-service-kafka-contract` | v13 | [`../llm-service.asyncapi.yaml`](../llm-service.asyncapi.yaml) (v5.0.1) · 17.983 bytes · `sha256 486c07a3587d8ed5b448d8c29ae7bee18d401adc94d923989c6bd806d6ec7746` | `llm.events` y `llm.events.DLT` ya existen en el broker compartido (`x-topic-status: available`); servidor `mesh` `tpi-plataforma.tail767776.ts.net:9092`; verificación en la plataforma real. Canales, payloads y keys no cambian |

## Si cambia un contrato del repo

Cualquier cambio en uno de los archivos adjuntos deja al hub desactualizado. Para resincronizar:

1. `get_skill` de la entrada, para tomar su `version` como `base_version`.
2. `propose_revision` con el texto nuevo y el archivo del repo como adjunto, copiado de `git show HEAD:<ruta>`
   (finales de línea LF).
3. Cuando un admin acepta la revisión, `get_skill` otra vez: el `size_bytes` y el `sha256` del adjunto tienen que
   coincidir con el archivo del repo. El hub no muestra el hash mientras la revisión está pendiente.
4. Guardar el campo `file` en el espejo `.skill-hub/` y actualizar la tabla de arriba.

## Pendiente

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
