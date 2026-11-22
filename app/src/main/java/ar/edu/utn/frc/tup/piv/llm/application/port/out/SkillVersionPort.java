package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for immutable skill artifacts and versions. */
public interface SkillVersionPort {
  /** @param skillKey compatibility key
   * @return artifact when present
   */
  Optional<SkillArtifact> findArtifact(String skillKey);

  /**
   * @param skillKey clave de la skill
   * @return si la clave está tomada en todo el servicio, también por otra
   *     organización
   */
  boolean keyInUse(String skillKey);

  /** @param skillVersionId immutable version identifier
   * @return version when present
   */
  Optional<SkillVersion> findVersion(UUID skillVersionId);

  /** @param skillVersionId immutable version identifier
   * @return owning artifact when present
   */
  default Optional<SkillArtifact> findArtifactByVersion(UUID skillVersionId) {
    return Optional.empty();
  }

  /** Version metadata projection used by catalog and clone use cases.
   * @param skillVersionId version identifier
   * @return metadata when present */
  default Optional<SkillVersionWithMetadata> findVersionWithMetadata(UUID skillVersionId) {
    return findVersion(skillVersionId).map(version -> new SkillVersionWithMetadata(
        version, null, null, null, version.createdByUserId()));
  }

  /** @param skillKey compatibility key
   * @param versionNumber family version number
   * @return version when present
   */
  Optional<SkillVersion> findVersion(String skillKey, int versionNumber);

  /** @param skillKey compatibility key
   * @return every immutable version in family order
   */
  List<SkillVersion> findVersions(String skillKey);

  /** @param skillKey compatibility key
   * @return most recent immutable version when present
   */
  default Optional<SkillVersion> findLatestVersion(String skillKey) {
    return findVersions(skillKey).stream()
        .max(java.util.Comparator.comparingInt(SkillVersion::versionNumber));
  }

  /** Serializes version allocation for one family inside the current transaction.
   * @param skillKey family to lock
   */
  default void lockVersionFamily(String skillKey) {
    // In-memory adapters have no concurrent database writers.
  }

  /** @param skillKey compatibility key
   * @return metadata kept by the V44 compatibility projection
   */
  default Optional<SkillMetadata> findMetadata(String skillKey) {
    return Optional.empty();
  }

  /** @param skillKey compatibility key
   * @return course scopes associated with the skill's latest catalog versions */
  default List<UUID> findCatalogCourseIds(String skillKey) {
    return List.of();
  }

  /** Persists metadata without creating a content version.
   * @param skillKey compatibility key
   * @param metadata new metadata
   * @return persisted metadata
   */
  default Optional<SkillMetadata> updateMetadata(String skillKey, SkillMetadata metadata) {
    return Optional.of(metadata);
  }

  /** @param artifact artifact to persist
   * @return persisted artifact
   */
  SkillArtifact saveArtifact(SkillArtifact artifact);

  /** @param version immutable version to persist
   * @return persisted version
   */
  SkillVersion saveVersion(SkillVersion version);

  /** Indica si la skill está adjunta activa a algún curso con calibración vigente:
   * una versión nueva de esa skill exige recalibrar para evaluar con ella.
   * @param artifactId familia de la skill
   * @return true si hay un adjunto activo de curso con calibración activa */
  boolean hasCalibratedAttachment(UUID artifactId);

  /** Persists a lifecycle transition and its audit fact.
   * @param transition transition data
   * @return current version after transition
   */
  default Optional<SkillVersion> transition(TransitionData transition) {
    return findVersion(transition.versionId());
  }

  /** @param attachment exact version attachment
   * @return persisted attachment
   */
  default SkillAttachment saveAttachment(SkillAttachment attachment) {
    return attachment;
  }

  /** @param courseId course/cohort partition key
   * @param challengeId optional challenge scope
   * @return active and historical attachments in deterministic order
   */
  default List<SkillAttachment> findAttachments(UUID courseId, UUID challengeId) {
    return List.of();
  }

  /** Pins one exact version for one user.
   * @param userId caller
   * @param skillVersionId exact version
   * @param migratedFromV44 whether this is a legacy migration
   */
  default void addFavorite(UUID userId, UUID skillVersionId, boolean migratedFromV44) {
    // No-op default for adapters without favorite persistence.
  }

  /** Pins a version while retaining request correlation for the history record.
   * @param userId caller
   * @param skillVersionId exact version
   * @param migratedFromV44 legacy migration marker
   * @param requestId request correlation
   * @param traceparent W3C trace context
   */
  default void addFavorite(UUID userId, UUID skillVersionId, boolean migratedFromV44,
      String requestId, String traceparent) {
    addFavorite(userId, skillVersionId, migratedFromV44);
  }

  /** Removes one exact version favorite.
   * @param userId caller
   * @param skillVersionId exact version
   */
  default void removeFavorite(UUID userId, UUID skillVersionId) {
    // No-op default for adapters without favorite persistence.
  }

  /** Marks an externally favorited version unavailable after PUBLIC to PRIVATE.
   * @param skillVersionId exact version whose external favorites are marked
   */
  default void markExternalFavoritesUnavailable(UUID skillVersionId) {
    // No-op default for adapters without favorite persistence.
  }

  /** Marks external favorites unavailable and records correlation metadata.
   * @param skillVersionId exact version
   * @param actorId actor, or null for a system transition
   * @param requestId request correlation
   * @param traceparent W3C trace context
   */
  default void markExternalFavoritesUnavailable(UUID skillVersionId, UUID actorId,
      String requestId, String traceparent) {
    markExternalFavoritesUnavailable(skillVersionId);
  }

  /** @param replacement explicit replacement fact
   * @return persisted replacement
   */
  default SkillReplacement saveReplacement(SkillReplacement replacement) {
    return replacement;
  }

  /** Metadata projection over the existing V44 compatibility row.
   * @param name display name
   * @param description safe description
   * @param visibility visibility policy
   */
  record SkillMetadata(String name, String description, String visibility) {
  }

  record SkillVersionWithMetadata(SkillVersion version, String name, String description,
      String visibility, UUID authorId) { }

  /** Explicit replacement fact.
   * @param failedRunId failed evaluation run
   * @param oldSkillVersionId failed version
   * @param replacementSkillVersionId selected replacement version
   * @param requestedByUserId requesting user
   */
  record SkillReplacement(UUID failedRunId, UUID oldSkillVersionId,
                          UUID replacementSkillVersionId, UUID requestedByUserId) {
  }

  record TransitionData(UUID versionId, SkillState target, UUID actorId, String reason,
                        String requestId, String traceparent) {
  }
}
