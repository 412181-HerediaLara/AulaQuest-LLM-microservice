package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPublicationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Publica versiones de rúbrica de curso o de plantilla institucional. */
@Service
public class RubricPublicationService {
  /** Puntaje máximo aceptado para una ancla de referencia. */
  private static final int MAX_REFERENCE_SCORE = 100;
  /** Tipo de recurso que se informa en los conflictos de estado. */
  private static final String RESOURCE_TYPE = "rubric";
  /** Repositorio de versiones de rúbrica. */
  private final RubricVersionManagementPort rubrics;
  /** Registro de auditoría de publicaciones. */
  private final RubricPublicationAuditPort audit;
  /** Avisa si la calibración vigente debe recalibrarse tras publicar. */
  private final CalibrationExpirationService expirations;

  /** @param rubricsParam repositorio de versiones de rúbrica
   * @param auditParam registro de auditoría
   * @param expirationsParam servicio de expiración de calibraciones */
  public RubricPublicationService(
      RubricVersionManagementPort rubricsParam,
      RubricPublicationAuditPort auditParam,
      CalibrationExpirationService expirationsParam) {
    this.rubrics = rubricsParam;
    this.audit = auditParam;
    this.expirations = expirationsParam;
  }

  /** @param courseId id del curso/cohorte
   * @param versionId id de la versión de rúbrica a publicar
   * @param actor docente que publica
   * @return aviso de recalibración de la calibración vigente
   * @throws CodedException si no es un borrador o es inválida
   * @throws ResourceNotFoundException si la rúbrica no existe en el curso */
  @Transactional
  public CalibrationExpirationService.RecalibrationNotice publish(UUID courseId, UUID versionId,
      CallerIdentity actor) {
    var dimensions = rubrics.dimensionsOfDraft(courseId, versionId);
    if (dimensions.isEmpty()) {
      return publishCustomDraft(courseId, versionId, actor);
    }
    return publishStandardDraft(courseId, versionId, actor, dimensions);
  }

  // Rúbrica de clave libre (bundle v2, pack): sus dimensiones están en
  // rubric_custom_dimensions. Mismas reglas que un pack: pesos, niveles
  // completos y un Golden Set preparado con la referencia de cada clave.
  private CalibrationExpirationService.RecalibrationNotice publishCustomDraft(
      UUID courseId, UUID versionId, CallerIdentity actor) {
    var draft = rubrics.find(courseId, versionId)
        .filter(version -> "DRAFT".equals(version.state()))
        .orElseThrow(RubricPublicationService::notDraft);
    var custom = rubrics.challengeCustomDimensions(versionId);
    if (custom.isEmpty()) {
      throw notDraft();
    }
    RubricRules.validateModularRubric(custom.stream()
        .map(d -> new RubricValidator.DimensionCustomDefinition(d.key(), d.weight()))
        .toList());
    custom.forEach(d -> validateAnchor(d.anchors(), d.key()));
    var keys = custom.stream().map(RubricDraftService.DimensionCustomInput::key).toList();
    if (!rubrics.hasPreparedReferences(versionId, keys)) {
      throw new CodedException(
          CatalogCodes.LLM_GOLDEN_SET_REFERENCES_INCOMPLETE,
          "La rúbrica no tiene un Golden Set preparado con la referencia de cada dimensión");
    }
    return finishPublication(courseId, versionId, actor, draft.familyId());
  }

  private static CodedException notDraft() {
    return CatalogCodes.resourceConflict(
        CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
        "La rúbrica no existe en el curso o ya no es un borrador",
        RESOURCE_TYPE);
  }

  private CalibrationExpirationService.RecalibrationNotice publishStandardDraft(
      UUID courseId, UUID versionId, CallerIdentity actor,
      List<RubricValidator.DimensionDefinition> dimensions) {
    RubricRules.validateForPublication(dimensions);
    var version =
        rubrics
            .find(courseId, versionId)
            .orElseThrow(() -> new ResourceNotFoundException("La rúbrica no existe en el curso"));
    validateAnchors(version.dimensions());
    return finishPublication(courseId, versionId, actor, version.familyId());
  }

  private CalibrationExpirationService.RecalibrationNotice finishPublication(
      UUID courseId, UUID versionId, CallerIdentity actor, UUID familyId) {
    if (!rubrics.publishDraft(courseId, versionId)) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_MODIFIED_DURING_PUBLISH,
          "La rúbrica fue modificada mientras se publicaba",
          RESOURCE_TYPE);
    }
    audit.record(
        "rubric.published",
        "rubric-version",
        versionId,
        actor,
        "{\"courseId\":\"" + courseId + "\"}");
    return expirations.rubricPublished(familyId);
  }

  static void validateAnchors(List<RubricDraftService.DimensionInput> dimensions) {
    for (var dimension : dimensions) {
      validateAnchor(dimension.anchors(), dimension.key().name());
    }
  }

  private static void validateAnchor(RubricDraftService.Anchors anchors, String dimensionKey) {
    if (anchors == null
        || !valid(anchors.low())
        || !valid(anchors.medium())
        || !valid(anchors.high())) {
      throw anchorsInvalid(
          "Cada dimensión debe definir anclas baja, media y alta completas", dimensionKey);
    }
    if (!(anchors.low().referenceScore() < anchors.medium().referenceScore()
        && anchors.medium().referenceScore() < anchors.high().referenceScore())) {
      throw anchorsInvalid(
          "Los puntajes de ancla deben ser crecientes: bajo, medio y alto", dimensionKey);
    }
  }

  private static CodedException anchorsInvalid(String detail, String dimensionKey) {
    return new CodedException(
        CatalogCodes.LLM_RUBRIC_ANCHORS_INVALID, detail, Map.of("dimensionKey", dimensionKey));
  }

  private static boolean valid(RubricDraftService.Anchor anchor) {
    return anchor != null
        && anchor.behavior() != null
        && !anchor.behavior().isBlank()
        && anchor.example() != null
        && !anchor.example().isBlank()
        && anchor.referenceScore() != null
        && anchor.referenceScore() >= 0
        && anchor.referenceScore() <= MAX_REFERENCE_SCORE;
  }
}
