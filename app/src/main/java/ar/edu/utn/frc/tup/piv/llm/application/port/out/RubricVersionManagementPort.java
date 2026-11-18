package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator.DimensionDefinition;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence operations for course rubrics and institutional templates. */
public interface RubricVersionManagementPort {
  /** @param courseId course identifier
   * @return versions owned by the course */
  List<RubricVersion> list(UUID courseId);
  /** @param courseId course identifier
   * @param versionId rubric version
   * @return matching version when present */
  Optional<RubricVersion> find(UUID courseId, UUID versionId);
  /** @param courseId owning course
   * @param templateVersionId published template
   * @param name draft name
   * @param actorId requesting user
   * @return created draft when available */
  Optional<RubricVersion> createDraftFromPublishedTemplate(
      UUID courseId, UUID templateVersionId, String name, UUID actorId);
  /** @param courseId owning course
   * @param publishedVersionId source version
   * @param actorId requesting user
   * @return next draft when available */
  Optional<RubricVersion> createNextDraft(UUID courseId, UUID publishedVersionId, UUID actorId);
  /** @param courseId owning course
   * @param versionId draft to revise
   * @param expectedRevision optimistic lock value
   * @return whether the revision advanced */
  boolean advanceRevision(UUID courseId, UUID versionId, long expectedRevision);
  /** @param courseId owning course
   * @param versionId version to update
   * @param name updated name */
  void updateVersionName(UUID courseId, UUID versionId, String name);
  /** @param versionId version to update
   * @param dimensions replacement dimensions */
  void replaceDimensions(UUID versionId, List<DimensionInput> dimensions);
  /** @param versionId rubric version created by bundle or pack
   * @return its free-key dimensions in display order (empty for a standard rubric) */
  List<DimensionCustomInput> challengeCustomDimensions(UUID versionId);
  /** @param rubricVersionId rubric of free-key dimensions (bundle, pack)
   * @param dimensionKeys keys the rubric defines
   * @return whether a prepared Golden Set has every key scored in every case */
  boolean hasPreparedReferences(UUID rubricVersionId, List<String> dimensionKeys);
  /** @param courseId owning course
   * @param versionId draft to inspect
   * @return dimensions when it is a draft */
  List<DimensionDefinition> dimensionsOfDraft(UUID courseId, UUID versionId);
  /** @param courseId owning course
   * @param versionId draft to publish
   * @return whether publication succeeded */
  boolean publishDraft(UUID courseId, UUID versionId);
  /** @return institutional templates */
  List<RubricVersion> listTemplates();
  /** @param versionId template identifier
   * @return template when present */
  Optional<RubricVersion> findTemplate(UUID versionId);
  /** @param input template content
   * @param actorId requesting user
   * @return created template draft */
  RubricVersion createTemplateDraft(RubricInput input, UUID actorId);
  /** @param versionId draft to revise
   * @param expectedRevision optimistic lock value
   * @return whether the revision advanced */
  boolean advanceTemplateRevision(UUID versionId, long expectedRevision);
  /** @param versionId template to update
   * @param name updated name */
  void updateTemplateVersionName(UUID versionId, String name);
  /** @param versionId template draft to publish
   * @return whether publication succeeded */
  boolean publishTemplateDraft(UUID versionId);
  /** @param publishedVersionId source template
   * @param actorId requesting user
   * @return next draft when available */
  Optional<RubricVersion> createNextTemplateDraft(UUID publishedVersionId, UUID actorId);
  /** Logical retirement of a template family; its versions stay as they are.
   * @param versionId member of the template family
   * @param actorId retiring admin
   * @return false when it is not a template, already retired or in use */
  boolean retireTemplate(UUID versionId, UUID actorId);
}
