# Mensaje para Tema 05 — integración con `llm-service` (2026-09-28)

> Texto listo para mandar al equipo de Tema 05 (Desafíos Prácticos). Todo lo que necesitan está en el Skill Hub
> (skill `building-the-practice-service-tutor-client-and-score-consumer` v8 con la guía v4 adjunta, y los contratos
> `llm-service-http-contract` v8 y `llm-service-kafka-contract` v13); si difieren, manda la guía
> [`llm-service-contrato-para-desafios-practicos.md`](llm-service-contrato-para-desafios-practicos.md). Estado de las
> entradas: [`../skillhub/README.md`](../skillhub/README.md). Lo que sigue abierto de nuestro lado:
> [`pendientes-integracion-tema05.md`](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-05/pendientes-integracion-tema05.md).
>
> El análisis de su código es sobre `develop` en `75ab96a`. Si ya aplicaron parte de la configuración, sacar esos
> puntos antes de mandarlo.

---

**Asunto:** llm-service listo para conectar: tutor + eventos (pasos concretos)

Hola equipo de Tema 05:

llm-service ya está funcionando en la plataforma. Probamos su integración de punta a punta con su propio código (develop, `75ab96a`) contra nuestro servicio. Funciona sin cambios en su código: tutor, cierre del intento, outbox, evaluación y su consumidor de puntajes. De su lado solo falta configuración.

**Estado actual (verificado el 28/09)**

- llm-service está registrado en Eureka (`llm-service:8084`, UP).
- `llm.events` y `llm.events.DLT` ya existen en el broker compartido, con 3 particiones cada uno. Escuchamos `llm.events` con el grupo `tema-07-llm-service-group`.
- Una prueba en el broker real devolvió `SCORE_CALCULATED` en unos 4 segundos, con el mismo `X-Request-Id` y el mismo trace-id.
- Respondemos con el bot de prueba (fase 1 de la guía). El tutor contesta con una pregunta de plantilla (`fake-socratic-v1`) y el evaluador da notas arbitrarias entre 55 y 95 (`fake-evaluator-v1`). La forma de las respuestas y de los eventos es la real: cuando pasemos al modelo real, ustedes no cambian nada.
- Aceptamos su identidad de plataforma (`practical-challenge-service`) y ya no exigimos `X-Delegated-User`. Al alumno lo tomamos del `learner_id` del body, porque con un token de servicio el Gateway no manda ese header.

**Lo que necesitamos de ustedes (solo configuración)**

1. Confírmennos su `clientId` en users-service. Si no es `practical-challenge-service`, avísennos y lo ajustamos.
2. Agreguen `llm.tutor.interact` a los `needs` de su `tpi-integration.yml`. Sin ese scope, users-service no les emite el token del tutor.
3. En su compose de despliegue (`.tpi/platform/docker-compose.yml`):
   - `TUTOR_CLIENT=http`. Hoy no se pasa, así que en la plataforma usan el tutor falso.
   - `LLM_KAFKA_ENABLED=true`.
   - `KAFKA_BOOTSTRAP=tpi-plataforma.tail767776.ts.net:9092`. Hoy su compose inyecta `KAFKA_SERVERS`, pero la app lee `KAFKA_BOOTSTRAP`, y en la mesh `event-bus:29092` no resuelve.

**Sus dos pedidos**

Estamos evaluando los dos: mandar `conversation_id` en vez del transcript en el `ATTEMPT_CLOSED`, y mandar el contexto del desafío solo en el primer mensaje. Cambian el contrato, así que les avisamos antes de cualquier cambio. Mientras tanto, sigan con el contrato actual.

**A tener en cuenta**

- El Gateway corta cualquier llamada a los 3 segundos. Con el bot no los afecta, porque responde al instante, y nuestro lado ya está ajustado para el modelo real: el tutor espera como máximo 2,5 segundos, sin reintentos, y si no llega responde `state: "unavailable"`. Si igual les llega un 503, trátenlo como "tutor no disponible", que es lo que su código ya hace.
- Todavía no probamos la llamada por el Gateway con un token real: la primera llamada de ustedes es esa prueba. Avísennos cuando la hagan y la miramos juntos.

**Recomendado (no bloquea la integración)**

4. Reevaluar después de un `SCORE_DEFERRED`: ya no hace falta, desde la US #369 reintentamos solos. Reenviar el `ATTEMPT_CLOSED` con un `event_id` nuevo sigue aceptado.
5. Filas del outbox en `FAILED`: después de 10 fallos (unos 20 minutos) nada las vuelve a intentar.
6. Scores inválidos: hoy se confirman y se descartan con un WARN. Deberían ir a `llm.events.DLT`.
7. Transacción larga en el tutor: `TutorMessageService.sendMessage` hace la llamada HTTP con la fila del intento bloqueada.
8. Reenvío a Tema 03: su stub está bien por ahora. El contrato del motor de desafíos (`challenge-engine-kafka-events`) todavía no define cómo recibe el puntaje de IA.

**Detalles menores**

- `risk_level` es uno solo para todo el servicio (`medium`). La guía pide fijarlo según el tipo de desafío.
- `expected_solution` no se manda. Es opcional, pero sin él el guardarraíl no puede detectar que el tutor filtre la solución.
- Los intentos anteriores a la migración V10 tienen `course_cohort_id` vacío o un `learner_id` que no es UUID: los rechazamos a nuestra tabla de dead-letter.
- Su `.skill-hub/` tiene copias viejas. Bajen del Skill Hub `building-the-practice-service-tutor-client-and-score-consumer` v8 (trae la guía v4), `llm-service-http-contract` v8 y `llm-service-kafka-contract` v13.
- En `llm.events` hay mensajes de prueba nuestros. Casi todos tienen el producer `tema-07-llm-smoke-test`, pero hay dos `ATTEMPT_CLOSED` del 28/09 con el producer `tema-05-practice-service` (intentos `52794fa2-0c98-49fb-8d40-a1eee2377083` y `eb4e9c64-44cb-4ec9-963c-97ee2d4fbb96`): son nuestros, no de ustedes. Su consumidor descarta los scores correspondientes porque los intentos no existen.

**Si prueban y algo falla**, miren el código HTTP en el log "LLM tutor call failed":

- 401: identidad (punto 1).
- 403: servicio o scope (punto 2).
- 404: el Gateway no tiene la ruta hacia nosotros.
- 503: timeout del Gateway o servicio caído.
- Cualquier otro: avísennos.

Cuando publiquen su primer `ATTEMPT_CLOSED` en `llm.events`, lo vemos llegar y les confirmamos el `SCORE_*`.

¡Gracias!
Equipo llm-service (Tema 07)
