package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Durable rubric drafts. Every autosave uses the version revision as an
 * optimistic lock. */
@Service
public class RubricDraftService {
  /** Cantidad exacta de dimensiones que debe tener toda rúbrica. */
  private static final int REQUIRED_DIMENSION_COUNT = 5;
  /** Repositorio de versiones de rúbrica. */
  private final RubricVersionManagementPort rubrics;

  /** @param rubricsParam repositorio de versiones de rúbrica */
  public RubricDraftService(RubricVersionManagementPort rubricsParam) {
    this.rubrics = rubricsParam;
  }

  /** @param courseId id del curso/cohorte
   * @return todas las versiones de rúbrica del curso */
  @Transactional(readOnly = true)
  public List<RubricVersion> list(UUID courseId) {
    return rubrics.list(courseId);
  }

  /** @param courseId id del curso/cohorte
   * @param versionId id de la versión de rúbrica
   * @return la versión solicitada
   * @throws ResourceNotFoundException si no existe en el curso */
  @Transactional(readOnly = true)
  public RubricVersion get(UUID courseId, UUID versionId) {
    return rubrics
        .find(courseId, versionId)
        .orElseThrow(() -> new ResourceNotFoundException("La rúbrica no existe en el curso"));
  }

  /** Crea un borrador de rúbrica desde una plantilla institucional publicada.
   * @param courseId curso propietario
   * @param templateVersionId versión de plantilla publicada
   * @param name nombre del borrador
   * @param actor docente solicitante
   * @return borrador creado */
  @Transactional
  public RubricVersion createFromTemplate(
      UUID courseId, UUID templateVersionId, String name, CallerIdentity actor) {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("El nombre de la rúbrica es obligatorio");
    }
    return rubrics
        .createDraftFromPublishedTemplate(
            courseId, templateVersionId, name.trim(), actor.delegatedUserId())
        .orElseThrow(
            () -> new IllegalArgumentException("La plantilla institucional publicada no existe"));
  }

  /** @param courseId id del curso/cohorte
   * @param publishedVersionId versión publicada a partir de la cual crear
   * @param actor docente que crea la nueva versión
   * @return el nuevo borrador de rúbrica
   * @throws IllegalStateException si {@code publishedVersionId} no está
   *     publicada */
  @Transactional
  public RubricVersion createNextVersion(
      UUID courseId, UUID publishedVersionId, CallerIdentity actor) {
    return rubrics
        .createNextDraft(courseId, publishedVersionId, actor.delegatedUserId())
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Solo una versión publicada del curso puede originar una nueva versión"));
  }

  /** @param courseId curso propietario
   * @param versionId versión a actualizar
   * @param expectedRevision revisión esperada
   * @param input contenido actualizado
   * @param actor docente solicitante
   * @return versión actualizada */
  @Transactional
  public RubricVersion autosave(
      UUID courseId,
      UUID versionId,
      long expectedRevision,
      RubricInput input,
      CallerIdentity actor) {
    validate(input);
    if (!rubrics.advanceRevision(courseId, versionId, expectedRevision)) {
      throw new OptimisticLockException(
          "El borrador fue actualizado en otro dispositivo; recargá antes de guardar");
    }
    rubrics.updateVersionName(courseId, versionId, input.name().trim());
    rubrics.replaceDimensions(versionId, input.dimensions());
    return get(courseId, versionId);
  }

  private void validate(RubricInput input) {
    if (input == null
        || input.name() == null
        || input.name().isBlank()
        || input.dimensions() == null
        || input.dimensions().size() != REQUIRED_DIMENSION_COUNT
        || input.dimensions().stream().map(DimensionInput::key).distinct().count()
            != REQUIRED_DIMENSION_COUNT) {
      throw new IllegalArgumentException(
          "El borrador debe incluir nombre y exactamente las cinco dimensiones");
    }
  }

  public record RubricInput(String name, List<DimensionInput> dimensions) { }

  public record Anchor(String behavior, Integer referenceScore, String example) { }

  public record Anchors(Anchor low, Anchor medium, Anchor high) { }

  public record DimensionInput(
      Dimension key, String label, String criterion, Anchors anchors, BigDecimal weight) { }

  /** Dimensión de clave libre usada por los overlays de rúbrica por desafío.
   * @param key clave libre de la dimensión (definida por el docente)
   * @param label título de la dimensión
   * @param criterion criterio de evaluación de la dimensión
   * @param anchors anclas de referencia (baja/media/alta), opcionales
   * @param weight peso de la dimensión (las dimensiones del overlay deben */
  public record DimensionCustomInput(
      String key, String label, String criterion, Anchors anchors, BigDecimal weight) { }

  public record RubricVersion(
      UUID id,
      UUID familyId,
      int version,
      String name,
      String state,
      long revision,
      UUID templateOriginVersionId,
      List<DimensionInput> dimensions) { }

  /** Se lanza cuando un autoguardado detecta que otro dispositivo modificó el
   * borrador antes. */
  public static class OptimisticLockException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle del conflicto de concurrencia */
    public OptimisticLockException(String message) {
      super(message);
    }
  }
}
