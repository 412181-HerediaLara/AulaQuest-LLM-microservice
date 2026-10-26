# Tutor — respuestas sin IA cuando el modelo no está disponible

Fecha: 2026-10-15. Épica «G03 — Tutor», US #9097 (tareas #9098 a #9104).
Estado: **integrado en `develop` por el PR #209**. El interruptor
`llm.tutor.rules-fallback.enabled` está apagado por defecto. El valor `rules` quedó en OpenAPI
**3.20.0** y en la guía para Tema 05 v7. La integración no confirma su activación en el servidor.
Tema 05 integró el valor `rules` en su cliente (su PR 219, 2026-10-18); falta que lo despliegue.
Tema 07 decidió mantener el interruptor **apagado** en el servidor (ver «Activación»).

## Decisión

Cuando el modelo del tutor no puede responder, el tutor va a responder con una **pregunta guía
elegida por reglas, sin IA**, en lugar del aviso «el tutor no está disponible». Esas respuestas
llevan un valor nuevo en `origin`: **`rules`**.

Regla anterior: ante una falla del modelo (timeout, proveedor caído, respuesta inválida, error
del proveedor, presupuesto agotado o función sin modelo), el tutor responde `200` con
`state: unavailable`, un texto fijo y `origin: unavailable`.

Motivo: el alumno se queda sin ayuda justo cuando la necesita. Una pregunta elegida de un catálogo
no tiene costo de proveedor y no puede filtrar la solución, porque no genera texto.

## Cómo funciona

El motor no interpreta el mensaje: aplica reglas fijas y elige una pregunta de un catálogo
genérico que escribe el equipo una vez. **El docente no escribe pistas.**

Cascada, de lo más preciso a lo más general:

1. **Concepto en el mensaje.** Palabras de un concepto conocido (recursión, bucles, condiciones,
   arreglos e índices, cadenas, colecciones, `null`, métodos, retorno, tipos, excepciones, clases).
2. **Concepto en la solución de referencia.** Por ejemplo, un método que se llama a sí mismo es
   recursión. **En `risk_level: high` este paso no se aplica**, para no insinuar el enfoque.
3. **Guion socrático.** Si no se detecta nada: objetivo del programa, esperado contra real, dónde
   empieza a fallar, prueba a mano, próximo paso.

Cada concepto tiene cuatro niveles, de lo general a lo concreto. El nivel se deduce del historial
de la conversación, contando las respuestas anteriores con origen `rules` del mismo concepto.
No se agregó una columna para el nivel. Sí hizo falta **V156__tutor_message_origin_rules.sql**:
la columna `llm.messages.origen` ya existía, pero la restricción `chk_messages_origen`, creada en
V53, solo admitía `model`, `guardrail_input`, `guardrail_output` y `unavailable`. V156 amplía esa
lista para poder guardar `rules`, conservando los valores anteriores. Al agotar los niveles se
pasa al guion.

La respuesta pasa por los mismos pasos que hoy: guardarraíl de entrada antes, guardado, auditoría
e idempotencia. No pasa por el guardarraíl de salida, que revisa texto generado por un modelo:
las preguntas del catálogo son fijas, y una prueba comprueba que ninguna tiene forma de código.

Ejemplos:

| El alumno escribe | Responde |
|---|---|
| «Mi función recursiva nunca termina» | «¿En qué caso tu función ya conoce la respuesta sin volver a llamarse?» |
| (sigue con lo mismo) | «¿Ese caso se cumple alguna vez con los valores que reciben las llamadas?» |
| «No entiendo cómo recorrer el arreglo» | «¿Cuál es el primer índice de tu arreglo y cuál es el último?» |
| «No me sale el ejercicio» | «¿Qué tiene que hacer tu programa? Contámelo en una frase.» |

### Respuesta

```json
{
  "message": "¿En qué caso tu función ya conoce la respuesta sin volver a llamarse?",
  "state": "completed",
  "conversacion_id": "b1e2c3d4-0005-4a00-8000-000000000005",
  "origin": "rules",
  "incident_reason": "provider_unavailable"
}
```

- `state: completed`: el alumno recibió una ayuda válida.
- `origin: rules`: el texto lo eligió el motor, no el modelo.
- `incident_reason`: el motivo por el que no respondió el modelo.

### Interruptor

El motor queda detrás de una propiedad de configuración, **apagada por defecto**. Apagado, el
tutor se comporta exactamente como hoy. Encenderlo en el servidor requiere la confirmación escrita
de Tema 05 (ver «Activación»).

## Alcance de esta etapa

| Entra | Queda afuera |
|---|---|
| Motor de reglas, catálogo de conceptos y guion | Pistas según el resultado de la última ejecución |
| Detector de conceptos sin dependencias nuevas | Ver o analizar el código del alumno |
| Conexión al tutor como modo degradado | Modo «desafío sin IA» pedido por Tema 05 |
| Valor `rules` en el contrato (OpenAPI 3.20.0, aditivo) | Remitir al material del curso por búsqueda de texto |
| Interruptor, métricas, pruebas y documentación | Pistas aprendidas de intentos de otros alumnos |

La etapa incluye V156 para admitir el origen `rules` en la restricción de mensajes. No agrega
dependencias nuevas.

## Opciones evaluadas

| Opción | Resultado |
|---|---|
| Guion socrático por etapas | **Elegida**, como red final de la cascada |
| Banco de preguntas por concepto | **Elegida** |
| Pistas según la última ejecución, en `llm-service` | Aceptada para una etapa siguiente. Necesita un campo nuevo que mande Tema 05 |
| Lo mismo, implementado en Tema 05 sobre su feedback de corrección | Descartada como camino principal: la ayuda quedaría fuera del chat y de la conversación que lee el evaluador. Se mantiene como alternativa si Tema 05 no puede mandar el campo |
| Remitir al material del curso | Postergada: necesita una migración y que la ingesta del RAG esté estable |
| Pistas aprendidas de otros alumnos | Descartada para este proyecto: necesita un volumen de intentos que no existe |
| Escalera de pistas escrita por el docente | Descartada: el requisito es que el docente no escriba pistas |

## Acuerdo con Tema 05

Propuesta enviada y respuesta recibida el 2026-10-15. Estado de su respuesta: aceptada con
precisiones operativas.

| Punto | Respuesta de Tema 05 |
|---|---|
| Aceptar `origin: rules` | Sí. Lo suman a la lista cerrada de su cliente cuando se publique el OpenAPI con el valor nuevo. Sin migración de su lado: su columna admite 32 caracteres |
| Mostrarle al alumno que la ayuda es automática | No en esta etapa. `origin` e `incident_reason` se muestran solo al docente, como se acordó en su tarea #6408 |
| `state: completed` en lugar de `unavailable` | Sin objeciones. Lo registran como `COMPLETED`, con el texto y los metadatos |
| Resultado de la última ejecución, a futuro | Les interesa. Piden definir con cuidado la privacidad: tipo de error y línea, nunca código del alumno ni datos de los casos |
| Orden de activación | De acuerdo con el de la sección «Activación» |

## Activación

1. El motor y OpenAPI 3.20.0 están integrados por el PR #209, con el interruptor apagado por
   defecto. El despliegue debe incluir V156 antes de guardar respuestas con origen `rules`.
2. Tema 05 suma `rules` a su cliente, lo despliega y lo confirma por escrito.
3. Recién entonces Tema 07 enciende el interruptor en el servidor.
4. Si algo falla, se apaga el interruptor y todo vuelve al comportamiento anterior, sin cambiar
   código.

Hasta el paso 2, encender el interruptor en el servidor rompe el cliente de Tema 05: su lista de
orígenes es cerrada y rechaza un valor desconocido.

### Estado al 2026-10-18

| Paso | Estado |
|---|---|
| 1 | Integrado en `develop`. Falta el despliegue en el servidor, con V156 |
| 2 | Tema 05 sumó `rules` a su lista cerrada de orígenes y lo probó (cliente, persistencia y flujo HTTP) en su PR 219, integrado en su `develop`. Falta que lo despliegue y lo confirme |
| 3 | **No se enciende por ahora.** Tema 07 decidió dejar el interruptor apagado aunque se cumpla el paso 2: el tutor sigue respondiendo con IA y, si el modelo falla, con el aviso de no disponible |

Que Tema 05 despliegue su cliente no obliga a encender el interruptor: solo hace posible
encenderlo sin romper su integración. El interruptor tampoco tiene relación con el modo «sin IA»
de un curso: actúa solo cuando el modelo falla.

## Pendientes

| Pendiente | Posición de Tema 07 | Quién decide |
|---|---|---|
| **Cuota agotada.** La propuesta lo dejó «a confirmar». Hoy la cuota agotada responde `429` con `Retry-After`, y Tema 05 no aceptó explícitamente cambiarlo | **Fuera de esta etapa:** el motor actúa solo ante una falla del modelo; la cuota agotada sigue respondiendo `429`. Si se quiere después, se acuerda aparte. El CA1 de la US #9097 ya no menciona la cuota | Tema 07 |
| **Turnos `rules` en el evaluador.** Con `state: completed`, esos turnos llegan como evidencia en el aviso de cierre. Un intento con solo respuestas sin IA dejaría de quedar «sin evaluar» | Definirlo antes de **encender** el interruptor, no antes de implementar. Opciones: que el evaluador trate esos turnos aparte (requiere que Tema 05 mande `origin` en la transcripción, otro cambio de contrato en Kafka) o que cuenten como turnos normales | Responsable del evaluador |
| Cambio del OpenAPI (valor `rules` en 3.20.0) | **Integrado** en `develop` por el PR #209; interruptor apagado por defecto | Tema 07 |
| Guía del contrato para Tema 05 | **Hecho**: v7, con el valor `rules`, su fila en «Origen y motivo» y un ejemplo | Tema 07 |
| Activación en el servidor | **En espera por decisión de Tema 07:** el interruptor queda apagado. El cliente de Tema 05 ya acepta `rules` (su PR 219) y falta su despliegue. Antes de encenderlo, además, hay que desplegar V156 y definir cómo cuentan esos turnos en el evaluador | Tema 07 |

## Riesgos

- **Encenderlo antes de tiempo** rompe el cliente de Tema 05. Mitigación: interruptor apagado por
  defecto y orden de activación acordado.
- **Insinuar la solución** al elegir el concepto por la referencia. Mitigación: en riesgo `high`
  no se usa.
- **Respuestas repetitivas.** Mitigación: más de una redacción por nivel.
- **Detección equivocada por palabras.** Mitigación: ante la duda, el guion socrático, que no
  depende del contenido.
- **No reemplaza al tutor con IA:** no explica conceptos nuevos. Se presenta como ayuda mínima
  garantizada.

## Fuentes

- Propuesta de Tema 07 y respuesta de Tema 05 del 2026-10-15, intercambiadas fuera del
  repositorio.
- Cliente de Tema 05 (`HttpTutorMessageClient`) leído en su `develop` (`3386891a`) el
  2026-10-15, sin modificarlo: `origin` como lista cerrada, `incident_reason` tolerante.
- PR 219 de Tema 05 (merge `a7ddf3a8` en su `develop`), leído el 2026-10-18 sin modificarlo:
  agrega `rules` a la lista cerrada de orígenes, con pruebas del cliente, la persistencia y el
  flujo HTTP. Su documentación aclara que integrarlo no confirma el despliegue.
- Contrato vigente: [OpenAPI 3.20.0](../contracts/llm-service.openapi.yaml) y
  [la guía para Tema 05](../contracts/equipos/llm-service-contrato-para-desafios-practicos.md).
- Bibliografía usada para comparar opciones: secuencias de pistas (LearnLab), tutores por
  restricciones (Mitrovic 2010; Mitrovic, Koedinger y Martin 2003), mensajes de error mejorados
  (Becker; Zhou, Wang y Qian 2021) y pistas a partir de datos (Barnes y Stamper; Continuous Hint
  Factory). Son resultados de otros contextos: orientan, no garantizan.

## Evidencia

- El PR #209 integra el motor, el interruptor apagado por defecto, OpenAPI 3.20.0 y V156.
- `MessageRepositoryIT.aTutorMessageChosenByRulesIsStoredWithItsOrigin` guarda y recupera un
  mensaje con origen `rules` y motivo `provider_unavailable` sobre PostgreSQL real con Flyway,
  mediante Testcontainers. La misma clase comprueba que un origen fuera del catálogo sigue
  rechazándose. La prueba valida la restricción de la base, no solo el objeto Java.
- `TutorRulesFallbackTest` cubre la contingencia dentro del servicio y las pruebas de dominio
  cubren el catálogo. La evidencia de ejecución del gate corresponde al PR de implementación;
  esta actualización documental no reemplaza esas verificaciones.

La evidencia operativa posterior está en
[Prueba del tutor en el servidor del 17/10/2026](2026-10-17-tutor-prueba-en-servidor.md) y en la
[prueba local de punta a punta del tutor sin IA](2026-10-20-tutor-sin-ia-prueba-local.md), con el
interruptor encendido solo en el contenedor de prueba.
