# Cambiar el evaluador global no pisa a los cursos que ya usan IA

Fecha: 2026-11-07. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/calibracion-aviso-cambio-evaluador`, para después de la PR de `fix/calibracion-modelo-y-prompt-docente`: la migración usa la V219 porque la V215, la V217 y la V218 ya están ocupadas.

## Qué pasaba

- Un curso sin evaluador propio usa el evaluador global (`function_model_config.evaluator`). Cuando el admin lo cambiaba, todos esos cursos pasaban a corregir con el modelo nuevo en el acto, aunque ya se hubieran calibrado y corregido con el anterior.
- Los cursos que ya tenían evaluador propio no cambiaban. Eso sigue igual.

## Regla vigente

1. **Al cambiar el evaluador global de A a B** (el fijado y el aviso alcanzan solo a los cursos de la organización del admin que hace el cambio, vía `llm.course_organizations`) se aplican los pasos siguientes en la misma transacción. Los caminos son el `PUT /model-assignments/evaluator` del admin y la promoción de un candidato que aprobó la calibración institucional, los dos por `ModelAssignmentService`.
   - **a. Fijar A.** Se inserta `course_function_model_config(curso, 'evaluator', A, ACTIVE)` en cada curso que cumple dos condiciones: ya usa IA (tiene calibración activa o alguna nota publicada) y no tenía evaluador propio.
   - **b. Avisar.** Cada uno de esos cursos recibe un aviso con "tenés A, el admin eligió B".
   - **c. Un aviso pendiente pasa a ofrecer B.** Hay un solo cartel por curso. Si B es justo el modelo que el curso ya tiene, el aviso se cierra como `EXPIRED`.
   - **Un evaluador propio pendiente sin previo** (primera personalización: el curso eligió X y sigue corrigiendo con el global A) conserva A como evaluador previo sin tocar X. No recibe aviso: ya eligió su camino. Así no pasa en silencio a B.
   - **Volver al global.** Resetear el evaluador del curso cierra su aviso pendiente como `EXPIRED`; si quedara uno viejo, el siguiente fijado lo refresca (`ON CONFLICT` sobre el índice parcial) en vez de romper el reemplazo global.
   - **No cambian:** los cursos nuevos y los que nunca usaron IA, que siguen al global, y los que ya tenían evaluador propio.
   - **No aplica** a la recuperación automática de proveedores (`ProviderRecoveryService`) ni al seed de desarrollo: no son decisiones del admin y no deben fijar cursos en un modelo caído.
2. **El aviso** se lee con `GET /courses/{courseId}/evaluator-change-notice`. Puede verlo el docente del curso, también el de solo lectura.
3. **La respuesta** es `POST .../decision` y la puede dar un docente con escritura en el curso.
   - `KEEP`: el curso se queda con A. **Es permanente:** conserva su fila propia en `course_function_model_config` y ya no sigue al evaluador global; los próximos cambios del global no lo fijan ni le avisan de nuevo. Pasarlo a otro modelo después es decisión del ADMIN.
   - `SWITCH`: B queda como evaluador del curso **pendiente de calibración**, con A como anterior. Es el mismo mecanismo que "Personalizar para este curso" (V151): el curso sigue corrigiendo con A hasta activar una calibración con B, y el default de calibración ya es ese B pendiente.
   - La decisión cierra el aviso comparando también el modelo mantenido y el ofrecido que el docente leyó: si el admin refrescó la oferta (A→C) entre la lectura y la respuesta, la decisión no se aplica y responde 409 (`CONFLICT`).
   - Respuestas de error: 404 si no hay aviso; 409 `LLM_CANDIDATE_NOT_ACTIVATABLE` si B ya no es candidato de calibración, y en ese caso el aviso se cierra como `EXPIRED`; 422 si la decisión no es `KEEP` ni `SWITCH`.
4. **Si el profe nunca responde**, el curso sigue con A y el cartel sigue visible.
5. **El profe no puede elegir cualquier modelo para su curso.** Eso sigue siendo solo del ADMIN, y es decisión aparte. El aviso solo le deja elegir entre A y B.

## Contratos y datos

- OpenAPI 4.58.0, aditivo: dos endpoints y el esquema `EvaluatorChangeNotice`.
- Migración V219: tabla `course_evaluator_change_notices` con un único aviso pendiente por curso, garantizado por un índice único parcial.
- Las filas de `course_function_model_config` las escribe la aplicación al cambiar el global. No es un `UPDATE` correctivo.

## Pruebas

- `ModelAssignmentServiceTest`:
  - cambiar el evaluador global avisa con el anterior y el nuevo;
  - el mismo modelo, el primero que se asigna o cambiar otra función no avisan.
- `CourseEvaluatorNoticeRepositoryTest`:
  - el orden de las tres escrituras;
  - la regla de cursos que usan IA y no tienen evaluador propio;
  - leer el aviso con los dos nombres;
  - cerrar solo un aviso pendiente.
- `CourseEvaluatorNoticeServiceTest`: KEEP, SWITCH pendiente de calibración, B que ya no es candidato (EXPIRED y 409), sin aviso (404) y decisión inválida (422).
- `CourseEvaluatorNoticeControllerTest`: 200, 204, decisión respondida y 404.
- `PersonRoutePermissionsTest`: las dos rutas nuevas están en la matriz de roles. La decisión no admite solo lectura.
- `CourseModelAssignmentRepositoryDeleteTest`: resetear el evaluador cierra el aviso; otras funciones no.
- `CourseEvaluatorNoticeIT` (Postgres real): reset y siguiente cambio del global, aviso viejo refrescado, evaluador propio pendiente sin previo y decisión sobre una oferta refrescada.

## Organizaciones

- Con la V218 (modelos y fondos por organización) `function_model_config` tiene una fila por organización y función: el evaluador global es el de cada organización. El fijado y el aviso alcanzan a los cursos de la organización del admin, que son justo los que siguen ese global.
- Sin organización en el contexto el cambio falla, como el resto de las escrituras del evaluador global (`organizationFilter()`): no se fija ni se avisa a cursos de otra organización con un modelo previo que no es el suyo.
- La promoción automática de un candidato que aprueba la calibración institucional (`CalibratedEvaluatorPromotion`) corre dentro de `CalibrationRunWorker`, que liga la organización de la corrida antes de ejecutarla. Si el cambio fallara, la promoción lo audita y el evaluador queda sin cambiar, sin avisar.

## Decisiones y seguimiento

- **La tabla de avisos no lleva `organization_id`.** Hereda la organización del curso por `llm.course_organizations` y así está declarada en `TableOrganizationCoverageIT`. Agregar la columna sería otra migración y no hay un dato que la justifique.
- **Un solo cambio del global a la vez.** `pinAndNotify` toma un advisory lock de transacción al empezar. `previous` se lee antes del lock en `ModelAssignmentService`: el segundo de dos cambios simultáneos (A→B y A→C) encuentra los cursos ya fijados en A y solo refresca la oferta del aviso. No hay corrupción, porque el `upsert` de la misma fila serializa, pero **no hay un IT concurrente que lo pruebe**: queda como seguimiento opcional.
- **Número de migración.** La V219 es la que corresponde porque la V215, la V217 y la V218 ya están ocupadas en `develop`. El SQL aprobado no cambió.
