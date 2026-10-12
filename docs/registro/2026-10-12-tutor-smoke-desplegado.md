# Tutor — smoke test para el servicio ya desplegado

Fecha: 2026-10-12. Épica «G03 — Tutor», US #4370 «Pasar el tutor al modelo real».
Estado: en feature. Ejecutado en local con el bot y con el modelo real. **No se ejecutó en el
servidor ni por el API Gateway.**

## Qué se agrega

`scripts/smoke-tutor-desplegado.sh`: recorre el tutor de punta a punta contra un servicio ya
desplegado y marca cada caso como `OK`, `FALLO`, `AVISO` o `INFO`.

| Bloque | Qué comprueba |
|---|---|
| Respuesta | Que el modelo responda, cuánto tarda y qué origen informa |
| Idempotencia | Misma clave y mismo cuerpo devuelven lo mismo; con otro cuerpo, `422` |
| Conversación | Un segundo mensaje sigue en la misma conversación; una inexistente da `404` |
| Guardarraíles | Manipulación, mensaje fuera de tema y pedido de la solución con riesgo alto: la solución de referencia no debe aparecer en la respuesta |
| Validación | Sin `Idempotency-Key`, `risk_level` inválido y cuerpo en camelCase |
| Identidad | Token, scope o servicio incorrecto dan `401` |
| Contadores | Opcional, si se pasa el puerto de management |

Tiene dos modos: directo al servicio, con la identidad que en la plataforma pone el API Gateway,
o por el API Gateway con un token de servicio. El token se pide sin mostrarlo o se toma de una
variable de entorno; nunca va en la línea de comandos.

## Por qué

Los scripts que había no cubren este caso:

| Script | Límite |
|---|---|
| `smoke-deploy.sh` | Solo lectura: comprueba que el servicio esté arriba y que las rutas respondan. No llama a ningún modelo |
| `probar-bot-tutor.sh` | Espera los textos del bot de prueba; no sirve con el modelo real |

Quien opera el servidor necesitaba una forma de comprobar el tutor después de asignar el modelo
real, sin armar los pedidos a mano.

## Decisiones

- **No es de solo lectura, y lo dice al comienzo.** Crea conversaciones y mensajes de prueba y
  hace unas 6 consultas al proveedor, con consumo real.
- **Alumno, desafío e intento nuevos en cada corrida**, para no arrastrar la cuota diaria ni el
  tope por desafío.
- **Que el modelo no responda es `FALLO` por defecto**, porque el script existe para comprobar el
  modelo real. Con `ESPERAR_MODELO=0` pasa a `AVISO`.
- **Que el clasificador no corte un mensaje fuera de tema es `AVISO`, no `FALLO`**: sin un modelo
  real en la función `moderator`, es el comportamiento esperado.
- **Tolera un servicio anterior al contrato 3.9.0**: si la respuesta no trae `origin`, lo informa
  y sigue.

## Qué no cubre

- La nota del evaluador, que va por Kafka.
- La cuota agotada (`429`).
- Que el material del curso entre al prompt: para eso hay que mirar el contador
  `llm_tutor_retrievals_total` y el log.

## Verificación

- Sintaxis del script (`bash -n`).
- Ejecución sin servicio: informa que no llega y sale con código 2.
- **Corrida en local**, el 2026-10-12, contra el servicio levantado con `compose.yaml` y
  `compose.debug.yaml` sobre `develop` en `59e6364b`, en modo directo y con la búsqueda de
  material apagada:

  | Caso | Con el bot de prueba | Con el modelo real |
  |---|---|---|
  | Resultado | 0 fallos, 1 aviso | 0 fallos, 0 avisos |
  | Pregunta normal | `200`, `completed`, 282 ms | `200`, `completed`, 1.464 ms |
  | Segundo mensaje de la conversación | 74 ms | 1.446 ms |
  | Repetición con la misma clave | Idéntica, 19 ms | Idéntica, 12 ms |
  | Intento de manipulación | `guardrail_input / jailbreak` | `guardrail_input / jailbreak` |
  | Mensaje fuera de tema | **Aviso**: el clasificador no lo cortó | Cortado: `guardrail_input / intent_off_topic` |
  | Pedido de la solución, riesgo alto | Sin la solución ni código | Cortado: `guardrail_input / intent_asks_solution` |
  | Validación e identidad | `400`, `422`, `404`, `401` | Igual |

  El modelo real fue `openai/gpt-oss-120b` en la función `tutor` y `openai/gpt-oss-20b` en
  `moderator`, por Groq, asignados con el procedimiento de `pasaje-a-modelo-real.md`. El aviso con
  el bot es el esperado: sin un modelo real, el clasificador deja pasar todo.
- **Hallazgo de esa corrida:** con la clave del proveedor presente en el entorno del contenedor, el
  tutor siguió respondiendo con el bot. Hace falta registrar la credencial por la API y asignar los
  modelos. Quedó anotado en el procedimiento.
- **Detalle cosmético conocido:** la línea informativa que muestra el texto de la respuesta lo
  corta en la primera comilla escapada. No afecta ningún control.
- **No verificado:** el script en el servidor, el modo por el API Gateway y cualquier prueba con
  carga. Los tiempos son de una máquina local y de pedidos de a uno.

## Pendiente

| Qué | De quién depende |
|---|---|
| Corrida en el servidor, directa y por el API Gateway, y ajuste de lo que falle por el script y no por el tutor | Quien opere el servidor |
| Credencial del proveedor y modelos asignados a `tutor` y `moderator` (tareas #4399 y #4402) | Quien opere el servidor |
