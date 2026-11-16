package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Lecturas y escrituras que necesita la corrección de puntajes: la corrida
 * original, sus casos y salidas guardadas, la corrida derivada y el borrador de
 * calibración que apunta al golden set. */
public interface CalibrationScoreCorrectionPort {

  /** Corrida de un curso con los ids de sus targets.
   * @param state estado de la corrida (QUEUED, RUNNING, PASSED, FAILED...)
   * @param stage etapa de la corrida (COURSE, PLATFORM...)
   * @param goldenSetVersionId golden set que usó la corrida
   * @param rubricVersionId rúbrica de la corrida
   * @param modelDeploymentId modelo calibrado
   * @param profileSnapshotId perfil efectivo capturado, o nulo
   * @param seed semilla de la corrida, o nulo
   * @param draftId borrador que originó la corrida, o nulo */
  record RunRef(UUID id, String state, String stage, UUID goldenSetVersionId, UUID rubricVersionId,
      UUID modelDeploymentId, UUID profileSnapshotId, Long seed, UUID draftId) { }

  /** Caso de una versión del golden set.
   * @param id identificador del caso en esa versión
   * @param order posición del caso (case_order)
   * @param transcript transcripción
   * @param challengeContext contexto del desafío
   * @param metadata metadatos seguros
   * @param author autor del caso
   * @param referenceScores notas de referencia por dimensión
   * @param scoreJustifications justificaciones por dimensión
   * @param scoreSources procedencia por dimensión (TEACHER, TARGET, MODEL_ACCEPTED) */
  record CaseRef(UUID id, int order, JsonNode transcript, JsonNode challengeContext, JsonNode metadata,
      String author, Map<String, Integer> referenceScores, JsonNode scoreJustifications,
      Map<String, String> scoreSources) { }

  /** @param courseId curso dueño
   * @param runId corrida que se busca
   * @return la corrida si pertenece al curso */
  Optional<RunRef> findRun(UUID courseId, UUID runId);

  /** @param versionId versión del golden set
   * @return casos de la versión, por orden */
  List<CaseRef> cases(UUID versionId);

  /** @param runId corrida original
   * @param goldenCaseId caso de la versión que usó la corrida
   * @return salidas guardadas del caso (medianas y repeticiones), si se evaluó */
  Optional<CalibrationRunExecutionPort.ReusedCase> savedOutput(UUID runId, UUID goldenCaseId);

  /** Crea la corrida derivada: copia rúbrica, modelo, semilla, perfil y etapa
   * de la original y apunta a ella con parent_run_id.
   * @param courseId curso dueño
   * @param parentRunId corrida original
   * @param goldenSetVersionId versión del golden set de la derivada
   * @param rerunCaseOrders órdenes de caso que volverán a evaluarse, o nulo
   * @param idempotencyKey clave de idempotencia
   * @param actorId docente que la pide
   * @return id de la derivada */
  UUID createDerivedRun(UUID courseId, UUID parentRunId, UUID goldenSetVersionId,
      List<Integer> rerunCaseOrders, UUID idempotencyKey, UUID actorId);

  /** @param courseId curso dueño
   * @param idempotencyKey clave de idempotencia
   * @return la derivada ya creada con esa clave, si la hay */
  Optional<UUID> derivedRunForKey(UUID courseId, UUID idempotencyKey);

  /** @param derivedRunId corrida derivada
   * @return cantidad de casos que la derivada tendrá que evaluar con el proveedor */
  int casesToReevaluate(UUID derivedRunId);

  /** @param goldenSetVersionId versión del golden set
   * @return true si alguna nota del golden set tiene procedencia MODEL_ACCEPTED */
  boolean usesModelAcceptedReferences(UUID goldenSetVersionId);

  /** Apunta los borradores abiertos del curso que usaban la versión vieja del
   * golden set a la versión nueva.
   * @param courseId curso dueño
   * @param fromVersionId versión vieja
   * @param toVersionId versión nueva */
  void repointOpenDrafts(UUID courseId, UUID fromVersionId, UUID toVersionId);
}
