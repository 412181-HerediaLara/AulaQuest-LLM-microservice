# Generador — una pregunta que el proveedor no responde ya no tumba el pedido

Fecha: 2026-10-21. Épica «EP-11 · Generador de preguntas teóricas». Tarea #11484.
Sin cambios de contrato, base de datos ni configuración.

## Decisión anterior

Una falla del AI Gateway en cualquier pregunta cortaba el pedido entero. El trabajo lo reintentaba desde
cero y, al tercer intento fallido, el pedido terminaba en `FAILED` con `GENERATION_FAILED`. Las preguntas
que ya se habían generado se perdían. En la [prueba con modelo real](2026-10-20-generador-prueba-modelo-real.md)
dos errores sueltos del proveedor tumbaron dos intentos de un pedido de 8 preguntas.

## Motivo

Para el docente, perder 7 preguntas buenas por una que falló es peor que recibir 7 y regenerar la que
falta. El borrador ya tenía cómo mostrar una pregunta fallida (`generation_failed` y `failure_reasons`,
que también usa una pregunta que no pasa la validación), y el front compartido ya la muestra y no deja
aprobarla.

## Regla vigente

- Si el proveedor no responde una pregunta después de los reintentos del AI Gateway, esa pregunta queda
  con `generation_failed: true` y el motivo fijo «El proveedor del modelo no respondió esta pregunta;
  podés regenerarla». El pedido sigue con las demás y termina en `READY`.
- Cuenta como «el proveedor no respondió»: falla del proveedor después de los reintentos, timeout, circuit
  breaker abierto o respuesta vacía.
- **Si fallan todas las preguntas, el pedido se corta como antes**, para que el trabajo lo reintente. Un
  borrador sin ninguna pregunta útil no le sirve al docente.
- **Las demás fallas del gateway siguen cortando el pedido**: presupuesto agotado, curso sin IA, función
  sin modelo asignado o credencial que no se puede preparar. Afectan a todas las preguntas por igual.
- El motivo que ve el docente no incluye detalles del proveedor.
- El docente regenera la pregunta fallida con el botón que ya existe, o la descarta. El conjunto no se
  aprueba mientras quede una pregunta pendiente.
- La regeneración de una sola pregunta no cambia: si el proveedor falla ahí, responde como antes.

## Cómo se distingue la falla

El AI Gateway avisa la falla del proveedor con un `IllegalStateException` y el mensaje que le fija cada
función. `GatewayQuestionModel` reconoce su propio mensaje y lo convierte en
`QuestionModelFailureException`. Esa excepción extiende `IllegalStateException`, así que quien ya la
trataba así responde igual. `QuestionGenerationService` la atrapa por pregunta.

## Archivos

- `domain/generator/QuestionModelFailureException.java` (nuevo).
- `adapter/out/generator/GatewayQuestionModel.java`.
- `application/service/generator/QuestionGenerationService.java`.
- Tests: `GatewayQuestionModelTest` y `QuestionGenerationServiceTest`.

## Evidencia de prueba

- `QuestionGenerationServiceTest` (21 tests), con casos nuevos:
  - una pregunta que falla queda marcada y las otras 3 se generan;
  - timeout, breaker abierto y respuesta vacía marcan solo esa pregunta;
  - si fallan todas, el pedido se corta con la misma excepción;
  - se conserva el uso de las preguntas respondidas.

  El test anterior de «presupuesto agotado corta el pedido» sigue pasando sin cambios.
- `GatewayQuestionModelTest` (13 tests): la falla del proveedor se convierte, con su causa, y otro rechazo
  del gateway mantiene su tipo y su mensaje.
- Sin cambios y en verde: `QuestionDraftProducerTest`, `GenerationJobRunnerTest`,
  `GenerationJobRunnerAiDisabledTest`, `DraftReviewServiceTest` y `GenerationDraftControllerTest`.
- Checkstyle y PMD sin violaciones.

## Prueba de punta a punta en local

El proveedor fake no puede fallar en una sola llamada, así que se usó un proveedor simulado:

- **Simulación del proveedor.** Un MockServer con la API de OpenAI (`/v1/models` y `/v1/chat/completions`)
  corrió en la misma red que `llm-service`, porque el adaptador acepta HTTP solo contra `localhost`.
- **Credencial.** Se registró una credencial `openai-compatible` con `baseUrl` `http://localhost:1080/v1`
  y una clave inventada para la prueba, se le agregó el despliegue `mock-gen` y se asignó a la función
  generador.
- **Interruptor de desarrollo.** Para apuntar a `localhost` se encendió
  `LLM_PROVIDERS_ALLOW_PRIVATE_ENDPOINTS`, solo en el contenedor de prueba.
- **Entorno.** Imagen construida desde esta rama, en un proyecto de Compose aparte, con la configuración
  fuera del repositorio. Pedidos de 4 preguntas de verdadero/falso en la cohorte de la demo.

| Caso | Resultado |
|---|---|
| Proveedor sin fallas | `READY`, 4 preguntas generadas |
| Las 3 llamadas de una pregunta (los reintentos del gateway) responden 500 | `READY` en el primer intento: la pregunta 1 queda `generation_failed` con el motivo fijo y las otras 3 se generan. El mock registró 200, 500, 500, 500, 200, 200, 200 |
| Aprobar la pregunta fallida | 400 «No se puede aprobar una pregunta que falló en su generación» |
| Regenerar la pregunta fallida con el proveedor sano | 200: queda generada |
| Regenerar una pregunta con el proveedor caído | 409 «Fallo al invocar el modelo del generador», igual que antes del cambio |
| Todas las llamadas responden 500 | El pedido se corta y el trabajo lo reintenta: `FAILED` con `GENERATION_FAILED` al tercer intento, como antes |

Observación, sin cambios en este PR: la regeneración de una pregunta con el proveedor caído responde 409
(`IllegalStateException`). Un 503 describiría mejor el error, pero cambiaría la respuesta de esa ruta.

## Qué no cubre

- No se probó con un proveedor real que falle: la falla se simuló con el mock.
- La calidad de opción múltiple (#11483) va aparte.
