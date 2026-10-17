package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CompiledEffectiveEvaluationProfile;
import java.util.UUID;

/** Stores a compiled profile in the V71 evaluation_profile_snapshots table. */
public interface EffectiveProfileSnapshotPort {
  /** Persist the immutable profile before queue insertion.
   * @param profile canonical profile
   * @param courseId course/cohort partition
   * @param requestId request correlation id
   * @param traceparent W3C trace context
   * @return persisted snapshot id */
  UUID save(CompiledEffectiveEvaluationProfile profile, UUID courseId,
      String requestId, String traceparent);
}
