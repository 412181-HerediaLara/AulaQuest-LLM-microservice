package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** ADMIN-owned, versioned source for every course rubric. */
@Service
public class RubricTemplateService {
  /** Cantidad exacta de dimensiones que debe tener toda rúbrica. */
  private static final int REQUIRED_DIMENSION_COUNT = 5;
  /** Tipo de recurso que se informa en los conflictos de estado. */
  private static final String RESOURCE_TYPE = "rubricTemplate";
  /** Repositorio de versiones de rúbrica, incluyendo las plantillas
   * institucionales. */
  private final RubricVersionManagementPort rubrics;

  /** @param rubricsParam repositorio de versiones de rúbrica */
  public RubricTemplateService(RubricVersionManagementPort rubricsParam) {
    this.rubrics = rubricsParam;
  }

  /** @return todas las plantillas institucionales de rúbrica */
  @Transactional(readOnly = true)
  public List<RubricDraftService.RubricVersion> list() {
    return rubrics.listTemplates();
  }

  /** @param id id de la plantilla
   * @return la plantilla solicitada
   * @throws ResourceNotFoundException si no existe */
  @Transactional(readOnly = true)
  public RubricDraftService.RubricVersion get(UUID id) {
    return rubrics
        .findTemplate(id)
        .orElseThrow(() -> new ResourceNotFoundException("La plantilla no existe"));
  }

  /** @param input contenido de la plantilla (nombre y cinco dimensiones)
   * @param actor admin que crea la plantilla
   * @return la plantilla recién creada
   * @throws CodedException si el contenido no es válido */
  @Transactional
  public RubricDraftService.RubricVersion create(
      RubricDraftService.RubricInput input, CallerIdentity actor) {
    validate(input);
    return rubrics.createTemplateDraft(input, actor.delegatedUserId());
  }

  /** Actualiza una plantilla con control de concurrencia optimista.
   * @param id identificador de la plantilla
   * @param revision revisión esperada
   * @param input contenido actualizado
   * @return plantilla actualizada */
  @Transactional
  public RubricDraftService.RubricVersion update(
      UUID id, long revision, RubricDraftService.RubricInput input) {
    validate(input);
    if (!rubrics.advanceTemplateRevision(id, revision)) {
      throw new RubricDraftService.OptimisticLockException(
          "El borrador cambió; recargá antes de guardar");
    }
    rubrics.updateTemplateVersionName(id, input.name().trim());
    rubrics.replaceDimensions(id, input.dimensions());
    return get(id);
  }

  /** @param id id de la plantilla en borrador a publicar
   * @throws CodedException si no está en DRAFT, fue modificada o
   *     dimensiones/anclas son inválidas */
  @Transactional
  public void publish(UUID id) {
    var template = get(id);
    if (!"DRAFT".equals(template.state())) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_NOT_DRAFT, "Sólo se publica un borrador", RESOURCE_TYPE);
    }
    RubricRules.validateForPublication(
        template.dimensions().stream()
            .map(d -> new RubricValidator.DimensionDefinition(d.key(), d.weight()))
            .toList());
    RubricPublicationService.validateAnchors(template.dimensions());
    if (!rubrics.publishTemplateDraft(id)) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_MODIFIED_DURING_PUBLISH,
          "La plantilla fue modificada durante la publicación",
          RESOURCE_TYPE);
    }
  }

  /**
   * @param id id de la plantilla publicada a partir de la cual crear la nueva
   * @param actor admin que crea la nueva versión
   * @return la nueva plantilla en borrador
   * @throws CodedException si {@code id} no está publicada
   * @throws ResourceNotFoundException 404 si no es una plantilla de la
   *     organización ni de catálogo
   */
  @Transactional
  public RubricDraftService.RubricVersion next(UUID id, CallerIdentity actor) {
    rubrics.findTemplate(id).orElseThrow(() -> new ResourceNotFoundException("La plantilla no existe"));
    return rubrics
        .createNextTemplateDraft(id, actor.delegatedUserId())
        .orElseThrow(
            () ->
                CatalogCodes.resourceConflict(
                    CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
                    "Sólo una plantilla publicada puede versionarse",
                    RESOURCE_TYPE));
  }

  /** Da de baja una plantilla (y su familia), aunque esté publicada.
   * @param id versión de la plantilla
   * @param actor admin que la da de baja
   * @throws CodedException 409 si la usa el perfil o una corrida en curso
   * @throws ResourceNotFoundException 404 si no es una plantilla */
  @Transactional
  public void retire(UUID id, CallerIdentity actor) {
    rubrics.findTemplate(id).orElseThrow(() -> new ResourceNotFoundException("La plantilla no existe"));
    if (!rubrics.retireTemplate(id, actor.delegatedUserId())) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_IN_USE,
          "La plantilla está en uso: en el perfil institucional o calibrándose",
          RESOURCE_TYPE);
    }
  }

  private void validate(RubricDraftService.RubricInput input) {
    String detail = "La plantilla debe incluir nombre y las cinco dimensiones";
    if (input == null || input.name() == null || input.name().isBlank()) {
      throw CatalogCodes.unprocessable(
          detail, "name", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (input.dimensions() == null || input.dimensions().size() != REQUIRED_DIMENSION_COUNT) {
      throw new CodedException(
          CatalogCodes.LLM_RUBRIC_DIMENSIONS_INVALID,
          detail,
          Map.of("expected", REQUIRED_DIMENSION_COUNT));
    }
  }
}
