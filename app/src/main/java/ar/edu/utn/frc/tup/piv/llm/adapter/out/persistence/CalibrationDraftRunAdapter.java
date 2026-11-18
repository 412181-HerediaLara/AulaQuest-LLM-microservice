package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Adapts draft run operations to owned persistence repositories. */
@Component
public final class CalibrationDraftRunAdapter implements CalibrationDraftRunPort {
  /** Durable run access. */
  private final CalibrationRunRepository runs;
  /** Published Golden Set access. */
  private final CourseGoldenSetRepository goldenSets;
  /** Active deployment access. */
  private final ProviderCredentialRepository deployments;
  /** Reproducibility artifact access. */
  private final CalibrationReproducibilityRepository artifacts;
  /** Audit event access. */
  private final AuditRepository audit;
  /** Evaluator chosen by each course (ADR-027, diseño §9.3). */
  private final CourseEvaluatorCalibrationService courseEvaluators;

  /** @param runsParam durable runs
   * @param goldenSetsParam published Golden Sets
   * @param deploymentsParam active deployments
   * @param artifactsParam reproducibility artifacts
   * @param auditParam audit events
   * @param courseEvaluatorsParam evaluator chosen by each course */
  public CalibrationDraftRunAdapter(CalibrationRunRepository runsParam,
      CourseGoldenSetRepository goldenSetsParam, ProviderCredentialRepository deploymentsParam,
      CalibrationReproducibilityRepository artifactsParam, AuditRepository auditParam,
      CourseEvaluatorCalibrationService courseEvaluatorsParam) {
    this.runs = runsParam;
    this.goldenSets = goldenSetsParam;
    this.deployments = deploymentsParam;
    this.artifacts = artifactsParam;
    this.audit = auditParam;
    this.courseEvaluators = courseEvaluatorsParam;
  }

  @Override
  public Optional<DeploymentTarget> calibrationTarget() {
    return deployments.calibrationTarget().map(deployment -> new DeploymentTarget(deployment.id()));
  }

  @Override
  public Optional<DeploymentTarget> activeEvaluator(UUID courseId) {
    return deployments.activeCandidate(courseId).map(deployment -> new DeploymentTarget(deployment.id()));
  }

  @Override
  public List<Candidate> candidates() {
    return deployments.deployments().stream()
        .map(d -> new Candidate(d.id(), d.providerKey(), d.credentialName(), d.modelId(), d.candidateSlot()))
        .toList();
  }

  @Override
  public List<Candidate> personalKeyModels(UUID owner) {
    return deployments.personalDeployments(owner).stream()
        .map(d -> new Candidate(d.id(), d.providerKey(), d.credentialName(), d.modelId(), null)).toList();
  }

  @Override
  public Optional<Candidate> deployment(UUID deploymentId) {
    return deployments.runtimeDeployment(deploymentId)
        .map(d -> new Candidate(d.id(), d.providerKey(), d.credentialName(), d.modelId(), d.candidateSlot()));
  }

  @Override
  public Optional<DeploymentTarget> courseEvaluator(UUID courseId) {
    return courseEvaluators.courseEvaluator(courseId).map(DeploymentTarget::new);
  }

  @Override
  public int countCases(UUID goldenSetVersionId) {
    return goldenSets.countCases(goldenSetVersionId);
  }

  @Override
  public Optional<CalibrationDraftRun> find(UUID courseId, UUID draftId) {
    return runs.findByCourseAndDraft(courseId, draftId).map(CalibrationDraftRunAdapter::toModel);
  }

  @Override
  public CalibrationDraftRun create(UUID courseId, UUID draftId, RunTarget target,
      UUID idempotencyKey, UUID actorId) {
    var persistenceTarget = new CalibrationRunRepository.CalibrationTarget(
        target.rubricVersionId(), target.goldenSetVersionId(), target.deploymentId());
    return toModel(runs.createDraftRun(courseId, draftId, persistenceTarget, idempotencyKey, actorId));
  }

  @Override
  public void registerChallengeRun(UUID runId, UUID courseId, UUID challengeId, UUID draftId, UUID actorId) {
    runs.registerChallengeRun(runId, courseId, challengeId, draftId, actorId);
  }

  @Override
  public void bindEffectiveProfile(UUID runId, UUID snapshotId) {
    runs.bindEffectiveProfile(runId, snapshotId);
  }

  @Override
  public void snapshot(UUID runId) {
    artifacts.snapshot(runId, new ObjectMapper().createObjectNode().put("source", "CALIBRATION_DRAFT"), "");
  }

  @Override
  public void recordQueued(UUID runId, UUID courseId, UUID draftId, CallerIdentity actor) {
    audit.record("calibration.queued", "calibration-run", runId, actor,
        "{\"courseId\":\"" + courseId + "\",\"draftId\":\"" + draftId + "\"}");
  }

  private static CalibrationDraftRun toModel(CalibrationRunRepository.Run run) {
    return new CalibrationDraftRun(run.id(), run.courseId(), run.stage(), run.state(), run.progress(),
        run.rubricVersionId(), run.goldenSetVersionId(), run.modelDeploymentId(), run.maeFinal(),
        run.maxIndividualError(), run.reason(), run.createdAt(), run.finishedAt(), run.failureCode(),
        run.failureDetail(), run.expirationReason());
  }
}
