package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationProfileSnapshotAssembler.CanonicalProfile;
import java.util.UUID;

/** Persists immutable rubric profile snapshots used by attempt evaluation. */
public interface EvaluationProfileSnapshotPort {
  /** @param rubricVersionId rubric version
   * @return published rubric family scope and kind */
  RubricIdentity readRubricIdentity(UUID rubricVersionId);

  /** @param courseId cohort scope
   * @param profile canonical profile
   * @return persisted profile identifier */
  UUID persist(UUID courseId, CanonicalProfile profile);

  /** Published rubric classification needed to capture a profile snapshot.
   * @param familyScope scope owning the rubric family
   * @param rubricKind kind of rubric being evaluated */
  record RubricIdentity(String familyScope, String rubricKind) { }
}
