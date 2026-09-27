# Mensaje para Tema 05 — integración con `llm-service` (2026-09-20)

> Texto listo para pegar en el canal de Tema 05 (Desafíos Prácticos). Todo lo que necesitan está en el Skill Hub
> (skill `building-the-practice-service-tutor-client-and-score-consumer` v5 con la guía adjunta, y los contratos
> `llm-service-http-contract` v6 y `llm-service-kafka-contract` v9); si difieren, manda la guía
> [`llm-service-contrato-para-desafios-practicos.md`](llm-service-contrato-para-desafios-practicos.md). Estado de las
> entradas: [`../skillhub/README.md`](../skillhub/README.md).

---

Hola equipo de Desafíos Prácticos. Todo lo que necesitan para integrarse con llm-service (tutor de IA y evaluador de intentos) está en el Skill Hub, no hace falta que les pasemos archivos.

**Cómo encontrarlo.** Busquen llm-service (las búsquedas funcionan mejor en inglés). Empiecen por el skill `building-the-practice-service-tutor-client-and-score-consumer`: trae el orden de armado, los casos de prueba y adjunta la guía completa (`llm-service-contrato-para-desafios-practicos.md`, en español), con el plan, la receta del token, el contrato y los puntos abiertos. Después miren los dos contratos: `llm-service-http-contract` (OpenAPI del tutor) y `llm-service-kafka-contract` (AsyncAPI de los eventos, **v5**). Si algo difiere, manda la guía.

**El plan.** Primero responde un bot de prueba —tutor y evaluador **completamente mockeados**, sin modelo real y sin la rúbrica/calibración real—, para que integren y prueben libremente la conexión, los errores y los eventos sin esperar a nada de eso. Después pasamos al tutor real y a que el evaluador aplique la calibración de cada cohorte; el contrato no cambia, solo el contenido de lo que devolvemos.

**Para que sepan qué están probando.** El bot da una respuesta y un score con la forma correcta (`SCORE_CALCULATED`, 0-100 y desglose por dimensión), pero el texto es de plantilla y la nota siempre sale de la misma rúbrica institucional fija de config, no de la calibración que un docente active para esa cohorte (todavía no hay un mapa cohorte → curso). Es a propósito: en esta etapa se prueba el circuito completo (HTTP, Kafka, errores, idempotencia), no la calidad del tutor ni la nota — eso llega con el modelo y la calibración reales, sin que tengan que cambiar nada de su lado.

**Los eventos siguen el contrato Kafka de Notificaciones (`contratos-kafka`, que reemplaza al `KAFKA.pdf`).** El HTTP del tutor y los campos de los payloads no cambian; los eventos se rigen por estas reglas:
- El envelope tiene **6 campos**: `eventId`, `eventType`, `eventVersion`, `timestamp`, `producer`, `payload`. **`eventVersion` es obligatorio y vale `1`.** `producer` con formato `tema-XX-service-name` (el nuestro: `tema-07-llm-service`).
- Los tipos son `ATTEMPT_CLOSED`, `SCORE_CALCULATED` y `SCORE_DEFERRED` (con guion bajo).
- El bus es `event-bus:29092` (`KAFKA_BOOTSTRAP`) y el `group-id` es uno propio con formato `tema-XX-service-group` (el nuestro: `tema-07-llm-service-group`).
- **Un solo tópico, `llm.events`**: ahí publican el `ATTEMPT_CLOSED` (key `attemptId`) y ahí leen los `SCORE_*` (key `attemptId`). Lo crea Notificaciones y todavía no existe en el broker compartido.
- Ojo con tres cosas: `llm.events` mezcla varios `eventType` (incluido su propio `ATTEMPT_CLOSED`), así que filtren por `eventType`. Publicamos JSON plano con `StringSerializer`, sin header `__TypeId__`: lean el cuerpo como texto. Y publiquen `timestamp` como texto ISO-8601 (`@JsonFormat(shape = STRING)`), no como número.

**Lo que hoy bloquea las pruebas, y no depende de nosotros:** el alta de `practice-service` en la plataforma (scope `llm.tutor.interact`, allowlist del Gateway) y que Notificaciones cree `llm.events` en el broker.

**Lo que necesitamos de ustedes:** confirmar los puntos de la sección 10 de la guía: tópico `llm.events`, valor estable de `producer`, `eventVersion: 1`, `timestamp` como texto ISO-8601 UTC y los headers de correlación obligatorios, payload del score, cómo arman el transcript, si mandan la solución esperada en `expectedSolution`, quién genera el evento del IDE y qué muestran cuando el tutor no está disponible.

**Dos cosas a confirmar con la plataforma:** la ruta del pedido del token y si el Gateway agrega la identidad delegada con un token de servicio.
