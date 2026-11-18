package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Course owned rubric pack persistence operations. */
public interface CourseRubricPackPort {
  /** @param courseId course owner
   * @return active packs
   */
  List<PackVersion> list(UUID courseId);

  /** @param courseId course owner
   * @param name requested family name
   * @return true if an active course family already has that name
   */
  boolean nameTaken(UUID courseId, String name);

  /** Marks the pack family as the own rubric of a challenge: it stays a course
   * family but is left out of {@link #list(UUID)}.
   * @param courseId course owner
   * @param versionId version of the newly created pack
   * @param challengeId challenge that owns the rubric
   * @return whether the family was marked
   */
  boolean ownByChallenge(UUID courseId, UUID versionId, UUID challengeId);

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

  /** Logical retirement of the family and of the test cases prepared only for it.
   * @param courseId course owner
   * @param versionId family member to retire
   * @param actorId retiree
   * @return false when it is not the course's, already retired or in use
   */
  boolean retire(UUID courseId, UUID versionId, UUID actorId);

  record PackVersion(UUID id, UUID familyId, int version, String name, String state,
      long revision, List<DimensionCustomInput> dimensions) { }
}
