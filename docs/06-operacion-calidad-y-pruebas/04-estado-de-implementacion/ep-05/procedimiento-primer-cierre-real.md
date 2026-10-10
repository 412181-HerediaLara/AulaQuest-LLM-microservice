# Procedimiento del primer cierre real de intento (US #4463, tarea #4467)

**Estado: bloqueado.** Este documento es el procedimiento, no un resultado. No se ejecutó ningún cierre real.
Tema 05 todavía no puede publicar con el flujo ampliado (sin fecha de prueba conjunta, 2026-10-10) y `llm-service`
todavía no publica `SCORE_NOT_EVALUATED` ni lee `outcome`. Referencia: `develop` en `0382908d`.

## Prerrequisitos

1. Tema 05 puede publicar un `ATTEMPT_CLOSED` real en `llm.events` (con cuentas y contenido de prueba).
2. `llm.kafka.enabled=true` en `llm-service`.
3. Evaluador real o el bot (`fake`) configurado, según lo que se quiera comprobar.
4. Tema 05 informa por escrito: `attemptId`, `eventId`, `X-Request-Id` y `traceparent` del cierre.

## Pasos y qué comparar

1. **Entró el evento.** El `eventId` no figura en `llm.event_dead_letter`; si figura, leer el motivo. El `eventId`
   quedó reservado (`KafkaConsumedEventsRepository`).
2. **Salió el resultado.** En `llm.events` hay un `SCORE_CALCULATED` (o `SCORE_DEFERRED`) con key `attemptId`,
   `producer` `tema-07-llm-service` y los headers `eventId`, `eventType`, `traceparent`, `X-Request-Id`.
3. **Correlación.** Mismo `X-Request-Id` y mismo trace-id (los 32 hex del `traceparent`) entre el cierre y el
   resultado. El `traceparent` del resultado es hijo: conserva el trace-id y trae un parent-id nuevo (así lo
   verifica el script, caso 1).
4. **Duplicados.** Reenviar el mismo `eventId` no genera una segunda nota. Reenviar con otro `eventId` y el mismo
   `attemptId` tampoco.
5. **Registro.** Dejar por escrito el resultado, separando **contrato acordado** de **integración comprobada**
   y de **pruebas con fixtures** (así lo pidió Tema 05).

## Qué cubre hoy `scripts/probar-bot-evaluador.sh` y qué le falta

Cubre los pasos 1 a 4 publicando un `ATTEMPT_CLOSED` armado por el propio script. Le falta:

- **No es un cierre real:** el evento lo fabrica el script, no Tema 05; no prueba su productor, headers ni key.
- **No prueba `SCORE_DEFERRED`** ni el agotamiento de reintentos.
- **No cubre** `challengeId`, `outcome` ni `SCORE_NOT_EVALUATED`, que todavía no existen en `llm-service`.
- **No cubre** el cierre sin evento ni los eventos fuera de orden (prueba mínima que pidió Tema 05).

## Casos de la prueba conjunta (los de Tema 05, 2026-10-10)

Chat utilizable con `rubricKind` y `justifications`; aviso real y fallas de servicio sin penalizar; chat vacío y
solo `unavailable` con resultado sin nota; cierre duplicado y recuperación; diferido, recuperación y agotamiento;
duplicados y eventos fuera de orden. Los tres que dependen de `outcome` o `SCORE_NOT_EVALUATED` no se pueden
ejecutar hasta que `llm-service` los implemente.
