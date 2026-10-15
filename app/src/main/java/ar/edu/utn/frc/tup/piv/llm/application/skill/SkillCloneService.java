package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Creates independent PRIVATE clones and records lineage. */
@Service
public final class SkillCloneService {
  /** Version persistence. */
  private final SkillVersionPort versions;
  /** Same policy-bound sanitizer used by skill creation. */
  private final SkillMarkdownSanitizer sanitizer;
  /** Clone lineage audit use case. */
  private final CloneAuditService cloneAudit;
  /** Creates the cloning service with persistence and audit collaborators.
   * @param versionsParam version persistence
   * @param sanitizerParam shared content policy
   * @param cloneAuditParam clone lineage audit use case */
  @org.springframework.beans.factory.annotation.Autowired
  public SkillCloneService(SkillVersionPort versionsParam, SkillMarkdownSanitizer sanitizerParam,
      CloneAuditService cloneAuditParam) {
    this.versions = versionsParam;
    this.sanitizer = sanitizerParam;
    this.cloneAudit = cloneAuditParam;
  }

  /** Compatibility constructor used by focused application tests.
   * @param versionsParam version persistence
   * @param catalogParam catalog persistence
   * @param sanitizerParam content sanitizer
   */
  public SkillCloneService(SkillVersionPort versionsParam, SkillCatalogPort catalogParam,
      SkillMarkdownSanitizer sanitizerParam) {
    this(versionsParam, sanitizerParam, new CloneAuditService(catalogParam));
  }
  /** @return clone
   * @param sourceId source
   * @param targetKey destination key
   * @param actorId actor
   * @param requestId request id
   * @param traceparent trace context */
  public SkillVersion clone(UUID sourceId, String targetKey, UUID actorId, String requestId,
      String traceparent) {
    if (targetKey == null || targetKey.isBlank()) {
      throw new IllegalArgumentException("SKILL_TARGET_KEY_REQUIRED");
    }
    if (versions.findArtifact(targetKey.trim()).isPresent()) {
      throw new IllegalStateException("SKILL_TARGET_ALREADY_EXISTS");
    }
    SkillVersion source = versions.findVersion(sourceId)
        .orElseThrow(() -> new IllegalArgumentException("SKILL_VERSION_NOT_FOUND"));
    SkillVersionPort.SkillVersionWithMetadata metadata = versions.findVersionWithMetadata(sourceId)
        .orElseThrow(() -> new IllegalArgumentException("SKILL_VERSION_NOT_FOUND"));
    if (!"PUBLIC".equalsIgnoreCase(metadata.visibility())) {
      throw new IllegalStateException("SKILL_SOURCE_NOT_PUBLIC");
    }
    if (source.state() != SkillState.AVAILABLE) {
      throw new IllegalStateException("SKILL_SOURCE_NOT_AVAILABLE");
    }
    var content = sanitizer.sanitize(source.contentMarkdown());
    UUID artifactId = UUID.randomUUID();
    SkillArtifact artifact = versions.saveArtifact(new SkillArtifact(artifactId, targetKey.trim(),
        "MARKDOWN", Instant.now()));
    if (!artifactId.equals(artifact.artifactId())) {
      throw new IllegalStateException("SKILL_TARGET_ALREADY_EXISTS");
    }
    versions.updateMetadata(targetKey.trim(),
        new SkillVersionPort.SkillMetadata(targetKey.trim(), "", "PRIVATE"));
    SkillVersion clone = new SkillVersion(UUID.randomUUID(), artifact.artifactId(), 1,
        content.markdown(), content.contentHash(), source.state(), actorId, Instant.now(), null,
        sourceId);
    SkillVersion persisted = versions.saveVersion(clone);
    cloneAudit.flagClonesForAudit(new CloneAuditService.FlagClonesForAudit(sourceId,
        persisted.skillVersionId(), null, actorId, requestId, traceparent));
    return persisted;
  }
}
