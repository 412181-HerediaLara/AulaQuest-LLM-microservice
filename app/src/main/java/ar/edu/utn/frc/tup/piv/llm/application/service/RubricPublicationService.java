package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPublicationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Publica versiones de rúbrica de curso o de plantilla institucional. */
@Service
public class RubricPublicationService {
  /** Puntaje máximo aceptado para una ancla de referencia. */
  private static final int MAX_REFERENCE_SCORE = 100;
  /** Repositorio de versiones de rúbrica. */
  private final RubricVersionManagementPort rubrics;
  /** Registro de auditoría de publicaciones. */
  private final RubricPublicationAuditPort audit;
  /** Dispara la expiración de calibraciones cuando se publica una nueva versión. */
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
   * @throws IllegalStateException si no es un borrador o cambió en paralelo
   * @throws ResourceNotFoundException si la rúbrica no existe en el curso
   * @throws IllegalArgumentException si dimensiones/anclas son inválidas */
  @Transactional
  public void publish(UUID courseId, UUID versionId, CallerIdentity actor) {
    var dimensions = rubrics.dimensionsOfDraft(courseId, versionId);
    if (dimensions.isEmpty()) {
      throw new IllegalStateException("La rúbrica no existe en el curso o ya no es un borrador");
    }
    RubricValidator.validateForPublication(dimensions);
    var version =
        rubrics
            .find(courseId, versionId)
            .orElseThrow(() -> new ResourceNotFoundException("La rúbrica no existe en el curso"));
    validateAnchors(version.dimensions());
    if (!rubrics.publishDraft(courseId, versionId)) {
      throw new IllegalStateException("La rúbrica fue modificada mientras se publicaba");
    }
    expirations.expireByRubric(version.familyId());
    audit.record(
        "rubric.published",
        "rubric-version",
        versionId,
        actor,
        "{\"courseId\":\"" + courseId + "\"}");
  }

  static void validateAnchors(List<RubricDraftService.DimensionInput> dimensions) {
    for (var dimension : dimensions) {
      validateAnchor(dimension.anchors());
    }
  }

  private static void validateAnchor(RubricDraftService.Anchors anchors) {
    if (anchors == null
        || !valid(anchors.low())
        || !valid(anchors.medium())
        || !valid(anchors.high())) {
      throw new IllegalArgumentException(
          "Cada dimensión debe definir anclas baja, media y alta completas");
    }
    if (!(anchors.low().referenceScore() < anchors.medium().referenceScore()
        && anchors.medium().referenceScore() < anchors.high().referenceScore())) {
      throw new IllegalArgumentException(
          "Los puntajes de ancla deben ser crecientes: bajo, medio y alto");
    }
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
