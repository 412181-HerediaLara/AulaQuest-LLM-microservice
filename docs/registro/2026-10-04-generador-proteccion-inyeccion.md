# Protección contra inyección en el generador del docente: reglas documentadas (EP-11 · H09 · T7, ref 5361) — 2026-10-04

## Qué entrega la tarea

Esta es una tarea **de documentación** (T7 de la historia EP-11 · H09, historia ref 5354): no cambia código,
contratos ni migraciones. Explica, para alguien ajeno al código, qué puede y qué no puede hacer un texto del
docente o del material sobre la generación guiada: qué se **rechaza**, qué se **advierte** y cómo se ve un
rechazo. El comportamiento que se documenta ya estaba integrado por las tareas U5355, U5356.b, U5357, U5358 y
U5359, y se verificó leyendo el código antes de escribirlo.

## Qué documenta cada pieza

| Documento | Sección | Contenido |
|---|---|---|
| [`03-capacidades-de-ia/04-esquema-preguntas-teoricas.md`](../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md) | *Indicaciones, tema de foco y material como dato no confiable* | Límites, qué se rechaza, qué se marca, regeneración por fuga de prompt y ejemplo JSON del `400` con `violations`; enlaza la tabla. |
| [`04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md`](../04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md) | *7. El generador de evaluaciones del docente (EP-11)* | Capas aplicadas, qué se reutiliza del guardarraíl del tutor y qué no, qué no se registra en logs, y que el alumno no pide generaciones en EP-11 (eso es EP-10). |
| Este registro y su entrada en [`README.md`](README.md) | — | Trazabilidad del cambio de documentación. |

## De dónde sale cada afirmación

Cada comportamiento citado en los dos documentos se respalda en un archivo de código existente:

| Afirmación | Archivo que la respalda |
|---|---|
| El texto del docente se rechaza por delimitadores falsos o base64 legible, nunca por palabras clave ni por el largo del tutor | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/ai/UntrustedTextScreen.java` |
| Los topes de tema de foco (200) e indicaciones (1000) y sus mensajes | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/generator/GenerationRequestValidator.java` |
| El rechazo es `400 ProblemDetail` con `error: validation_error` y `violations` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ApiExceptionHandler.java` |
| El fragmento sospechoso se marca como `source.instruction_suspect` y no bloquea | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java` |
| El dato viaja entre etiquetas y las etiquetas propias se descartan | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/generator/QuestionPrompt.java` |
| Descarte y regeneración (tope 3) por fuga de prompt, esquema o respaldo | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/generator/QuestionGenerationService.java` |
| La respuesta de una palabra debe aparecer en el fragmento | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/generator/AnswerGrounding.java` |
| El anti-fuga de salida es `PromptLeakCheck` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/domain/rag/PromptLeakCheck.java` |
| El rechazo registra motivo (`untrusted_text` / `validation`), curso-cohorte y traza, nunca el texto | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/generator/GenerationRequestService.java` |
| La métrica solo lleva la etiqueta `reason` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/application/service/generator/GeneratorRequestMetrics.java` |
| El campo `source.instruction_suspect` del contrato | `docs/contracts/llm-service.openapi.yaml` |
| La tabla detector-por-detector vigente | `docs/03-capacidades-de-ia/07-proteccion-contra-inyeccion.md` |

## Enlaces relativos verificados

Todos los enlaces relativos agregados apuntan a archivos que existen (comprobado con lectura directa):

| Enlace agregado | Desde | Existe |
|---|---|---|
| `07-proteccion-contra-inyeccion.md` | `03-capacidades-de-ia/04-esquema-preguntas-teoricas.md` | sí |
| `../03-capacidades-de-ia/07-proteccion-contra-inyeccion.md` | `04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md` | sí |
| `../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md` | `04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md` | sí |
| `../03-capacidades-de-ia/05-pedido-de-generacion.md` | `04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md` | sí |
| `03-capacidades-de-ia/04-esquema-preguntas-teoricas.md` y `04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md` | este registro | sí |
| `README.md` | este registro | sí |

## Fuera de alcance

No se tocaron documentos de otros equipos, fichas de historias o tareas, contratos ni código. No se
modificaron reglas, umbrales ni supresiones de calidad.

## Documentos actualizados

- Este registro y su entrada en [`README.md`](README.md).
- [`04-esquema-preguntas-teoricas.md`](../03-capacidades-de-ia/04-esquema-preguntas-teoricas.md) (sección
  nueva "Indicaciones, tema de foco y material como dato no confiable").
- [`01-seguridad-y-guardarrailes.md`](../04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md)
  (sección nueva "7. El generador de evaluaciones del docente (EP-11)").

## Alcance de la evidencia (revisión del PR #66)

- Las pruebas de resistencia verifican el delimitado del prompt, no la resistencia de un modelo real.
- Los fragmentos sospechosos se marcan pero llegan al modelo; `clean()` ya elimina sus tokens de rol y el
  filtro normaliza Unicode al detectar. Revalidar en el worker y contar sus rechazos quedan como
  seguimiento.
  Detalle en [`07-proteccion-contra-inyeccion.md`](../03-capacidades-de-ia/07-proteccion-contra-inyeccion.md).

## Fuentes

- Código citado en la tabla "De dónde sale cada afirmación" (worktree de la rama
  `feature/ep11-h09-proteger-generacion-guiada`).
- [`07-proteccion-contra-inyeccion.md`](../03-capacidades-de-ia/07-proteccion-contra-inyeccion.md): tabla de
  decisiones aprobada por el usuario el 2026-10-04 (U5355).
- Registro de la historia base:
  [`2026-10-03-generador-revision-y-aprobacion.md`](2026-10-03-generador-revision-y-aprobacion.md).
