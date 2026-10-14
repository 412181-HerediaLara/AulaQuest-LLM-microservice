package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Course owned rubric pack persistence operations. */
@SuppressWarnings("PMD.CommentSize")
public interface CourseRubricPackPort {
  /** @param courseId course owner
   * @return active packs
   */
  List<PackVersion> list(UUID courseId);

  /** @param courseId course owner
   * @param versionId requested version
   * @return course pack if found
   */
  Optional<PackVersion> find(UUID courseId, UUID versionId);

  /** @param courseId course owner
   * @param name display name
   * @param dimensions configured dimensions
   * @param actorId creator
   * @return created draft
   */
  PackVersion create(UUID courseId, String name, List<DimensionCustomInput> dimensions, UUID actorId);

  /** @param courseId course owner
   * @param versionId version to update
   * @param revision expected revision
   * @param name display name
   * @param dimensions configured dimensions
   * @return whether the draft was updated
   */
  boolean update(UUID courseId, UUID versionId, long revision, String name,
      List<DimensionCustomInput> dimensions);

  /** @param courseId course owner
   * @param versionId version to publish
   * @return whether publication succeeded
   */
  boolean publish(UUID courseId, UUID versionId);

  /** @param courseId course owner
   * @param versionId published version
   * @param actorId creator
   * @return next draft version if source is published
   */
  Optional<PackVersion> createNext(UUID courseId, UUID versionId, UUID actorId);

  /** @param courseId course owner
   * @param versionId family member to retire
   * @param actorId retiree
   * @return whether retirement succeeded
   */
  boolean retireUnused(UUID courseId, UUID versionId, UUID actorId);

  /** Stored pack version.
   * @param id version identifier
   * @param familyId family identifier
   * @param version version number
   * @param name display name
   * @param state lifecycle state
   * @param revision optimistic-lock revision
   * @param dimensions configured dimensions
   */
  @SuppressWarnings("PMD.CommentSize")
  record PackVersion(UUID id, UUID familyId, int version, String name, String state,
      long revision, List<DimensionCustomInput> dimensions) { }
}
