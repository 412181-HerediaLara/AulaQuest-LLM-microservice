package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPublicationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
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
  /** Avisa si la calibración vigente necesita recalibrar tras publicar una nueva versión. */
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
   * @throws CodedException si no es un borrador, cambió en paralelo o
   *     dimensiones/anclas son inválidas
   * @throws ResourceNotFoundException si la rúbrica no existe en el curso */
  @Transactional
  public CalibrationExpirationService.RecalibrationNotice publish(UUID courseId, UUID versionId,
      CallerIdentity actor) {
    var dimensions = rubrics.dimensionsOfDraft(courseId, versionId);
    if (dimensions.isEmpty()) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
          "La rúbrica no existe en el curso o ya no es un borrador",
          RESOURCE_TYPE);
    }
    RubricRules.validateForPublication(dimensions);
    var version =
        rubrics
            .find(courseId, versionId)
            .orElseThrow(() -> new ResourceNotFoundException("La rúbrica no existe en el curso"));
    validateAnchors(version.dimensions());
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
    return expirations.rubricPublished(version.familyId());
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
