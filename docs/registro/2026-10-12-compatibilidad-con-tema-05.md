# Revisión de compatibilidad con Tema 05: tutor y evaluador

Fecha: 2026-10-12. Épicas «G03 — Tutor» y «G03 — Evaluador».
Estado: revisión hecha leyendo el código de los dos lados. **Nada de esto se ejecutó**: no hubo
prueba en el servidor ni contra el servicio real de Tema 05.

Qué se leyó, sin modificarlo:

- Repositorio de Tema 05, rama `develop`. La primera lectura fue en `0cd6ed86` (2026-10-11) y se
  repitió en `7097874c` (2026-10-12), después de que pasaran sus eventos a `snake_case`.
- Su rama del cambio de metadatos del tutor, en `1c4d3355`, todavía sin integrar. Entró a su
  `develop` el 2026-10-12 (`9599b8a9`), y se volvió a leer ahí el 2026-10-13.
- `llm-service`, rama `develop`. La revisión se hizo sobre `35333b7a` más la rama del cambio de
  metadatos del tutor, que en ese momento no estaba integrada. Ese cambio entró a `develop` el
  2026-10-12 (`59e6364b`, contrato 3.9.0): `origin`, `incident_reason` y el valor
  `codigo_reemplazado` ya son parte del contrato vigente, y este registro los describe así. La
  parte del evaluador se volvió a leer sobre `98a4b8b7`, con el AsyncAPI 9.0.0.

## Conclusión

El formato es compatible en el tutor y en el evaluador. Lo que impide probar en el servidor es
configuración e infraestructura, no código de `llm-service`. Se detectaron dos riesgos para
acordar con Tema 05; el de la lista cerrada de motivos quedó resuelto el 2026-10-13.

## Tutor (HTTP)

| Punto | Tema 05 | `llm-service` | Coincide |
|---|---|---|---|
| Campos del pedido | `attempt_id`, `challenge_id`, `course_cohort_id`, `learner_id`, `message`, `risk_level`, `conversacion_id`, `expected_solution` | Los mismos, en `snake_case` | Sí |
| Respuesta, cliente actual | Lee `message`, `state` y `conversacion_id` e ignora campos desconocidos | — | Sí |
| Respuesta, cliente nuevo | Espera `origin` e `incident_reason` | Los mismos nombres (contrato 3.9.0) | Sí |
| Valores de `origin` | Cuatro | Los mismos cuatro | Sí |
| Valores de `incident_reason` | Nueve, incluido `codigo_reemplazado` | Los mismos nueve | Sí |
| Largo del motivo | Columna de 32 caracteres | El más largo tiene 20 (`intent_asks_solution`) | Sí |
| `409` | Lo trata como resultado incierto | «El original sigue en curso» | Sí |
| `429` | Lee `Retry-After` si viene | Solo la cuota diaria lo trae | Sí |
| Identidad | Se presenta como `practical-challenge-service`, audiencia `llm-service`, scope `llm.tutor.interact` | Valor por defecto `practice-service` | **Requiere configuración** |

### Riesgo resuelto: lista cerrada de motivos

En la primera lectura, el cliente nuevo de Tema 05 validaba `origin` e `incident_reason` contra
listas cerradas y rechazaba la respuesta entera si llegaba un valor que no conocía. El contrato
de `llm-service` dice que `incident_reason` puede sumar valores y que uno desconocido debe
tratarse como una intervención sin clasificar. Tema 07 les pidió que toleraran ese caso.

Releído en su `develop` (`9599b8a9`) el 2026-10-13: un `incident_reason` que no conocen lo
guardan como `unclassified` y la respuesta del tutor sigue. `origin` continúa siendo una lista
cerrada de los cuatro valores acordados: un valor distinto lo tratan como error de contrato.

Queda vigente: **no agregar un valor de `origin` sin coordinarlo antes con Tema 05**. Un motivo
nuevo ya no rompe su cliente, pero conviene avisarles para que lo clasifiquen.

## Evaluador (Kafka)

| Punto | Coincide |
|---|---|
| Sobre del evento: `event_id`, `event_type`, `event_version` en 1, `timestamp`, `producer` | Sí. Su `producer` es `tema-05-practice-service`, que pasa la validación |
| Cabeceras `traceparent` y `X-Request-Id` | Sí: su publicador las envía y `llm-service` las exige |
| `ATTEMPT_CLOSED`: `attempt_id`, `course_cohort_id`, `learner_id` y `transcript` con `role` y `content` | Sí. `challenge_id` es opcional para `llm-service` |
| Eventos que consumen: `SCORE_CALCULATED`, `SCORE_DEFERRED`, `SCORE_DEFERRED_RETRY_EXHAUSTED`, `SCORE_NOT_EVALUATED` | Sí, los cuatro existen |
| `SCORE_CALCULATED`: `score`, `dimensions`, `evaluator` con `provider` y `model`, `rubric_version_id`, `rubric_kind`, `justifications` de 1 a 280 caracteres | Sí, **con la rúbrica institucional** |
| `SCORE_DEFERRED` con `reason` y `retry_from`; `SCORE_DEFERRED_RETRY_EXHAUSTED` con `attempt_count` y `occurred_at` | Sí |
| Motivos de diferido y de no evaluado | Sí |

Los eventos van en `snake_case` en los dos lados. **El formato cambió durante esta revisión, y
conviene dejarlo escrito porque la conclusión dependió del momento:**

| Momento | `llm-service` | Tema 05 | ¿Compatibles? |
|---|---|---|---|
| Primera lectura (2026-10-11) | camelCase, AsyncAPI 8 | camelCase (`0cd6ed86`) | Sí |
| `llm-service` en `98a4b8b7` contra Tema 05 en `0cd6ed86` | `snake_case`, AsyncAPI 9.0.0 | camelCase | **No**, en ninguna de las dos direcciones |
| Las dos ramas `develop` al 2026-10-12 | `snake_case`, AsyncAPI 9.0.0 | `snake_case` (`7097874c`) | Sí |

El listener de `llm-service` lee solo los nombres en `snake_case`: no acepta los dos formatos. El
consumidor de Tema 05 tampoco. **Las dos partes tienen que desplegarse con la misma versión del
formato**: una instancia anterior de cualquiera de los dos rechaza los eventos de la otra. Es un
requisito de despliegue, no de código.

Los nombres de los headers del mensaje (`eventId`, `eventType`, `traceparent`, `X-Request-Id`) no
cambiaron.

### Riesgo: rúbrica modular

Su consumidor rechaza una nota cuyo `rubric_kind` no sea `DEFAULT_INSTITUTIONAL`, y exige que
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

- Ninguna ejecución de punta a punta contra Tema 05 ni en el servidor. Lo único ejecutado fue el
  tutor en local con el bot de prueba, sobre `59e6364b`: una respuesta normal trae `origin: model`
  y un intento de manipulación trae `guardrail_input` con `incident_reason: jailbreak`.
- Que las claves de `justifications` salgan siempre en minúscula: se dedujo de una prueba unitaria
  de `llm-service` que lo comprueba, no de seguir todo el recorrido del código.
- Los scopes que Tema 05 tiene asignados en la plataforma para leer y apelar notas.
- El estado real del tópico en el broker.
- La propagación de `Retry-After` por el API Gateway.
