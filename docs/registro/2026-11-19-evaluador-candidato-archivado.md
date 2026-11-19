# Un evaluador de curso fijado en un candidato archivado sigue evaluando (2026-11-19)

## Decisión anterior

- El ruteo de una función (`FunctionModelCandidateRepository` y `CandidateEligibilityService`) elegía el modelo del
  curso mirando el estado del deployment (`ENABLED`) y de su credencial (`ACTIVE`).
- El adapter (`LangChain4jModelAdapter`, y también `DeploymentEmbeddingAdapter`) volvía a buscar ese deployment con
  `ProviderCredentialRepository.forId()`. Ese método filtra `candidate_archived_at is null`.
- Solo `TUTOR` y `CODE_AGENT` usaban `runtimeDeployment()`, que no mira el archivado.
- Archivar un candidato del evaluador (`DELETE /admin/evaluator-models/{id}`) no avisaba a los cursos que lo tenían
  fijado.

## Motivo

Incidente en producción, curso `1c07cc86`:

- **Origen.** El 14/11 el docente eligió `SWITCH` en el aviso de cambio de evaluador, y el curso quedó fijado en el
  candidato `27bee436`. Ese candidato se archivó a las 07:47 al reemplazarse el evaluador de la organización.
- **Qué fallaba.** El ruteo seguía eligiéndolo y el adapter no lo encontraba. Cortaba antes de despachar
  (`AI_GATEWAY_NOT_DISPATCHED reason=PROVIDER`), y la evaluación del uso de IA se difería con `MODEL_UNAVAILABLE`
  hasta agotar los reintentos.
- **Impacto.** Entre el 14/11 y el 18/11, 16 evaluaciones terminaron en `RETRY_EXHAUSTED`, unas 3 h cada una. El
  Motor cerró esos intentos sin puntaje de uso de IA, y durante las 3 h el alumno no veía la nota.
- **Por qué costó encontrarlo.** El log solo decía `MODEL_UNAVAILABLE`, sin el deployment ni el motivo.
- **Mitigación.** Se volvió el evaluador del curso al de la organización (`DELETE
  /courses/{id}/model-assignments/evaluator`), y el reintento siguiente evaluó bien.

## Regla vigente

1. **Archivar no apaga un modelo.** Archivar un candidato lo saca de la calibración; no lo apaga. Lo que decide si se
   invoca es el estado del deployment y de su credencial, que valida el ruteo. Los dos adapters buscan el deployment
   con `runtimeDeployment()` en todas las funciones, y `forId()` se elimina.
2. **Aviso al docente.** Al archivar un candidato del evaluador, los cursos que lo tienen fijado con
   `activation_state = 'ACTIVE'` reciben el aviso de cambio de evaluador (V219). Se conserva el archivado (`kept`) y
   se ofrece el evaluador global vigente (`offered`). No se avisa si el global es el mismo modelo ni si el curso
   todavía está calibrando el suyo. El docente decide `KEEP` o `SWITCH` como en #446.
3. **Diagnóstico.** Si el deployment resuelto no se puede invocar, el adapter lanza
   `ResolvedDeploymentUnavailableException` con el motivo (`DEPLOYMENT_MISSING` o `CREDENTIAL_INACTIVE`) y el id. El log
   del diferimiento lo muestra (`[causa=..., deployment=...]`) sin registrar mensajes.

Sin migraciones ni cambios de contrato: el endpoint de archivado responde igual.

4. **Aviso al agotar.** Cuando una evaluación agota los reintentos, el LLM registra un `ERROR` con el intento, los
   reintentos, el curso y el incidente. Antes nada avisaba que el intento quedaba sin puntaje para siempre.

## Decisión sobre las evaluaciones ya agotadas

No se recuperan. Un agotado es terminal y neutro por diseño en los tres servicios:

- **LLM:** borra la transcripción.
- **Practical:** deja la corrección en `ERROR`, y un `SCORE_CALCULATED` posterior queda como `CONFLICT` sin
  reenviarse.
- **Motor:** responde 409 a un terminal distinto y nunca recalcula una recompensa publicada.

Las 16 del incidente son intentos de práctica de cuentas del equipo. El Motor las cerró sin bonus ni penalidad de IA.

## Pendiente (fuera de este cambio)

- **El motivo en el incidente.** `evaluator_incidents.error_details` sigue sin escribirse.
- **Alerta.** Falta una alerta sobre el gauge de `RETRY_EXHAUSTED` cuando haya Grafana.

## Evidencia de prueba

- **Unitarios:**
  - `LangChain4jModelAdapterTest`: una función que no es del tutor usa la búsqueda de runtime.
  - Excepción tipada con su motivo y el deployment.
  - `EvaluatorOutputGuardDiagnosticTest`: el diagnóstico nombra la causa y el deployment, nunca el mensaje.
  - `ProviderCredentialAdminServiceTest`: archivar avisa.
  - `ProviderCredentialControllerCoverageTest`.
- **ITs con Postgres:**
  - `ArchivedCourseEvaluatorIT`: un curso fijado en un candidato archivado completa la evaluación con ese modelo, sin
    diferir.
  - `CourseEvaluatorNoticeIT`: el aviso al archivar, sin avisar al que calibra, al fijado en otro modelo ni al que ya
    está en el global, y sin duplicar el aviso.
