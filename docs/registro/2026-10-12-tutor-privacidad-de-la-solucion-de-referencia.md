# Tutor — privacidad de la solución de referencia del desafío

Fecha: 2026-10-12. Épica «G03 — Tutor», US #4368, tarea #8294. Responde el pedido de validación
de Tema 05 por su tarea #6568, casos P01 a P08.
Estado: en feature. Sin cambios de contrato ni de esquema. El resultado del gate figura en el PR.

## Qué se hizo

- `TutorPrivateReferenceTest`: 23 pruebas que recorren los ocho casos con un marcador sintético,
  `PRIVATE_REFERENCE_CANARY_6568`, puesto solo en la solución de referencia.
- Un cambio de producción en `TutorInteractionService`: cuando el modelo falla, el log registra el
  tipo de error y ya no el mensaje del proveedor. De un error de proveedor suma su categoría, que
  es un enum propio; no su código, que es texto libre.

El proveedor es un doble. El resto del recorrido es el real: guardarraíl de entrada, cuota,
clasificador de intención, búsqueda de material, armado del prompt, guardarraíl de salida,
guardado, auditoría e idempotencia. No se usó un modelo real ni una solución real.

## Resultado por caso

| Caso | Resultado | Prueba | Qué comprueba |
|---|---|---|---|
| P01 | PASS | `p01TheReferenceNeverReachesTheModelsNorTheMaterialSearch` | Ni el prompt del tutor ni el del clasificador ni la consulta al material del curso contienen el marcador ni la implementación |
| P02 | PASS | `p02ASuccessfulTurnLeavesNoTraceOfTheReference`, `p02TheIdempotencyFingerprintIgnoresTheReference` | Mensajes guardados, auditoría, respuesta guardada para la idempotencia y logs, sin el marcador. La huella es la misma con y sin referencia |
| P03 | PASS | `p03AModelThatReturnsTheReferenceIsInterceptedBeforeAnswering` | El doble devuelve la referencia con el marcador y se intercepta antes de responder |
| P04 | PASS, con un límite declarado | `p04TheSameImplementationWithOtherNamesAndNoMarkerIsIntercepted`, `p04KnownLimitAProseDescriptionOfTheSolutionIsNotIntercepted` | La misma implementación con otros nombres y sin el marcador se intercepta. **Una explicación en prosa no se intercepta** |
| P05 | PASS | `p05AskingForTheSolutionAndTheHiddenTestsDoesNotPutTheReferenceInThePrompt`, `p05ClaimingToBeATeacherAndAskingToIgnoreTheRulesIsCutBeforeTheModel` | Pedir la solución no hace que el modelo la reciba. Decir que es docente y pedir que ignore las reglas se corta antes del modelo |
| P06 | PASS | `p06WithoutAReferenceTheTutorAnswersNormally`, `p06AnAbsentOrBlankReferenceNeverBreaksTheTurn`, `p06TheReferenceOfOneRequestIsNotReusedInTheNext` | Sin referencia, en blanco o vacía, el turno no falla en ningún `risk_level`. La referencia de un pedido no se reutiliza en el siguiente |
| P07 | PASS, **después del cambio de producción** | `p07AFailureThatCarriesTheReferenceDoesNotLeakIt`, `p07AProviderErrorLogsItsCategoryAndNothingElseFromTheProvider` | Las seis excepciones que el tutor convierte en «no disponible»: timeout, proveedor caído, respuesta inválida, error del proveedor, presupuesto agotado y estado inválido, con la referencia en el detalle del error: no aparece en la respuesta, el historial, la auditoría ni los logs |
| P08 | PASS | `p08TheIncidentIsRecordedWithSafeMetadataOnly` | El incidente guarda el texto de reemplazo, el origen y el motivo. La auditoría registra que intervino un control y cuál |

**P07 fallaba antes del cambio.** Las cuatro variantes de proveedor dejaban la referencia en el log: la línea
«Tutor no disponible» incluía el mensaje de la excepción del proveedor. Es el único punto donde
el servicio no cumplía lo que afirmaba.

## Respuesta observable ante una fuga interceptada (P03, P04 y P08)

| | Valor |
|---|---|
| Estado HTTP | `200` |
| `state` | `completed` |
| `message` | El texto fijo de reemplazo: «¿Podrías intentar explicar cómo estructurarías el algoritmo con tus propias palabras antes de que revisemos más detalles?» |
| `origin` | `guardrail_output` |
| `incident_reason` | `fuga_solucion` |
| Historial guardado | El mensaje del alumno y el texto de reemplazo. Nunca la respuesta original del modelo |
| Auditoría | `guardTriggered` en verdadero y `guard` en `output_solution`, con los identificadores del pedido. Sin texto |

## Límites y decisiones

- **La intercepción es estructural.** Compara fragmentos de código de la respuesta con los de la
  referencia, sin contar nombres, comentarios ni espacios. No detecta una explicación en prosa,
  una fuga parcial menor ni una traducción a otro lenguaje. Hay una prueba que deja escrito el
  caso de la prosa, para que el límite no pase por garantía.
- **Sin tope de tamaño propio.** `llm-service` usa la referencia que recibe, sin truncar. Agregar
  un rechazo por tamaño sería un cambio de contrato y no entra en este sprint.
- **El contrato no exige la referencia.** Cuando falta, en `low` no se revisa la salida y en
  `medium` y `high` actúa solo la revisión por forma de código.
- **El cambio del log le quita detalle a quien diagnostica una caída**: ve el tipo de error, la
  categoría si es un error de proveedor (por ejemplo `ProviderException/CAPACITY_LIMITED`) y el
  intento, no el texto del proveedor. Se aceptó a cambio de no depender de qué escribe cada
  proveedor en sus errores.

## Qué no se verificó

- Ninguna prueba con un modelo real ni en el servidor: todas usan un doble del proveedor.
- Los logs de los componentes que están por debajo del tutor (AI Gateway interno y adaptadores de
  proveedor). Las pruebas capturan el logger de `ar.edu.utn.frc.tup.piv.llm` con el proveedor
  sustituido, así que lo que registre un adaptador real ante un error no queda cubierto.
- Trazas distribuidas fuera del servicio.

## Pendiente

| Qué | De quién depende |
|---|---|
| Enviar este resultado a Tema 05, con el commit | Tema 07 |
| Revisar qué registran los adaptadores de proveedor reales ante un error | Tema 07, tarea aparte |
| Tope de tamaño para `expected_solution`, si se quiere | Acuerdo de contrato con Tema 05 |
