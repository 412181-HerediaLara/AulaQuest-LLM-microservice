package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Visibility application boundary; history and favorites are retained. */
@Service
public final class SkillVisibilityService {
  /** Private visibility marker used for availability side effects. */
  private static final String PRIVATE_VISIBILITY = "PRIVATE";
  /** Version persistence. */
  private final SkillVersionPort versions;
  /** @param versionsParam version persistence port */
  public SkillVisibilityService(SkillVersionPort versionsParam) {
    this.versions = versionsParam;
  }
  /** Changes metadata visibility while preserving immutable content.
   * @param key skill key
   * @param name display name
   * @param description description
   * @param visibility requested visibility
   * @return persisted metadata */
  public SkillVersionPort.SkillMetadata change(String key, String name, String description,
      String visibility) {
    return change(new VisibilityChange(key, name, description, visibility, null));
  }

  /** @param request visibility change and correlation context
   * @return persisted metadata */
  public SkillVersionPort.SkillMetadata change(VisibilityChange request) {
    String key = request.key();
    String name = request.name();
    String description = request.description();
    String visibility = request.visibility();
    CallerIdentity caller = request.caller();
    SkillVersionPort.SkillMetadata metadata = new SkillVersionPort.SkillMetadata(
        name, description, visibility);
    SkillVersionPort.SkillMetadata updated = versions.updateMetadata(key, metadata)
        .orElseThrow(() -> new IllegalArgumentException("Skill not found"));
    if (PRIVATE_VISIBILITY.equalsIgnoreCase(visibility)) {
      versions.findLatestVersion(key).ifPresent(version -> {
        if (caller == null) {
          versions.markExternalFavoritesUnavailable(version.skillVersionId());
        } else {
          versions.markExternalFavoritesUnavailable(version.skillVersionId(),
              caller.delegatedUserId(), caller.requestId(), caller.traceparent());
        }
      });
    }
    return updated;
  }

  /** Visibility update and audit correlation.
   * @param key skill key
   * @param name display name
   * @param description description
   * @param visibility requested visibility
   * @param caller request identity
   */
  public record VisibilityChange(String key, String name, String description, String visibility,
      CallerIdentity caller) { }

  /** Returns the resource owner for adapter-layer authorization.
   * @param key skill key
   * @return owner identifier, or null when absent */
  public UUID owner(String key) {
    return versions.findLatestVersion(key)
        .flatMap(version -> versions.findVersionWithMetadata(version.skillVersionId()))
        .map(SkillVersionPort.SkillVersionWithMetadata::authorId)
        .orElse(null);
  }

  /** Returns course scopes associated with the resource.
   * @param key skill key
   * @return associated course identifiers */
  public List<UUID> courseIds(String key) {
    return versions.findCatalogCourseIds(key);
  }

  /** Returns the family key for a version before exposing its content.
   * @param skillVersionId immutable version identifier
   * @return family key, or null when the version does not exist
   */
  public String skillKey(UUID skillVersionId) {
    return versions.findArtifactByVersion(skillVersionId)
        .map(artifact -> artifact.skillKey())
        .orElse(null);
  }

  /** Returns the version projection required by resource authorization.
   * @param skillVersionId immutable version identifier
   * @return version metadata, or empty when the version is absent
   */
  public java.util.Optional<SkillVersionPort.SkillVersionWithMetadata> version(
      UUID skillVersionId) {
    return versions.findVersionWithMetadata(skillVersionId);
  }

  /** Returns the latest version metadata for family-level authorization.
   * @param key skill family key
   * @return latest version metadata, or empty when absent
   */
  public java.util.Optional<SkillVersionPort.SkillVersionWithMetadata> latest(String key) {
    return versions.findLatestVersion(key)
        .flatMap(version -> versions.findVersionWithMetadata(version.skillVersionId()));
  }
}
