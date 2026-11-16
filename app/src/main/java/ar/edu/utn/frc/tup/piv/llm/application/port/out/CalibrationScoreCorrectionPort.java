package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Lecturas y escrituras de la corrección de puntajes: corrida original,
 * casos, salidas guardadas, corrida derivada y borrador de calibración. */
public interface CalibrationScoreCorrectionPort {

  /** Identidad de una corrida y sus metadatos de estado.
   * @param id identificador de la corrida
   * @param state estado de la corrida (QUEUED, RUNNING, PASSED, FAILED...)
   * @param stage etapa de la corrida (COURSE, PLATFORM...)
   * @param seed semilla de la corrida, o nulo
   * @param draftId borrador que originó la corrida, o nulo */
  record RunMeta(UUID id, String state, String stage, Long seed, UUID draftId) { }

  /** Ids de los targets de una corrida.
   * @param goldenSetVersionId golden set que usó la corrida
   * @param rubricVersionId rúbrica de la corrida
   * @param modelDeploymentId modelo calibrado
   * @param profileSnapshotId perfil efectivo capturado, o nulo */
  record RunTargets(UUID goldenSetVersionId, UUID rubricVersionId, UUID modelDeploymentId,
      UUID profileSnapshotId) { }

  /** Corrida de un curso con los ids de sus targets.
   * @param meta identidad y estado de la corrida
   * @param targets ids de golden set, rúbrica, modelo y perfil */
  record RunRef(RunMeta meta, RunTargets targets) {
    /** @return identificador de la corrida */
    public UUID id() {
      return meta.id();
    }

    /** @return estado de la corrida */
    public String state() {
      return meta.state();
    }

    /** @return etapa de la corrida */
    public String stage() {
      return meta.stage();
    }

    /** @return semilla de la corrida, o nulo */
    public Long seed() {
      return meta.seed();
    }

    /** @return borrador que originó la corrida, o nulo */
    public UUID draftId() {
      return meta.draftId();
    }

    /** @return golden set que usó la corrida */
    public UUID goldenSetVersionId() {
      return targets.goldenSetVersionId();
    }

    /** @return rúbrica de la corrida */
    public UUID rubricVersionId() {
      return targets.rubricVersionId();
    }

    /** @return modelo calibrado */
    public UUID modelDeploymentId() {
      return targets.modelDeploymentId();
    }

    /** @return perfil efectivo capturado, o nulo */
    public UUID profileSnapshotId() {
      return targets.profileSnapshotId();
    }
  }

  /** Contenido de un caso del golden set.
   * @param transcript transcripción
   * @param challengeContext contexto del desafío
   * @param metadata metadatos seguros
   * @param author autor del caso */
  record CaseContent(JsonNode transcript, JsonNode challengeContext, JsonNode metadata, String author) { }

  /** Notas de un caso del golden set.
   * @param referenceScores notas de referencia por dimensión
   * @param scoreJustifications justificaciones por dimensión
   * @param scoreSources procedencia por dimensión (TEACHER, TARGET, MODEL_ACCEPTED) */
  record CaseScores(Map<String, Integer> referenceScores, JsonNode scoreJustifications,
      Map<String, String> scoreSources) { }

  /** Caso de una versión del golden set.
   * @param id identificador del caso en esa versión
   * @param order posición del caso (case_order)
   * @param content transcripción, contexto, metadatos y autor
   * @param scores notas de referencia con su justificación y procedencia */
  record CaseRef(UUID id, int order, CaseContent content, CaseScores scores) {
    /** @return transcripción */
    public JsonNode transcript() {
      return content.transcript();
    }

    /** @return contexto del desafío */
    public JsonNode challengeContext() {
      return content.challengeContext();
    }

    /** @return metadatos seguros */
    public JsonNode metadata() {
      return content.metadata();
    }

    /** @return autor del caso */
    public String author() {
      return content.author();
    }

    /** @return notas de referencia por dimensión */
    public Map<String, Integer> referenceScores() {
      return scores.referenceScores();
    }

    /** @return justificaciones por dimensión */
    public JsonNode scoreJustifications() {
      return scores.scoreJustifications();
    }

    /** @return procedencia por dimensión */
    public Map<String, String> scoreSources() {
      return scores.scoreSources();
    }
  }

  // Pedido de una corrida derivada.
  /** @param courseId curso dueño
   * @param parentRunId corrida original
   * @param goldenSetVersionId versión del golden set de la derivada
   * @param rerunCaseOrders órdenes de caso que se reevalúan, o nulo
   * @param idempotencyKey clave de idempotencia
   * @param actorId docente que la pide */
  record DerivedRunRequest(UUID courseId, UUID parentRunId, UUID goldenSetVersionId,
      List<Integer> rerunCaseOrders, UUID idempotencyKey, UUID actorId) { }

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
   * @param request datos de la derivada
   * @return id de la derivada */
  UUID createDerivedRun(DerivedRunRequest request);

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
