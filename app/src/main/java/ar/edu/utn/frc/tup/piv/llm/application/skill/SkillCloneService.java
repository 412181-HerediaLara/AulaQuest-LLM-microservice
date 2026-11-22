package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Creates independent PRIVATE clones and records lineage. */
@Service
public final class SkillCloneService {
  /** Estado histórico de los conflictos de clonación. */
  private static final int HTTP_CONFLICT = 409;
  /** Estado histórico de la versión de origen inexistente. */
  private static final int HTTP_UNPROCESSABLE = 422;
  /** Version persistence. */
  private final SkillVersionPort versions;
  /** Same policy-bound sanitizer used by skill creation. */
  private final SkillMarkdownSanitizer sanitizer;
  /** Clone lineage audit use case. */
  private final CloneAuditService cloneAudit;
  /** Topes de contexto: un clon que no entra en el tope por skill se rechaza. */
  private final SkillContextLimits limits;
  /** Creates the cloning service with persistence and audit collaborators.
   * @param versionsParam version persistence
   * @param sanitizerParam shared content policy
   * @param cloneAuditParam clone lineage audit use case
   * @param limitsParam topes de contexto de las skills */
  @org.springframework.beans.factory.annotation.Autowired
  public SkillCloneService(SkillVersionPort versionsParam, SkillMarkdownSanitizer sanitizerParam,
      CloneAuditService cloneAuditParam, SkillContextLimits limitsParam) {
    this.versions = versionsParam;
    this.sanitizer = sanitizerParam;
    this.cloneAudit = cloneAuditParam;
    this.limits = java.util.Objects.requireNonNull(limitsParam, "limitsParam");
  }

  /** Compatibility constructor used by focused application tests.
   * @param versionsParam version persistence
   * @param catalogParam catalog persistence
   * @param sanitizerParam content sanitizer
   */
  public SkillCloneService(SkillVersionPort versionsParam, SkillCatalogPort catalogParam,
      SkillMarkdownSanitizer sanitizerParam) {
    this(versionsParam, sanitizerParam, new CloneAuditService(catalogParam),
        SkillContextLimits.DEFAULTS);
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
      throw targetAlreadyExists(targetKey.trim());
    }
    SkillVersion source = versions.findVersion(sourceId)
        .orElseThrow(() -> sourceNotFound(sourceId));
    SkillVersionPort.SkillVersionWithMetadata metadata = versions.findVersionWithMetadata(sourceId)
        .orElseThrow(() -> sourceNotFound(sourceId));
    if (!"PUBLIC".equalsIgnoreCase(metadata.visibility())) {
      throw new CodedException(CatalogCodes.LLM_SKILL_SOURCE_NOT_PUBLIC, "SKILL_SOURCE_NOT_PUBLIC",
          Map.of("visibility", metadata.visibility() == null ? "" : metadata.visibility()))
          .withHttpStatus(HTTP_CONFLICT);
    }
    if (source.state() != SkillState.AVAILABLE) {
      throw new CodedException(CatalogCodes.LLM_SKILL_SOURCE_NOT_AVAILABLE,
          "SKILL_SOURCE_NOT_AVAILABLE");
    }
    limits.requireSkillFits(targetKey.trim(), source.contentMarkdown());
    var content = sanitizer.sanitize(source.contentMarkdown());
    UUID artifactId = UUID.randomUUID();
    SkillArtifact artifact = versions.saveArtifact(new SkillArtifact(artifactId, targetKey.trim(),
        "MARKDOWN", Instant.now()));
    if (!artifactId.equals(artifact.artifactId())) {
      throw targetAlreadyExists(targetKey.trim());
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

  private static CodedException targetAlreadyExists(String targetKey) {
    return new CodedException(CatalogCodes.LLM_SKILL_TARGET_ALREADY_EXISTS,
        "SKILL_TARGET_ALREADY_EXISTS", Map.of("targetKey", targetKey))
        .withHttpStatus(HTTP_CONFLICT);
  }

  // Estado histórico: la versión inexistente respondía 422 y no 404.
  private static CodedException sourceNotFound(UUID sourceId) {
    return new CodedException(CatalogCodes.SKILL_VERSION_NOT_FOUND, "SKILL_VERSION_NOT_FOUND",
        Map.of("skillVersionId", sourceId.toString())).withHttpStatus(HTTP_UNPROCESSABLE);
  }
}
