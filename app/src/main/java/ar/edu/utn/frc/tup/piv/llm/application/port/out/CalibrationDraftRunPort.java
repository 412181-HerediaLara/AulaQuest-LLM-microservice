package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Run operations required to dispatch a calibration draft. */
public interface CalibrationDraftRunPort {
  /** @return current deployment eligible for calibration */
  Optional<DeploymentTarget> calibrationTarget();

  /** @param courseId course whose organization scopes the lookup, or null
   * @return the evaluator in use (the main one in "Modelos LLM") of the
   *     organization of the request or, without one, of the course */
  Optional<DeploymentTarget> activeEvaluator(UUID courseId);

  /** @param courseId course scope
   * @return the evaluator the course chose (ADR-027, diseño §9.3) */
  Optional<DeploymentTarget> courseEvaluator(UUID courseId);

  /** @return every non-archived candidate model, in slot order */
  List<Candidate> candidates();

  /** @param deploymentId deployment to read, candidate or not
   * @return the model with its provider data, if it exists */
  Optional<Candidate> deployment(UUID deploymentId);

  /** @param owner teacher who owns the personal keys
   * @return chat models of the teacher's active keys in this organization */
  default List<Candidate> personalKeyModels(UUID owner) {
    return List.of();
  }

  /** @param goldenSetVersionId selected Golden Set
   * @return number of published cases */
  int countCases(UUID goldenSetVersionId);

  /** @param courseId course scope
   * @param draftId draft identifier
   * @return existing draft run */
  Optional<CalibrationDraftRun> find(UUID courseId, UUID draftId);

  /** @param courseId course scope
   * @param draftId draft identifier
   * @param target selected rubric, Golden Set and deployment
   * @param idempotencyKey request key
   * @param actorId delegated user
   * @return the queued run */
  CalibrationDraftRun create(UUID courseId, UUID draftId, RunTarget target,
      UUID idempotencyKey, UUID actorId);

  /** Liga la corrida de un borrador de desafío a ese desafío (alcance CHALLENGE).
   * @param runId corrida
   * @param courseId curso
   * @param challengeId desafío
   * @param draftId borrador
   * @param actorId docente */
  void registerChallengeRun(UUID runId, UUID courseId, UUID challengeId, UUID draftId, UUID actorId);

  /** @param runId run to update
   * @param snapshotId effective profile snapshot */
  void bindEffectiveProfile(UUID runId, UUID snapshotId);

  /** @param runId run to snapshot */
  void snapshot(UUID runId);

  /** @param runId queued run
   * @param courseId course scope
   * @param draftId originating draft
   * @param actor trusted caller */
  void recordQueued(UUID runId, UUID courseId, UUID draftId, CallerIdentity actor);

  /** Selected deployment.
   * @param id deployment identifier
   */
  record DeploymentTarget(UUID id) { }

  /** Candidate model a teacher may pick to calibrate with.
   * @param id deployment identifier
   * @param providerKey provider key
   * @param credentialName visible credential name
   * @param modelId model identifier at the provider
   * @param candidateSlot candidate slot */
  record Candidate(UUID id, String providerKey, String credentialName, String modelId, Integer candidateSlot) { }

  /** Run resource selection.
   * @param rubricVersionId selected rubric
   * @param goldenSetVersionId selected Golden Set
   * @param deploymentId selected deployment
   */
  record RunTarget(UUID rubricVersionId, UUID goldenSetVersionId, UUID deploymentId) { }
}
