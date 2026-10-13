# Tutor — origen y motivo en la respuesta de la interacción

Fecha: 2026-10-12. Épica «G03 — Tutor». Pedido de Tema 05 para su US #6405 (tarea #6408).
Estado: en feature, gate aprobado. Cambio de contrato aditivo: OpenAPI 3.8.0 → 3.9.0.

## Qué cambia

La respuesta de `POST /api/llm/tutor/interactions` suma dos campos opcionales:

- `origin`: `model`, `guardrail_input`, `guardrail_output` o `unavailable`.
- `incident_reason`: el motivo, cuando hubo una intervención o una caída.

Son los valores que ya se guardaban con cada mensaje (`origen` y `motivo_incidente`); antes no
se devolvían. No hay migración: `motivo_incidente` es texto libre y `origen` conserva sus
cuatro valores.

| Situación | `origin` | `incident_reason` |
|---|---|---|
| Respuesta del modelo sin intervención | `model` | ausente |
| Se ocultó solo el código y quedó la explicación | `model` | `codigo_oculto` |
| Mensaje cortado por la Capa 1 | `guardrail_input` | `jailbreak` |
| Mensaje cortado por la Capa 4 | `guardrail_input` | `intent_asks_solution`, `intent_manipulation`, `intent_off_topic` o `intent_offensive` |
| Respuesta reemplazada por tener forma de código | `guardrail_output` | `codigo_reemplazado` |
| Respuesta reemplazada por coincidir con la solución de referencia | `guardrail_output` | `fuga_solucion` |
| El modelo no pudo responder | `unavailable` | `provider_unavailable` |

Además se separa un motivo. El reemplazo de la respuesta por tener forma de código se guardaba
como `fuga_solucion`, igual que la coincidencia con la solución de referencia. Ahora se guarda
como `codigo_reemplazado`.

## Decisiones

| Decisión | Motivo |
|---|---|
| Devolver los datos en la respuesta y no por la lectura docente de mensajes | Esa lectura exige rol docente en `X-User-Roles`, que el API Gateway borra en llamadas con token de servicio: no es alcanzable por Tema 05 |
| Campos opcionales, en `snake_case` | Compatibilidad hacia atrás; Tema 05 verificó que su cliente anterior ignora campos desconocidos |
| `origin` con lista cerrada, `incident_reason` sin ella | `origin` tiene cuatro valores que la base ya restringe; los motivos pueden crecer sin romper el contrato |
| `state` no cambia | Una intervención sigue siendo `completed`, como hasta ahora |
| No reclasificar mensajes anteriores | No hay forma de saber cuál de los dos casos fue un `fuga_solucion` viejo |
| Sin cambios en el API Gateway | No hacen falta |

## Efectos a tener en cuenta

- Una `Idempotency-Key` completada antes del despliegue se repite sin los campos.
- Quien cuente `fuga_solucion` en `messages` verá menos casos desde el despliegue: los
  reemplazos por forma de código pasan a `codigo_reemplazado`. La métrica
  `llm.tutor.guardrails` no cambia: ya distinguía `solution` de `code`.
- Ninguna prueba existente comprobaba `fuga_solucion` para el reemplazo por forma de código, así
  que no hubo que modificar pruebas anteriores.

- En un despliegue por partes, una instancia anterior puede repetir una respuesta guardada por una
  nueva, que ya trae el origen. El tutor usa el lector JSON de la aplicación, que ignora
  propiedades desconocidas: la instancia anterior devuelve la respuesta sin los campos y no falla.
  Es lectura de la configuración; no se ejecutó un despliegue por partes.

## Pendiente con otros equipos y con el equipo

| Qué | De quién depende |
|---|---|
| Orden de despliegue: Tema 05 primero, para que su persistencia nueva ya esté cuando lleguen los campos | Acordado con Tema 05; falta coordinar la fecha |
| Prueba conjunta por el API Gateway con su cliente nuevo | Tema 05 y quien opere el servidor |
| Qué hace el cliente de Tema 05 con un valor que no conoce. `origin` tiene lista cerrada en el contrato y su cliente nuevo valida `origin` e `incident_reason` contra listas cerradas: si se suma un origen o un motivo sin coordinarlo, rechaza la respuesta entera. Hasta acordarlo, no agregar valores sin avisarles antes | Tema 05 |
| Actualizar la guía y el anexo para Tema 05 (`docs/contracts/equipos/`), que todavía describen la respuesta sin estos campos | Decisión del equipo: esos documentos no se tocaron en este cambio |

## Verificación

`TutorResponseSourceTest`, 13 pruebas: una por cada fila de la tabla (las cuatro intenciones
por separado), que lo devuelto coincide con lo guardado en el mensaje, la repetición con la
misma clave, la repetición de una respuesta guardada sin los campos y el formato en `snake_case`.
