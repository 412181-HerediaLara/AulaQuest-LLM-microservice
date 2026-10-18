# Tutor — respuestas sin IA cuando el modelo no está disponible

Fecha: 2026-10-15. Épica «G03 — Tutor», US #9097 (tareas #9098 a #9104).
Estado: **integrado en `develop` por el PR #209**. El interruptor
`llm.tutor.rules-fallback.enabled` está apagado por defecto. El valor `rules` quedó en OpenAPI
**3.20.0** y en la guía para Tema 05 v7. La integración no confirma su activación en el servidor.

## Decisión

Cuando el modelo del tutor no puede responder y el interruptor está encendido, el tutor responde
con una **pregunta guía elegida por reglas, sin IA**, en lugar del aviso «el tutor no está
disponible». Esas respuestas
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
e idempotencia. **El turno `rules` no pasa por el guardarraíl de salida**:
`TutorInteractionService.processTurn` resuelve la contingencia, guarda el mensaje y retorna antes
de llamar a `outputGuard.review`. Las preguntas del catálogo son fijas, y las pruebas del catálogo
comprueban que no tienen forma de código.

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
| Pistas según la última ejecución, en `llm-service` | Pendiente para una etapa siguiente. Necesita un campo nuevo que mande Tema 05 |
| Lo mismo, implementado en Tema 05 sobre su feedback de corrección | Descartada como camino principal: la ayuda quedaría fuera del chat y de la conversación que lee el evaluador. Se mantiene como alternativa si Tema 05 no puede mandar el campo |
| Remitir al material del curso | Postergada: necesita una migración y que la ingesta del RAG esté estable |
| Pistas aprendidas de otros alumnos | Descartada para este proyecto: necesita un volumen de intentos que no existe |
| Escalera de pistas escrita por el docente | Descartada: el requisito es que el docente no escriba pistas |

## Integración con Tema 05

La integración distingue el texto que ve el alumno de los metadatos que registra el cliente.

| Punto | Comportamiento previsto |
|---|---|
| Aceptar `origin: rules` | Sí. Lo suman a la lista cerrada de su cliente cuando se publique el OpenAPI con el valor nuevo. Sin migración de su lado: su columna admite 32 caracteres |
| Mostrarle al alumno que la ayuda es automática | No en esta etapa. `origin` e `incident_reason` se muestran solo al docente |
| `state: completed` en lugar de `unavailable` | El cliente lo registra como `COMPLETED`, con el texto y los metadatos |
| Resultado de la última ejecución, a futuro | Pendiente: definir la privacidad; tipo de error y línea, nunca código del alumno ni datos de los casos |
| Orden de activación | El de la sección «Activación» |

## Activación

1. El motor y OpenAPI 3.20.0 están integrados por el PR #209, con el interruptor apagado por
   defecto. El despliegue debe incluir V156 antes de guardar respuestas con origen `rules`.
2. Tema 05 suma `rules` a su cliente, lo despliega y lo confirma por escrito.
3. Recién entonces Tema 07 enciende el interruptor en el servidor.
4. Si algo falla, se apaga el interruptor y todo vuelve al comportamiento anterior, sin cambiar
   código.

Hasta el paso 2, encender el interruptor en el servidor rompe el cliente de Tema 05: su lista de
orígenes es cerrada y hoy rechaza un valor desconocido.

## Pendientes

| Punto | Estado y alcance |
|---|---|
| **Cuota agotada.** La cuota diaria y el tope por desafío responden `429`; solo la diaria lleva `Retry-After` | **Fuera de esta etapa:** el motor actúa ante una falla del modelo, no reemplaza el rechazo de cuota. El CA1 de la US #9097 menciona la cuota y queda pendiente de ajuste |
| **Turnos `rules` en el evaluador.** Con `state: completed`, esos turnos llegan como evidencia en el aviso de cierre | Definir cómo cuentan antes de **encender** el interruptor. Opciones: tratarlos aparte, lo que requeriría enviar `origin` en la transcripción y revisar el contrato Kafka, o contarlos como turnos normales. La integración del PR #209 no resuelve esta decisión |
| Aceptación de `rules` en el cliente de Tema 05 | **Pendiente de verificar antes de activar:** su lista de orígenes debe admitirlo y estar desplegada |
| Valor `rules` en OpenAPI 3.20.0 y guía v7 | **Integrado** por el PR #209; no demuestra activación en el servidor |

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
- Contrato vigente: [OpenAPI 3.20.0](../contracts/llm-service.openapi.yaml) y
  [la guía para Tema 05](../contracts/equipos/llm-service-contrato-para-desafios-practicos.md).
- Bibliografía usada para comparar opciones: secuencias de pistas, tutores por restricciones,
  mensajes de error mejorados y pistas a partir de datos. Son resultados de otros contextos:
  orientan, no garantizan.

## Evidencia

- El PR #209 integra el motor, el interruptor apagado por defecto, OpenAPI 3.20.0 y V156.
- `MessageRepositoryIT.aTutorMessageChosenByRulesIsStoredWithItsOrigin` guarda y recupera un
  mensaje con origen `rules` y motivo `provider_unavailable` sobre PostgreSQL real con Flyway,
  mediante Testcontainers. La misma clase comprueba que un origen fuera del catálogo sigue
  rechazándose. La prueba valida la restricción de la base, no solo el objeto Java.
- `TutorRulesFallbackTest` cubre la contingencia dentro del servicio y las pruebas de dominio
  cubren el catálogo. La evidencia de ejecución del gate corresponde al PR de implementación;
  esta actualización documental no reemplaza esas verificaciones.

### Prueba del servidor del 17/10/2026

La imagen observada tenía el tag `fix-ai-enabled-1bb6e6a`. Ese commit ya contiene el PR #209 y
V156 en el historial de git. No se verificó el contenido de la imagen ni el estado de Flyway en
el servidor: **no se puede afirmar que faltara el código del tutor sin IA**. El interruptor no
apareció en las variables consultadas y no hubo respuestas `origin: rules`; la contingencia no
quedó verificada como activa.

La separación `no_material`/`insufficient`, integrada después por el PR #217, todavía no estaba
desplegada en la instancia probada: sus métricas seguían usando `result="empty"`.

Se registraron cinco respuestas `200`, `state: unavailable`, `origin: unavailable` y
`incident_reason: provider_unavailable`:

- **Una por plazo agotado (F1).** El clasificador registró 1616 ms y dos intentos; la invocación
  del tutor registró un timeout de 94 ms y el Gateway informó `DEADLINE_EXHAUSTED`. El pedido
  completo tardó 2597 ms. Los 94 ms son la latencia registrada, no el presupuesto restante medido;
  estos datos no separan exactamente el tiempo de clasificación, espera de material y preparación.
- **Cuatro por capacidad del proveedor.** El Gateway registró `CAPACITY_LIMITED`, HTTP `429` y
  `NEXT_CANDIDATE`; las invocaciones del tutor fallaron en 64 a 68 ms. No se identificó qué cuota
  concreta se agotó ni se observó una señal de breaker abierto en las líneas consultadas.

Estos casos explican para qué sirve el modo degradado: ante fallas del modelo puede ofrecer una
pregunta del catálogo sin otra llamada al proveedor. **No corrige el reparto de plazos ni amplía
la capacidad del proveedor**, y no sustituye el `429` de cuota propia del tutor. Su activación
sigue condicionada a la aceptación de `rules` en Tema 05 y al criterio sobre esos turnos en el
evaluador. La prueba no verificó respuestas del motor de reglas en el servidor.
