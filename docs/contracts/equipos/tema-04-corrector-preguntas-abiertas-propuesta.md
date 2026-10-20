# Contrato Tema 04 ↔ Tema 07: corrector de preguntas abiertas

> **Estado: acordado (2026-10-16).** LLM-EP12-H01 · T2 (ref 7729). La operación ya está en el contrato
> ejecutable, [`llm-service.openapi.yaml`](../llm-service.openapi.yaml): llegó en la 3.14.0 y el camino
> con IA (LLM-EP12-H02 · ref 7730) se sumó en la 3.18.0; este archivo es la vista
> narrativa del acuerdo y el YAML manda sobre la forma de los campos.
> **Base:** `tpi-llm` `develop` en `74c719b5` y `tpi-theoristcal-challenge` `develop` en `f8a1b00`.
> **Alcance de esta versión:** el camino **sin IA** (LLM-EP12-H01). El camino con IA (LLM-EP12-H02)
> **suma campos opcionales** a esta misma operación, sin cambiar lo que ya existe, y la caída por
> bolsa agotada (L7) no agrega campos: reusa `needs_review` (sección 8).
> El contrato del generador de preguntas con Tema 04 sigue en
> [`tema-04-desafios-teoricos.md`](tema-04-desafios-teoricos.md) y no cambia.

---

## 1. Alcance

| Parte | Responsable |
|---|---|
| Corregir las preguntas de los cuatro tipos objetivos (opción múltiple, V/F, respuesta corta, etc.) | Tema 04, con su motor actual, sin IA |
| Sugerir si una respuesta **abierta** (`OPEN_ANSWER`) está bien o mal, con el motivo | Tema 07 (`llm-service`), con esta operación |
| Decidir la nota | **El docente**, siempre, desde la cola de corrección de Tema 04 |

- El resultado es una **sugerencia binaria** (`correct` verdadero o falso). No hay puntaje parcial.
- El camino sin IA **nunca da un veredicto final**: toda respuesta sale con `needs_review: true`.
- Tema 07 no guarda la respuesta del alumno ni el resultado: el pedido trae todo lo necesario.
- **Fuera de este contrato:** la corrección de los tipos objetivos, el evaluador del uso de IA (EP-06),
  el generador (EP-11) y las pantallas.

---

## 2. Flujo

1. El alumno entrega. La evaluación queda `DEFERRED` porque tiene al menos un ítem `OPEN_ANSWER`.
2. **Fuera del camino del alumno** (desde su propia cola diferida), el back de Tema 04 pide una
   corrección por cada respuesta abierta pendiente.
3. Tema 07 obtiene el material de referencia (sección 5), mide la cobertura y responde la sugerencia.
4. Tema 04 guarda la sugerencia en la respuesta pendiente y la muestra en la cola del docente (HU36).
5. El docente acepta o cambia la nota; la decisión queda en el historial (HU34).
6. Si Tema 07 no responde o devuelve error, la respuesta queda en la cola manual, sin nota sugerida.

El alumno nunca espera esta llamada: por eso es sincrónica (sección 4.4) y no hace falta un evento.

---

## 3. Autorización

- **Quién llama:** el back de Tema 04, como servicio `theoretical-challenge-service`, con token de
  servicio por `client_credentials` (`audience: llm-service`).
- **Scope nuevo:** `llm.open-answer.grade`.
  - Tema 07 lo suma a sus `offers` en `tpi-integration.yml`.
  - Tema 04 lo suma a sus `needs` en `tpi-integration.yml`.
  - Identidad (Tema 01) da de alta el scope para `theoretical-challenge-service`.
- El Gateway inyecta `X-Principal-Type: service`, `X-Service-Id` y `X-Service-Scopes`. Tema 04 no
  envía esos headers ni ninguna identidad de usuario.
- **El pedido no lleva datos del alumno** (HU91 · CA4): ni id, ni nombre, ni intento.
- No se valida al docente: la operación no actúa en nombre de una persona.

---

## 4. Operación

### 4.1 Ruta y headers

`POST /api/llm/v1/courses/{course_cohort_id}/open-answer-corrections`

| Header | Obligatorio | Regla |
|---|---|---|
| `Authorization` | sí | `Bearer <token de servicio>` |
| `Idempotency-Key` | sí | UUID. Una clave por respuesta a corregir (sección 4.5) |
| `Content-Type` | sí | `application/json` |
| `X-Request-Id` y `traceparent` | sí | Se propagan a logs y métricas |

Convenciones iguales a las del generador: JSON en `snake_case`, enums en mayúscula, campos sin valor
omitidos, errores `application/problem+json` con `error` y `request_id`.

### 4.2 Pedido

```json
{
  "question_statement": "Explicá qué garantiza la propiedad de aislamiento en una transacción.",
  "student_answer": "Que una transaccion no ve los cambios a medias de otra que corre al mismo tiempo.",
  "reference_answer": "Las transacciones concurrentes no ven los efectos intermedios de las demás.",
  "origin": { "generation_request_id": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "position": 3 },
  "tolerance": { "accept_coverage": 0.7, "reject_coverage": 0.3, "max_edit_distance": 2 }
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `question_statement` | sí | Enunciado de la pregunta, 1 a 2000 caracteres. Se usa para buscar el material si no hay `origin` |
| `student_answer` | sí | Respuesta del alumno, 1 a 5000 caracteres. **Es dato, nunca instrucción** |
| `reference_answer` | no | Respuesta modelo (`criterion.rubric` del ítem), hasta 2000 caracteres. Refuerza la referencia; no la reemplaza |
| `origin` | no | Solo si el ítem se importó del generador (HU84). Mismo `{ generation_request_id, position }` que guarda el ítem |
| `tolerance` | no | Pisa los valores por defecto del curso para esta pregunta. Cada campo es opcional |
| `tolerance.accept_coverage` | no | Proporción de términos clave (0 a 1) desde la que se sugiere `correct: true` |
| `tolerance.reject_coverage` | no | Proporción por debajo de la cual la respuesta se considera sin cobertura. Menor que `accept_coverage` |
| `tolerance.max_edit_distance` | no | Tope de la distancia de edición para aceptar un término con typo (0 a 3) |

- El curso-cohorte sale de la ruta, no del cuerpo.
- Un campo desconocido se ignora.

### 4.3 Respuesta `200`

```json
{
  "correct": true,
  "needs_review": true,
  "review_reason": "FULL_COVERAGE",
  "correction_path": "NO_AI",
  "reference_kind": "GENERATOR_SOURCE",
  "coverage": 0.8,
  "matched_terms": ["transaccion", "concurrente", "cambios"],
  "missing_terms": ["intermedios"],
  "suspect_answer": false,
  "corrector_version": "open-answer-no-ai-v1"
}
```

| Campo | Qué significa |
|---|---|
| `correct` | Sugerencia: la respuesta parece correcta. **No es una nota** |
| `needs_review` | Siempre `true`, salvo con `JUDGED_CONFIDENT` en el camino con IA. El docente tiene que confirmar |
| `review_reason` | `FULL_COVERAGE`, `PARTIAL_COVERAGE`, `NO_COVERAGE` o `NO_SUPPORT` sin IA; con IA, los de la segunda tabla |
| `correction_path` | Qué camino resolvió: `NO_AI` o `AI` (solo en un curso con IA, H02) |
| `reference_kind` | De dónde salió el material: `GENERATOR_SOURCE` (por `origin`), `STATEMENT_SEARCH` (búsqueda por enunciado) o `NONE` |
| `coverage` | Proporción de términos clave presentes en la respuesta, de 0 a 1. Ausente si `NO_SUPPORT` |
| `matched_terms` y `missing_terms` | Términos clave hallados y faltantes, normalizados. **Solo para el docente** (sección 7) |
| `suspect_answer` | `true` si la respuesta parece traer instrucciones dirigidas a un modelo (sección 4.6). No cambia `correct` ni `review_reason` |
| `corrector_version` | Versión de las reglas. Un cambio de reglas es una versión nueva; no recalcula lo anterior |

| `review_reason` | Cuándo | `correct` |
|---|---|---|
| `FULL_COVERAGE` | `coverage` ≥ `accept_coverage` | `true` |
| `PARTIAL_COVERAGE` | `coverage` entre los dos umbrales: posible paráfrasis que las reglas no reconocen | `false` |
| `NO_COVERAGE` | `coverage` < `reject_coverage`, o la respuesta no llega al mínimo de longitud o de términos distintos | `false` |
| `NO_SUPPORT` | No hay material de referencia que respalde la pregunta | `false` |

Camino con IA (LLM-EP12-H02), solo para lo que el camino sin IA dejó en `PARTIAL_COVERAGE` o
`NO_COVERAGE` en un curso con IA:

| `review_reason` | Cuándo | `correct` | `needs_review` |
|---|---|---|---|
| `SEMANTIC_MATCH` | La similitud por embeddings con el material llega al umbral de aceptación | `true` | `true` |
| `SEMANTIC_MISMATCH` | La similitud queda debajo del umbral de rechazo | `false` | `true` |
| `JUDGED_CONFIDENT` | Zona gris: decidió el modelo juez con confianza suficiente | la del juez | `false` |
| `JUDGED_LOW_CONFIDENCE` | Zona gris: el juez no estuvo seguro | `false` | `true` |

`coverage`, `matched_terms` y `missing_terms` siguen siendo los del camino sin IA, para el docente.

### 4.4 Tiempo de respuesta

- Objetivo: menos de 300 ms por pregunta. El camino sin IA solo ejecuta código y lee el material.
- El API Gateway corta a los 25 s. Como Tema 04 llama desde su cola diferida, un corte no afecta al
  alumno: la respuesta queda en la cola manual y se puede reintentar con la misma clave.
- Con IA (LLM-EP12-H02), todo el camino corre dentro de un plazo de Tema 07 (15 s por defecto, siempre
  por debajo de los 25 s): si el juez no alcanza a responder dentro de él, no se lo llama y la respuesta
  sale sin IA con `needs_review: true`. Así el camino con IA no debería llegar al corte del API Gateway.

### 4.5 Idempotencia

- Tema 07 **guarda la respuesta** bajo la clave, en su registro de idempotencia compartido (el mismo
  que usa el tutor). La clave es única por servicio que llama: dos servicios distintos pueden usar la
  misma clave sin pisarse.
- La misma clave con el mismo cuerpo devuelve **la respuesta guardada**, aunque el material haya
  cambiado después. No vuelve a calcular.
- La misma clave con otro cuerpo responde `422` `idempotency_key_reused`.
- La misma clave mientras el primer pedido sigue en curso responde `409` `request_in_progress`.
- Un pedido rechazado (`400`) no reserva la clave: se puede corregir y reenviar con la misma.
- **Recomendación para Tema 04:** derivar la clave de la respuesta a corregir (por ejemplo, un UUID
  v5 a partir del `evaluation_item_id`). Así un reintento usa la misma clave sin guardarla aparte.
- Con el camino con IA (H02), esto evita volver a pagar el modelo ante un reintento.

### 4.6 Respuesta con intento de inyección

La respuesta del alumno es dato, nunca instrucción. Tema 07 la revisa con los mismos dos detectores
que usa para el texto del docente en el generador:

- **delimitadores falsos** que simulan roles o turnos de un chat (por ejemplo, `### system:`);
- **contenido codificado** que se decodifica a texto legible (por ejemplo, base64).

No se usa la lista de frases del tutor ("solución completa", "ignore previous instructions"…),
porque en un examen un alumno puede escribirlas con todo derecho, por ejemplo en un curso de
seguridad.

Si alguno detecta algo:

- **el pedido no se rechaza** y la respuesta se corrige igual: el docente la tiene que ver;
- la cobertura, `correct` y `review_reason` se calculan como siempre;
- la respuesta trae `suspect_answer: true`, para que el docente sepa por qué mirarla con atención.

En el camino sin IA ningún modelo lee la respuesta, así que una inyección no puede cambiar el
resultado.

---

## 5. Material de referencia

Contra qué se corrige, en este orden:

1. **Con `origin`:** el fragmento fuente que respaldó esa pregunta en el borrador aprobado del
   generador (`generation_request_id` + `position`). Tema 07 lo lee de su propio borrador; Tema 04
   no tiene que mandarlo.
2. **Sin `origin`:** búsqueda léxica con `question_statement` en el material activo de la cohorte.
   🟡 Depende de LLM-EP05-H06, que todavía no existe. Hasta entonces, una pregunta sin `origin` sale
   `NO_SUPPORT` (va directo al docente).
3. Si hay `reference_answer`, sus términos se suman a los del fragmento, con un tope de 15 (los
   más repetidos): una rúbrica larga no puede diluir la cobertura hasta que ninguna respuesta la
   alcance.

> **Operación:** el material sale del generador. Con el corrector encendido hacen falta también
> `LLM_GENERATOR_JOBS_ENABLED=true` (borradores) y `LLM_GENERATOR_MATERIAL_SOURCE=rag` (material
> activo). Sin alguno de los dos, toda corrección sale `NO_SUPPORT` y el servicio lo avisa en el
> log al arrancar.

Reglas que no se negocian:

- **Nunca se busca con `student_answer`.** Una búsqueda guiada por la respuesta encuentra lo que el
  alumno dijo, no lo que la pregunta evaluaba.
- Solo material **activo** de la cohorte de la ruta: nada retirado, nada de otra cohorte.
- Un `origin` de otra cohorte, inexistente o con el documento retirado se trata como sin material:
  `NO_SUPPORT`. No responde error, para no revelar si el pedido existe en otro curso.
- Se excluyen los fragmentos marcados como sospechosos de traer instrucciones.

---

## 6. Errores

| Status | `error` | Cuándo | Qué hace Tema 04 |
|---|---|---|---|
| 400 | `validation_error` | Falta `Idempotency-Key`, falta `question_statement` o `student_answer`, un campo excede su tope, `tolerance` inconsistente u `origin` incompleto. Trae `violations[]` | Lo registra como error propio. La respuesta queda en la cola manual |
| 401 | — | Sin identidad de servicio, servicio no confiable o sin `llm.open-answer.grade` | Revisa el token y el alta del scope. Cola manual |
| 404 | — | La operación está apagada (interruptor de la sección 9) | Cola manual |
| 409 | `request_in_progress` | Misma clave mientras el primer pedido sigue en curso | Reintenta más tarde con la misma clave |
| 422 | `idempotency_key_reused` | Misma clave con otro cuerpo | Revisa cómo deriva la clave. Cola manual |

Cualquier otro 4xx o 5xx se trata igual: la respuesta queda en la cola manual, **nunca con una nota
inventada** (HU91 · CA3).

---

## 7. Reglas para Tema 04

1. `correct` es una **sugerencia**. Nunca se aplica sola: con `needs_review: true` la respuesta sigue
   pendiente hasta que el docente confirme o venza el plazo (HU96).
2. **Cómo pasar la sugerencia a puntaje:** `correct: true` sugiere el puntaje completo del ítem;
   `false` sugiere 0. El docente puede poner cualquier otro valor.
3. `matched_terms`, `missing_terms`, `suspect_answer`, `reference_answer` y el material **son solo
   para el docente**: nunca llegan a la vista del alumno ni se escriben en logs.
4. El texto devuelto se muestra como texto, nunca como HTML.
5. Un valor desconocido de `review_reason` o de `correction_path` se trata como "revisar": nunca rompe
   la cola ni se interpreta como correcto.
6. Tema 04 no llama a ningún proveedor de modelos ni reimplementa esta corrección.
7. **Aviso de revisión pendiente (L7.1, propuesta a confirmar con Tema 04):** con
   `needs_review: true`, la vista del alumno muestra, como texto y sin depender del color:

   > Tu respuesta está pendiente de revisión del profesor.

   El alumno nunca ve la sugerencia (regla 3), así que el aviso no la menciona. Es el mismo para
   cualquier `review_reason` y `correction_path`: no dice si el curso usa IA, si la bolsa se agotó ni
   cuánto saldo queda.

---

## 8. Compatibilidad y evolución

- **No rompe (Tema 07 lo puede hacer avisando por este archivo):**
  - agregar campos opcionales a la respuesta;
  - agregar valores a `review_reason` o a `correction_path`;
  - agregar campos opcionales al pedido.
- **Rompe (se acuerda con Tema 04 antes de mergear):** renombrar o quitar un campo, cambiar el
  significado de `correct` o de `needs_review`, cambiar la ruta, los status o los códigos `error`.
- **Lo que suma LLM-EP12-H02 (camino con IA), sin romper:**
  - `correction_path: AI` cuando el curso está en modo `AI_ENABLED`;
  - `needs_review` puede ser `false` solo cuando el modelo juez tiene confianza alta
    (`JUDGED_CONFIDENT`); la similitud sugiere, pero el docente confirma (sección 4.3);
  - cuatro valores nuevos de `review_reason`. Por ahora no viaja la confianza ni una justificación
    del juez.
  En un curso `NO_AI` o sin dato de modo, la respuesta es la de esta versión. Si el proveedor falla,
  también: queda el resultado sin IA, con `needs_review: true`.
- **Bolsa del curso agotada (L7), sin campos nuevos:** en un curso `AI_ENABLED` cuya bolsa de IA
  ya se gastó, la respuesta sale por el camino sin IA (`correction_path: NO_AI`, `needs_review:
  true`) sin llamar a ningún modelo. Para Tema 04 es indistinguible de un curso sin IA, a propósito:
  el aviso no revela saldos (regla 7 de la sección 7). El corte tiene su propio interruptor de Tema 07
  (`llm.open-answer.ai.course-budget.enabled`), apagado por defecto.
- **Respuesta sospechosa en el camino con IA:** una respuesta con `suspect_answer: true` **no se
  manda al modelo**. Se queda con el resultado sin IA y `needs_review: true`, sin gastar tokens ni
  exponer al juez.

---

## 9. Entornos

- La operación está **apagada por defecto** y se enciende con un interruptor de configuración de
  Tema 07. Apagada, responde `404`.
- Desarrollo local: con el perfil del laboratorio de Tema 07 y el material de demo del generador.
- El camino sin IA no consume tokens ni embeddings, así que no gasta bolsa ni cupo.
- El camino con IA tiene su propio interruptor (`llm.open-answer.ai.enabled`, apagado). Usa el
  modelo asignado a la función `embedding` y, para el juez, el de la función `evaluator`, todo por
  el AI Gateway. Sus umbrales son provisorios hasta calibrarlos con respuestas corregidas a mano por
  la cátedra.
- **Cuota propia del corrector (LLM-EP12-H02 · T5 y #240):** todo el camino con IA (los dos
  embeddings y el juez) gasta de un presupuesto diario propio del AI Gateway (`OPEN_ANSWER_GRADER`),
  separado del evaluador y del RAG. Usa los modelos asignados a `embedding` y a `evaluator`. Agotado,
  el corrector cae al resultado sin IA con `needs_review: true`, igual que ante una caída del
  proveedor, y ni el evaluador ni el RAG se enteran. Variables de Tema 07:

  | Variable | Por defecto | Qué fija |
  |---|---|---|
  | `LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_CALLS` | `6000` | Llamadas del corrector por día (UTC): hasta 3 por corrección, unas 2000 correcciones con juez |
  | `LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_COST_USD` | `5` | Costo del corrector por día (UTC), en USD |
- **Plazo del camino con IA (LLM-EP12-H02):** la similitud y el juez comparten un plazo total. El juez
  usa lo que dejó la similitud y, si queda menos que su mínimo, no se lo llama: la respuesta sale sin IA
  con `needs_review: true`. Con un plazo de 25 s o más, Tema 07 no arranca. Variables de Tema 07:

  | Variable | Por defecto | Qué fija |
  |---|---|---|
  | `LLM_OPEN_ANSWER_AI_DEADLINE` | `15s` | Plazo de todo el camino con IA; menor que 25 s |
  | `LLM_OPEN_ANSWER_AI_JUDGE_MIN_TIME` | `2s` | Tiempo mínimo (positivo) que tiene que quedar para llamar al juez |
  | `LLM_OPEN_ANSWER_AI_TIMEOUT` | `8s` | Tope de cada intento; no mayor que el plazo, que manda sobre el total (antes 20 s) |

---

## 10. Puntos abiertos

| # | Punto | Dueño |
|---|---|---|
| A1 | **De dónde saca Tema 04 el `course_cohort_id`** de la evaluación: hoy no lo guarda (el contenido solo tiene `challengeId`) | Tema 04 |
| A2 | Valores por defecto de `accept_coverage`, `reject_coverage` y `max_edit_distance` por curso. Se fijan en la implementación con ejemplos reales | Tema 07 |
| A3 | Alta del scope `llm.open-answer.grade` con Identidad para la plataforma real | Tema 07 con Tema 01 |
| A4 | **Texto del aviso de revisión pendiente** (regla 7 de la sección 7) y si la vista del alumno lo muestra a partir de `needs_review` (sí/no). L7.1 | Tema 04 con Tema 07 |

**Cerrados:**

- **Respuesta con intento de inyección:** no se rechaza; se marca con `suspect_answer` (sección 4.6).
- **Idempotencia:** se guarda la respuesta en el registro compartido, sin migración (sección 4.5).
