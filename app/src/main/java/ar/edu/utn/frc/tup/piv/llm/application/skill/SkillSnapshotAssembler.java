package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;

/** Materializes an immutable, ordered skill snapshot before evaluation. */
@Service
public class SkillSnapshotAssembler {
  /** Exact version lookup. */
  private final SkillVersionPort versions;
  /** Immutable snapshot persistence. */
  private final SkillSnapshotPort snapshots;
  /** Usage audit persistence. */
  private final SkillUsagePort usages;

  /** @param versionsParam exact version lookup
   * @param snapshotsParam immutable snapshot persistence
   * @param usagesParam usage audit persistence */
  @Autowired
  public SkillSnapshotAssembler(SkillVersionPort versionsParam, SkillSnapshotPort snapshotsParam,
      SkillUsagePort usagesParam) {
    this.versions = versionsParam;
    this.snapshots = snapshotsParam;
    this.usages = usagesParam;
  }

  /** Convenience constructor for callers that do not need usage auditing.
   * @param versionsParam exact version lookup
   * @param snapshotsParam immutable snapshot persistence
   */
  public SkillSnapshotAssembler(SkillVersionPort versionsParam, SkillSnapshotPort snapshotsParam) {
    this(versionsParam, snapshotsParam, usage -> { });
  }

  /** @param calibrationRunId calibration run
   * @param courseId course partition
   * @param selections selected versions
   * @param requestId correlation id
   * @param traceparent trace context
   * @return immutable snapshots */
  @Transactional
  public List<SkillSnapshot> assemble(UUID calibrationRunId, UUID courseId,
      List<Selection> selections, String requestId, String traceparent) {
    if (calibrationRunId == null || courseId == null || selections == null || selections.isEmpty()) {
      throw new SkillManagementService.SkillRequestInvalidException(
          "La corrida, el curso y las skills son obligatorios");
    }
    List<SkillSnapshot> result = new java.util.ArrayList<>();
    for (int index = 0; index < selections.size(); index++) {
      Selection selection = selections.get(index);
      SkillVersion version = resolveVersion(selection);
      ensureUsable(version);
      SkillSnapshot snapshot = saveSnapshot(calibrationRunId, selection, version, index);
      recordUsage(courseId, calibrationRunId, selection, version, snapshot, requestId, traceparent);
      result.add(snapshot);
    }
    return List.copyOf(result);
  }

  private SkillVersion resolveVersion(Selection selection) {
    return versions.findVersion(selection.skillVersionId())
        .orElseThrow(() -> new SkillManagementService.SkillNotFoundException(
            "SKILL_VERSION_NOT_FOUND"));
  }

  private void ensureUsable(SkillVersion version) {
    if (!SkillStateMachine.canUse(version.state())) {
      throw new SkillManagementService.SkillSemanticValidationException(
          "La versión no está disponible para evaluación");
    }
  }

  private SkillSnapshot saveSnapshot(UUID calibrationRunId, Selection selection,
      SkillVersion version, int index) {
    return snapshots.saveSnapshot(new SkillSnapshot(
        UUID.randomUUID(), calibrationRunId, version.skillVersionId(), selection.skillKey(),
        version.versionNumber(), selection.displayName(), version.contentMarkdown(),
        version.contentHash(), index, Instant.now()));
  }

  private void recordUsage(UUID courseId, UUID calibrationRunId, Selection selection,
      SkillVersion version, SkillSnapshot snapshot, String requestId, String traceparent) {
    usages.recordUsage(new SkillUsagePort.Usage(
        version.skillVersionId(), courseId, selection.challengeId(), calibrationRunId, null,
        "CALIBRATION", snapshot.contentHash(), snapshot.capturedAt(), requestId, traceparent));
  }

  /** Selected version plus historical labels captured at assembly time.
   * @param skillVersionId exact version
   * @param skillKey compatibility key
   * @param displayName historical name
   * @param challengeId optional challenge
   */
  public record Selection(UUID skillVersionId, String skillKey, String displayName,
                          UUID challengeId) {
  /** Compatibility constructor for course-level selections.
   * @param skillVersionIdParam exact version
   * @param skillKeyParam compatibility key
   * @param displayNameParam historical name
   */
  public Selection(UUID skillVersionIdParam, String skillKeyParam, String displayNameParam) {
      this(skillVersionIdParam, skillKeyParam, displayNameParam, null);
  }
  }
}
