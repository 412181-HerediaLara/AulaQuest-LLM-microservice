# Revisión de compatibilidad con Tema 05: tutor y evaluador

Fecha: 2026-10-12. Épicas «G03 — Tutor» y «G03 — Evaluador».
Estado: revisión hecha leyendo el código de los dos lados. **Nada de esto se ejecutó**: no hubo
prueba en el servidor ni contra el servicio real de Tema 05.

Qué se leyó, sin modificarlo:

- Repositorio de Tema 05, rama `develop` en `0cd6ed86` (2026-10-11).
- Su rama del cambio de metadatos del tutor, en `1c4d3355`, todavía sin integrar.
- `llm-service`, rama `develop` en `35333b7a`, y la rama del cambio de metadatos del tutor
  (`feature/tutor-metadatos-origen-incidente`, contrato 3.9.0), **todavía sin integrar**. Los campos
  `origin` e `incident_reason` y el valor `codigo_reemplazado` existen solo en esa rama: en
  `develop` el contrato es el 3.8.0 y la respuesta no los trae. Las filas que dependen de ella
  están marcadas.

## Conclusión

El formato es compatible en el tutor y en el evaluador. Lo que impide probar en el servidor es
configuración e infraestructura, no código de `llm-service`. Hay dos riesgos que conviene
acordar con Tema 05.

## Tutor (HTTP)

| Punto | Tema 05 | `llm-service` | Coincide |
|---|---|---|---|
| Campos del pedido | `attempt_id`, `challenge_id`, `course_cohort_id`, `learner_id`, `message`, `risk_level`, `conversacion_id`, `expected_solution` | Los mismos, en `snake_case` | Sí |
| Respuesta, cliente actual | Lee `message`, `state` y `conversacion_id` e ignora campos desconocidos | — | Sí |
| Respuesta, cliente nuevo | Espera `origin` e `incident_reason` | Los mismos nombres, según la rama sin integrar (contrato 3.9.0) | Sí, cuando se integre |
| Valores de `origin` | Cuatro | Los mismos cuatro, según la rama sin integrar. Son también los que `develop` ya guarda por mensaje | Sí, cuando se integre |
| Valores de `incident_reason` | Nueve, incluido `codigo_reemplazado` | Los mismos nueve, según la rama sin integrar. En `develop` se guardan ocho: `codigo_reemplazado` todavía no existe | Sí, cuando se integre |
| Largo del motivo | Columna de 32 caracteres | El más largo tiene 20 (`intent_asks_solution`, que ya existe en `develop`) | Sí |
| `409` | Lo trata como resultado incierto | «El original sigue en curso» | Sí |
| `429` | Lee `Retry-After` si viene | Solo la cuota diaria lo trae | Sí |
| Identidad | Se presenta como `practical-challenge-service`, audiencia `llm-service`, scope `llm.tutor.interact` | Valor por defecto `practice-service` | **Requiere configuración** |

### Riesgo: lista cerrada de motivos

El cliente nuevo de Tema 05 valida `origin` e `incident_reason` contra listas cerradas y rechaza
la respuesta entera si llega un valor que no conoce. El contrato de `llm-service` dice que
`incident_reason` puede sumar valores y que uno desconocido debe tratarse como una intervención
sin clasificar.

Con el cambio de metadatos integrado, los nueve valores coinciden y funciona. Si `llm-service` suma un motivo sin coordinarlo, el
tutor deja de funcionar para Tema 05.

Posición de Tema 07: pedirles que toleren el valor desconocido. Mientras no lo confirmen, **no
agregar un motivo nuevo sin avisarles antes**.

## Evaluador (Kafka)

| Punto | Coincide |
|---|---|
| Sobre del evento: `eventId`, `eventType`, `eventVersion` en 1, `timestamp`, `producer` | Sí. Su `producer` es `tema-05-practice-service`, que pasa la validación |
| Cabeceras `traceparent` y `X-Request-Id` | Sí: su publicador las envía y `llm-service` las exige |
| `ATTEMPT_CLOSED`: `attemptId`, `courseCohortId`, `learnerId` y `transcript` con `role` y `content` | Sí. `challengeId` es opcional para `llm-service` |
| Eventos que consumen: `SCORE_CALCULATED`, `SCORE_DEFERRED`, `SCORE_DEFERRED_RETRY_EXHAUSTED`, `SCORE_NOT_EVALUATED` | Sí, los cuatro existen |
| `SCORE_CALCULATED`: `score`, `dimensions`, `evaluator` con `provider` y `model`, `rubricVersionId`, `rubricKind`, `justifications` de 1 a 280 caracteres | Sí, **con la rúbrica institucional** |
| Motivos de diferido y de no evaluado | Sí |

Los eventos usan camelCase en los dos lados: es el contrato de eventos vigente y no se cambió.

### Riesgo: rúbrica modular

Su consumidor rechaza una nota cuyo `rubricKind` no sea `DEFAULT_INSTITUTIONAL`, y exige que
`dimensions` tenga exactamente `autonomy`, `clarity`, `progression`, `compliance` y `efficiency`.
`llm-service` puede emitir `MODULAR_CUSTOM` con otras dimensiones cuando un curso usa una rúbrica
modular.

Con la rúbrica institucional funciona. Con una modular, la nota se descarta del lado de Tema 05
y el alumno no la ve.

Posición de Tema 07: para la prueba en el servidor, usar un curso con la rúbrica por defecto.
Antes de habilitar rúbricas modulares en un curso que use Tema 05 hay que acordarlo con ellos.

### Riesgo: intentos sin respuesta útil del tutor

Con su opción `LLM_NOT_EVALUATED_READY` apagada, que es el valor por defecto, Tema 05 retiene y
no publica los intentos cerrados que no tienen ninguna respuesta útil del tutor. Esos intentos
no llegan a `llm-service`, que por lo tanto no emite ni una nota ni `SCORE_NOT_EVALUATED`.

Es una decisión de Tema 05, que la condiciona a una verificación conjunta. Falta acordarla.

## Qué hace falta para probar en el servidor

| Qué | De quién depende |
|---|---|
| `LLM_TUTOR_TRUSTEDSERVICE=practical-challenge-service` | Quien opere el servidor de `llm-service` |
| `LLM_EVALUATION_READ_TRUSTED_SERVICE` y `LLM_EVALUATION_APPEAL_TRUSTED_SERVICE` con el mismo valor: sin ellas el alumno no puede leer ni apelar su nota a través de Tema 05 | Quien opere el servidor de `llm-service` |
| Credencial del proveedor y modelos reales asignados (tareas #4399 y #4402) | Quien opere el servidor de `llm-service` |
| Mantener apagada `LLM_EVALUATIONS_CALIBRATION_GATE_ENABLED`: encendida, los intentos quedan en la cola de calibración sin nota, porque el worker todavía no los completa (tarea #7804) | Quien opere el servidor de `llm-service` |
| Tópico `llm.events` disponible en el broker compartido. El archivo de configuración de Tema 05 dice que todavía no está aprovisionado; la guía de contrato de `llm-service` dice que ya existe. Hay que verificarlo en el broker | Plataforma |
| `LLM_KAFKA_ENABLED=true` y `TUTOR_CLIENT=http` en Tema 05; sus valores por defecto son apagado y cliente simulado | Tema 05 |
| Un curso con la rúbrica institucional para la prueba | Quien pruebe |

## Qué no se verificó

- Ninguna ejecución de punta a punta.
- Que las claves de `justifications` salgan siempre en minúscula: se dedujo de una prueba unitaria
  de `llm-service` que lo comprueba, no de seguir todo el recorrido del código.
- Los scopes que Tema 05 tiene asignados en la plataforma para leer y apelar notas.
- El estado real del tópico en el broker.
- La propagación de `Retry-After` por el API Gateway.
