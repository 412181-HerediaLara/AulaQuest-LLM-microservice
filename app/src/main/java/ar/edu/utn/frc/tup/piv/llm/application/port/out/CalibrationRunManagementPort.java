package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTarget;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationStabilityGroup;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence of calibration runs for course-scoped use cases. */
public interface CalibrationRunManagementPort {
  /** @param courseId owning course
   * @param target selected rubric, Golden Set and deployment
   * @param idempotencyKey request key
   * @param actorId delegated user
   * @param seeds stability seeds
   * @return queued runs of the stability group */
  List<CalibrationRunView> createStability(UUID courseId, CalibrationRunTarget target,
      UUID idempotencyKey, UUID actorId, List<Long> seeds);

  /** @param courseId owning course
   * @param runId run to load
   * @return run when it belongs to the course */
  Optional<CalibrationRunView> find(UUID courseId, UUID runId);

  /** @param courseId owning course
   * @return runs of the course */
  List<CalibrationRunView> list(UUID courseId);

  /** @param courseId owning course
   * @return stability groups of the course */
  List<CalibrationStabilityGroup> stabilityGroups(UUID courseId);

  /** @param query course, page coordinates and optional run filter
   * @return filtered groups and pagination metadata */
  StabilityGroupsResult stabilityGroups(StabilityGroupsQuery query);

  /** @param courseId owning course
   * @param page zero-based page number
   * @param size bounded page size
   * @param runId optional run that belongs to the desired group */
  record StabilityGroupsQuery(UUID courseId, int page, int size, UUID runId) { }

  /** @param items groups on the requested page
   * @param total number of matching groups
   * @param hasRunning whether any matching group is still running */
  record StabilityGroupsResult(List<CalibrationStabilityGroup> items, long total, boolean hasRunning) { }

  /** @param runId run to bind
   * @param snapshotId effective profile snapshot */
  void bindEffectiveProfile(UUID runId, UUID snapshotId);
}
