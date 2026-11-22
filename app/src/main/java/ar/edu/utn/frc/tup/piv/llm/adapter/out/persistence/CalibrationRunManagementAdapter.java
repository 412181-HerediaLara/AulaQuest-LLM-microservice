package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTarget;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationStabilityGroup;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunManagementPort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Adapts calibration run persistence to the management application port. */
@Component
public final class CalibrationRunManagementAdapter implements CalibrationRunManagementPort {
  /** Repositorio de corridas de calibración. */
  private final CalibrationRunRepository runs;

  /** @param runsParam repositorio de corridas de calibración */
  public CalibrationRunManagementAdapter(CalibrationRunRepository runsParam) {
    this.runs = runsParam;
  }

  @Override
  public List<CalibrationRunView> createStability(
      UUID courseId, CalibrationRunTarget target, UUID idempotencyKey, UUID actorId,
      List<Long> seeds) {
    var adapterTarget = new CalibrationRunRepository.CalibrationTarget(
        target.rubricVersionId(), target.goldenSetVersionId(), target.modelDeploymentId());
    return runs.createStability(courseId, adapterTarget, idempotencyKey, actorId, seeds)
        .stream().map(this::toView).toList();
  }

  @Override
  public Optional<CalibrationRunView> find(UUID courseId, UUID runId) {
    return runs.find(courseId, runId).map(this::toView);
  }

  @Override
  public List<CalibrationRunView> list(UUID courseId) {
    return runs.list(courseId).stream().map(this::toView).toList();
  }

  @Override
  public List<CalibrationStabilityGroup> stabilityGroups(UUID courseId) {
    return runs.stabilityGroups(courseId).stream().map(this::toGroup).toList();
  }

  @Override
  public StabilityGroupsResult stabilityGroups(StabilityGroupsQuery query) {
    var result = runs.stabilityGroups(query);
    return new StabilityGroupsResult(result.items().stream().map(this::toGroup).toList(),
        result.total(), result.hasRunning());
  }

  @Override
  public void bindEffectiveProfile(UUID runId, UUID snapshotId) {
    runs.bindEffectiveProfile(runId, snapshotId);
  }

  private CalibrationRunView toView(CalibrationRunRepository.Run run) {
    return new CalibrationRunView(
        new CalibrationRunView.Identity(run.id(), run.courseId(), run.stage()),
        new CalibrationRunView.Progress(run.state(), run.progress()),
        new CalibrationRunView.Targets(
            run.rubricVersionId(), run.goldenSetVersionId(), run.modelDeploymentId()),
        new CalibrationRunView.Metrics(run.maeFinal(), run.maxIndividualError()),
        new CalibrationRunView.Audit(
            run.reason(), run.createdAt(), run.finishedAt(), run.failureCode(),
            run.failureDetail(), run.expirationReason()));
  }

  private CalibrationStabilityGroup toGroup(CalibrationRunRepository.StabilityGroup group) {
    return new CalibrationStabilityGroup(
        group.id(), group.state(), group.maeSpread(), group.createdAt(), group.finishedAt(),
        group.runs().stream().map(this::toView).toList());
  }
}
