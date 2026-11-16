package ar.edu.utn.frc.tup.piv.llm.application.port.in;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.util.List;
import java.util.UUID;

/** Input boundary for versioned skill management. */
public interface SkillManagementUseCase {
  /** Creates an artifact and its first immutable version.
   * @param command creation data
   * @return created version projection
   */
  Result create(CreateCommand command);

  /** Creates an additional immutable content version.
   * @param command version data
   * @return created version projection
   */
  Result createVersion(CreateVersionCommand command);

  /** Changes metadata without creating a content version.
   * @param command metadata data
   * @return updated projection
   */
  Result updateMetadata(UpdateMetadataCommand command);

  /** Applies a validated lifecycle transition.
   * @param command transition data
   * @return transitioned projection
   */
  Result transition(TransitionCommand command);

  /** Returns an exact version or fails with a safe not-found error.
   * @param skillVersionId immutable version identifier
   * @return version projection
   */
  Result content(UUID skillVersionId);

  /** Lists immutable versions in a skill family.
   * @param skillKey compatibility key
   * @return immutable version projections
   */
  List<Result> versions(String skillKey);

  /** Attaches an exact version to a course/challenge scope.
   * @param command attachment data
   * @return attached version projections
   */
  List<Result> attach(AttachmentCommand command);

  /** Pins an exact immutable version for a caller.
   * @param command favorite data
   */
  void favorite(FavoriteCommand command);

  /** Removes an exact immutable version favorite for a caller.
   * @param command favorite data
   */
  void unfavorite(FavoriteCommand command);

  /** Migrates a legacy favorite to an explicitly selected version.
   * @param command migration data
   */
  void migrateFavorite(FavoriteMigrationCommand command);

  /** Persists an explicit replacement selection.
   * @param command replacement data
   * @return replacement version projection
   */
  Result replace(ReplacementCommand command);

  record CreateCommand(
      String skillKey,
      String name,
      String description,
      String visibility,
      String contentMarkdown,
      UUID actorId,
      UUID courseId) { }

  record CreateVersionCommand(
      String skillKey,
      String contentMarkdown,
      Integer versionNumber,
      UUID actorId,
      UUID courseId) { }

  record UpdateMetadataCommand(
      String skillKey,
      String name,
      String description,
      String visibility,
      UUID actorId,
      String ifMatch) { }

  record TransitionCommand(
      UUID skillVersionId,
      SkillState target,
      String reason,
      UUID actorId,
      String requestId,
      String traceparent) {
    /** Compatibility constructor without explicit tracing context.
     * @param skillVersionIdParam immutable version identifier
     * @param targetParam target lifecycle state
     * @param reasonParam safe reason code
     * @param actorIdParam actor identifier
     */
    public TransitionCommand(UUID skillVersionIdParam, SkillState targetParam, String reasonParam,
        UUID actorIdParam) {
      this(skillVersionIdParam, targetParam, reasonParam, actorIdParam, null, null);
    }
  }

  record AttachmentCommand(
      UUID courseId,
      UUID challengeId,
      List<UUID> skillVersionIds,
      UUID actorId) { }

  /** Favorite command with optional request correlation.
   * @param userId caller
   * @param skillVersionId exact version
   * @param requestId request correlation
   * @param traceparent W3C trace context
   */
  record FavoriteCommand(UUID userId, UUID skillVersionId, String requestId, String traceparent) {
    /** Compatibility constructor without correlation metadata.
     * @param userIdParam caller
     * @param skillVersionIdParam exact version
     */
    public FavoriteCommand(UUID userIdParam, UUID skillVersionIdParam) {
      this(userIdParam, skillVersionIdParam, null, null);
    }
  }

  record FavoriteMigrationCommand(String skillKey, UUID userId, UUID fromSkillVersionId,
                                  UUID toSkillVersionId) { }

  record ReplacementCommand(UUID failedRunId, UUID oldSkillVersionId,
                            UUID replacementSkillVersionId, UUID actorId) { }

  record Result(
      UUID skillVersionId,
      UUID artifactId,
      String skillKey,
      String name,
      String description,
      int version,
      String contentMarkdown,
      String contentHash,
      SkillState state,
      UUID courseId,
      boolean recalibrationRequired) {
    /** Proyección sin aviso de recalibración.
     * @param skillVersionId versión
     * @param artifactId familia
     * @param skillKey clave de compatibilidad
     * @param name nombre
     * @param description descripción
     * @param version número de versión
     * @param contentMarkdown contenido
     * @param contentHash huella del contenido
     * @param state estado
     * @param courseId curso/cohorte */
    public Result(
        UUID skillVersionId, UUID artifactId, String skillKey, String name, String description,
        int version, String contentMarkdown, String contentHash, SkillState state, UUID courseId) {
      this(skillVersionId, artifactId, skillKey, name, description, version, contentMarkdown,
          contentHash, state, courseId, false);
    }

    /** @param value true si la versión exige recalibrar la calibración vigente
     * @return la misma proyección con el aviso indicado */
    public Result withRecalibrationRequired(boolean value) {
      return new Result(skillVersionId, artifactId, skillKey, name, description, version,
          contentMarkdown, contentHash, state, courseId, value);
    }

    /** @param version domain version
     * @param key compatibility key
     * @param nameParam display name
     * @param descriptionParam metadata description
     * @param courseIdParam course/cohort partition
     * @return application projection */
    public static Result from(
        SkillVersion version, String key, String nameParam, String descriptionParam,
        UUID courseIdParam) {
      return new Result(
          version.skillVersionId(), version.artifactId(), key, nameParam, descriptionParam,
          version.versionNumber(), version.contentMarkdown(), version.contentHash(),
          version.state(), courseIdParam, false);
    }
  }
}
