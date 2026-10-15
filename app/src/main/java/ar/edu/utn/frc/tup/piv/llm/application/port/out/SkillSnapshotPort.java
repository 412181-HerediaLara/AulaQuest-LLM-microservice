package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import java.util.List;
import java.util.UUID;

/** Persistence boundary for calibration-time skill snapshots. */
public interface SkillSnapshotPort {
  /** @param snapshot immutable snapshot to persist
   * @return persisted snapshot
   */
  SkillSnapshot saveSnapshot(SkillSnapshot snapshot);

  /** @param calibrationRunId calibration run identifier
   * @return snapshots in execution order
   */
  List<SkillSnapshot> findSnapshots(UUID calibrationRunId);
}
