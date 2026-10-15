package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ChallengeOverlayRow;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persiste borradores, dimensiones y publicación de overlays por desafío. */
public interface ChallengeRubricOverlayPort {
  /** Lists rubric versions attached to a challenge.
   * @param courseId owning course
   * @param challengeId target challenge
   * @return versions attached to the challenge */
  List<RubricVersion> listByChallenge(UUID courseId, UUID challengeId);

  /** Finds active challenge overlays in a course.
   * @param courseId owning course
   * @return active overlays paired with challenge identifiers */
  List<ChallengeOverlayRow> findOverlaysByCourse(UUID courseId);

  /** Finds a challenge version by its identifiers.
   * @param courseId owning course
   * @param challengeId target challenge
   * @param versionId requested version
   * @return version when it belongs to the challenge */
  Optional<RubricVersion> findChallenge(UUID courseId, UUID challengeId, UUID versionId);

  /** Finds a course rubric version.
   * @param courseId owning course
   * @param versionId requested version
   * @return version when present */
  Optional<RubricVersion> find(UUID courseId, UUID versionId);

  /** @param courseId owning course
   * @param challengeId target challenge
   * @param name draft name
   * @param baselineVersionId baseline version
   * @param actorId creating actor
   * @return created draft when successful */
  Optional<RubricVersion> createDraftForChallenge(
      UUID courseId, UUID challengeId, String name, UUID baselineVersionId, UUID actorId);

  /** Advances the revision when the expected revision matches.
   * @param courseId owning course
   * @param challengeId target challenge
   * @param versionId target version
   * @param expectedRevision expected current revision
   * @return whether the revision advanced */
  boolean advanceChallengeRevision(
      UUID courseId, UUID challengeId, UUID versionId, long expectedRevision);

  /** Updates the name of a challenge rubric version.
   * @param courseId owning course
   * @param challengeId target challenge
   * @param versionId target version
   * @param name new name */
  void updateChallengeVersionName(UUID courseId, UUID challengeId, UUID versionId, String name);

  /** Updates the prompt of a challenge rubric version.
   * @param courseId owning course
   * @param challengeId target challenge
   * @param versionId target version
   * @param prompt new prompt */
  void updateChallengePrompt(UUID courseId, UUID challengeId, UUID versionId, String prompt);

  /** Replaces custom dimensions for a rubric version.
   * @param versionId target version
   * @param dimensions replacement dimensions */
  void replaceChallengeCustomDimensions(UUID versionId, List<DimensionCustomInput> dimensions);

  /** Publishes a challenge draft when its revision is current.
   * @param courseId owning course
   * @param challengeId target challenge
   * @param versionId target version
   * @return whether the draft was published */
  boolean publishChallengeDraft(UUID courseId, UUID challengeId, UUID versionId);

  /** Creates the next draft from a published challenge version.
   * @param courseId owning course
   * @param challengeId target challenge
   * @param publishedVersionId source version
   * @param actorId creating actor
   * @return created draft when successful */
  Optional<RubricVersion> createNextChallengeDraft(
      UUID courseId, UUID challengeId, UUID publishedVersionId, UUID actorId);

  /** Finds the baseline version associated with a challenge draft.
   * @param versionId challenge draft version
   * @return baseline version identifier */
  UUID baselineVersionIdOf(UUID versionId);

  /** Lists custom dimensions for a challenge rubric.
   * @param versionId rubric version
   * @return configured dimensions */
  List<DimensionCustomInput> challengeCustomDimensions(UUID versionId);

  /** Returns the rubric kind for a version.
   * @param versionId rubric version
   * @return rubric kind */
  String rubricKindOf(UUID versionId);

  /** Returns the configured user prompt for a version.
   * @param versionId rubric version
   * @return configured user prompt */
  String userPromptOf(UUID versionId);
}
