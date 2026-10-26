package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Golden Set operations needed by course rubric packs. */
public interface GoldenSetRubricPackPort {
  /** @param courseId course owner
   * @param versionId selected Golden Set
   * @return selected set state
   */
  Optional<GoldenSet> find(UUID courseId, UUID versionId);

  /** @param versionId Golden Set version
   * @param dimensionKeys required rubric keys
   * @return whether every case has a valid reference score
   */
  boolean hasCompleteReferenceScores(UUID versionId, List<String> dimensionKeys);

  /** @param courseId course owner
   * @param publishedVersionId source Golden Set
   * @param actorId creator
   * @param rubricVersionId pack version
   * @param dimensionKeys stamped rubric keys
   * @return prepared draft if source remains eligible
   */
  Optional<CourseGoldenSetVersion> createNextDraft(UUID courseId, UUID publishedVersionId,
      UUID actorId, UUID rubricVersionId, List<String> dimensionKeys);

  /** Selected Golden Set state.
   * @param id Golden Set identifier
   * @param state lifecycle state
   */
  record GoldenSet(UUID id, String state) { }
}
