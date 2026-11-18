package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** @param identity run identity
 * @param runProgress state and progress
 * @param targets rubric, golden set, model
 * @param metrics final metrics
 * @param audit audit fields
 * @param skillsOutdated true si cambiaron las skills */
public record CalibrationRunView(
    Identity identity,
    Progress runProgress,
    Targets targets,
    Metrics metrics,
    Audit audit,
    Boolean skillsOutdated) {

  /** @param identityParam run identity
   * @param progressParam run state and progress
   * @param targetsParam selected rubric, Golden Set and deployment
   * @param metricsParam final metrics
   * @param auditParam run audit fields */
  public CalibrationRunView(Identity identityParam, Progress progressParam,
      Targets targetsParam, Metrics metricsParam, Audit auditParam) {
    this(identityParam, progressParam, targetsParam, metricsParam, auditParam, null);
  }

  /** @param outdated si las skills del curso cambiaron desde la calibración
   * @return la misma corrida marcada como desactualizada, o sin marca */
  public CalibrationRunView withSkillsOutdated(boolean outdated) {
    return new CalibrationRunView(identity, runProgress, targets, metrics, audit,
        outdated ? Boolean.TRUE : null);
  }

  /** @param id run identifier
   * @param courseId owning course, or null
   * @param stage COURSE or PLATFORM
   * @param draftId draft the run came from, or null
   * @param parentRunId original run of a score correction, or null */
  public record Identity(UUID id, UUID courseId, String stage, UUID draftId, UUID parentRunId) {
    /** @param idParam run identifier
     * @param courseIdParam owning course, or null
     * @param stageParam COURSE or PLATFORM */
    public Identity(UUID idParam, UUID courseIdParam, String stageParam) {
      this(idParam, courseIdParam, stageParam, null, null);
    }
  }

  /** @param state run state
   * @param progress completion percentage */
  public record Progress(String state, int progress) { }

  /** @param rubricVersionId calibrated rubric
   * @param goldenSetVersionId calibrated Golden Set
   * @param modelDeploymentId calibrated deployment */
  public record Targets(UUID rubricVersionId, UUID goldenSetVersionId, UUID modelDeploymentId) { }

  /** @param maeFinal final mean absolute error, or null
   * @param maxIndividualError maximum individual error, or null */
  public record Metrics(BigDecimal maeFinal, Integer maxIndividualError) { }

  /** @param reason run reason
   * @param createdAt creation moment
   * @param finishedAt completion moment, or null
   * @param failureCode failure code, or null
   * @param failureDetail failure detail, or null
   * @param expirationReason expiration reason, or null */
  public record Audit(
      String reason, Instant createdAt, Instant finishedAt, String failureCode,
      String failureDetail, String expirationReason) { }

  /** @param idParam run identifier
   * @param stateParam run state
   * @param progressParam completion percentage */
  public CalibrationRunView(UUID idParam, String stateParam, int progressParam) {
    this(
        new Identity(idParam, null, "COURSE"),
        new Progress(stateParam, progressParam),
        new Targets(null, null, null),
        new Metrics(null, null),
        new Audit("MANUAL", Instant.now(), null, null, null, null),
        null);
  }

  /** @return run identifier */
  public UUID id() {
    return identity.id();
  }

  /** @return owning course, or null */
  public UUID courseId() {
    return identity.courseId();
  }

  /** @return draft the run came from, or null */
  public UUID draftId() {
    return identity.draftId();
  }

  /** @return original run of a score correction, or null */
  public UUID parentRunId() {
    return identity.parentRunId();
  }

  /** @return COURSE or PLATFORM */
  public String stage() {
    return identity.stage();
  }

  /** @return run state */
  public String state() {
    return runProgress.state();
  }

  /** @return completion percentage */
  public int progress() {
    return runProgress.progress();
  }

  /** @return calibrated rubric */
  public UUID rubricVersionId() {
    return targets.rubricVersionId();
  }

  /** @return calibrated Golden Set */
  public UUID goldenSetVersionId() {
    return targets.goldenSetVersionId();
  }

  /** @return calibrated deployment */
  public UUID modelDeploymentId() {
    return targets.modelDeploymentId();
  }

  /** @return final mean absolute error, or null */
  public BigDecimal maeFinal() {
    return metrics.maeFinal();
  }

  /** @return maximum individual error, or null */
  public Integer maxIndividualError() {
    return metrics.maxIndividualError();
  }

  /** @return run reason */
  public String reason() {
    return audit.reason();
  }

  /** @return creation moment */
  public Instant createdAt() {
    return audit.createdAt();
  }

  /** @return completion moment, or null */
  public Instant finishedAt() {
    return audit.finishedAt();
  }

  /** @return failure code, or null */
  public String failureCode() {
    return audit.failureCode();
  }

  /** @return failure detail, or null */
  public String failureDetail() {
    return audit.failureDetail();
  }

  /** @return expiration reason, or null */
  public String expirationReason() {
    return audit.expirationReason();
  }
}
