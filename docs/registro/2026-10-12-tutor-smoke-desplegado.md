# Tutor — smoke test para el servicio ya desplegado

Fecha: 2026-10-12. Épica «G03 — Tutor», US #4370 «Pasar el tutor al modelo real».
Estado: en feature. **No se ejecutó contra un servicio real.**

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
- **No verificado:** ninguna corrida contra un servicio en ejecución, ni en local ni en el
  servidor. Los códigos esperados se tomaron del contrato y de `probar-bot-tutor.sh`.

## Pendiente

| Qué | De quién depende |
|---|---|
| Primera corrida en el servidor y ajuste de lo que falle por el script y no por el tutor | Quien opere el servidor |
| Credencial del proveedor y modelos asignados a `tutor` y `moderator` (tareas #4399 y #4402) | Quien opere el servidor |
