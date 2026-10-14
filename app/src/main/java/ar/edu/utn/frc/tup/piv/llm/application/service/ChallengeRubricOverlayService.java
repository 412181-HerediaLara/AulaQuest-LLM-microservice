package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeRubricOverlayPort;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Servicio para overlays de rúbrica por desafío (Parte A del plan). */
@Service
public class ChallengeRubricOverlayService {
  /** Tipo de rúbrica que identifica un overlay modular por desafío. */
  public static final String OVERLAY_KIND = "MODULAR_CUSTOM";

  /** Repositorio de versiones de rúbrica, incluyendo los overlays. */
  private final ChallengeRubricOverlayPort rubrics;
  /** Resuelve el perfil efectivo de dimensiones combinando baseline. */
  private final EffectiveRubricResolver resolver;

  /** @param rubricsParam repositorio de versiones de rúbrica
   * @param resolverParam resolución del perfil efectivo de dimensiones */
  public ChallengeRubricOverlayService(
      ChallengeRubricOverlayPort rubricsParam, EffectiveRubricResolver resolverParam) {
    this.rubrics = rubricsParam;
    this.resolver = resolverParam;
  }

  /** @param courseId curso propietario
   * @param challengeId desafío asociado
   * @param versionId versión a actualizar
   * @param expectedRevision revisión esperada
   * @param input contenido actualizado */
  public record AutosaveRequest(
      UUID courseId,
      UUID challengeId,
      UUID versionId,
      long expectedRevision,
      OverlayInput input) { }

  /** @param courseId curso propietario
   * @param challengeId desafío asociado
   * @param name nombre del overlay
   * @param baselineVersionId versión base publicada
   * @param actor docente solicitante */
  public record CreateDraftRequest(
      UUID courseId,
      UUID challengeId,
      String name,
      UUID baselineVersionId,
      CallerIdentity actor) { }

  /** @param courseId id del curso/cohorte
   * @param challengeId id del desafío
   * @return todas las versiones de overlay del desafío */
  @Transactional(readOnly = true)
  public List<ChallengeOverlayVersion> listByChallenge(UUID courseId, UUID challengeId) {
    return rubrics.listByChallenge(courseId, challengeId).stream()
        .map(this::toOverlayVersion)
        .toList();
  }

  /** @param courseId id del curso/cohorte
   * @return un ítem por desafío con overlay y su versión más relevante */
  @Transactional(readOnly = true)
  public List<CourseOverlayItem> listAllByCourse(UUID courseId) {
    return rubrics.findOverlaysByCourse(courseId).stream()
        .map(row -> toCourseOverlayItem(row.challengeId(), row.version()))
        .toList();
  }

  /** @param courseId id del curso/cohorte
   * @param challengeId id del desafío
   * @param versionId id de la versión de overlay
   * @return el overlay solicitado
   * @throws ResourceNotFoundException si no existe ese overlay */
  @Transactional(readOnly = true)
  public ChallengeOverlayVersion get(UUID courseId, UUID challengeId, UUID versionId) {
    return rubrics
        .findChallenge(courseId, challengeId, versionId)
        .map(this::toOverlayVersion)
        .orElseThrow(() -> new ResourceNotFoundException("El overlay no existe para este desafío"));
  }

  /** Crea un borrador de overlay sobre una rúbrica publicada.
   * @param request datos del borrador y actor solicitante
   * @return borrador creado */
  @Transactional
  public ChallengeOverlayVersion createDraft(CreateDraftRequest request) {
    UUID courseId = request.courseId();
    UUID challengeId = request.challengeId();
    String name = request.name();
    UUID baselineVersionId = request.baselineVersionId();
    CallerIdentity actor = request.actor();
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("El nombre del overlay es obligatorio");
    }
    // Verificar que el baseline existe y está publicado
    var baseline =
        rubrics
            .find(courseId, baselineVersionId)
            .orElseThrow(() -> new IllegalArgumentException("La rúbrica base del curso no existe"));
    if (!"PUBLISHED".equals(baseline.state())) {
      throw new IllegalArgumentException("La rúbrica base debe estar publicada");
    }
    var created =
        rubrics
            .createDraftForChallenge(
                courseId, challengeId, name.trim(), baselineVersionId, actor.delegatedUserId())
            .orElseThrow(
                () -> new IllegalStateException("No se pudo crear el borrador del overlay"));
    return toOverlayVersion(created);
  }

  /** Guarda un overlay con control de concurrencia optimista.
   * @param request solicitud de actualización
   * @return versión actualizada */
  @Transactional
  public ChallengeOverlayVersion autosave(AutosaveRequest request) {
    UUID courseId = request.courseId();
    UUID challengeId = request.challengeId();
    UUID versionId = request.versionId();
    long expectedRevision = request.expectedRevision();
    OverlayInput input = request.input();
    validate(input);
    if (!rubrics.advanceChallengeRevision(courseId, challengeId, versionId, expectedRevision)) {
      throw new RubricDraftService.OptimisticLockException(
          "El overlay fue actualizado en otro dispositivo; recargá antes de guardar");
    }
    rubrics.updateChallengeVersionName(courseId, challengeId, versionId, input.name().trim());
    rubrics.updateChallengePrompt(
        courseId,
        challengeId,
        versionId,
        input.userPrompt() == null ? "" : input.userPrompt().trim());
    rubrics.replaceChallengeCustomDimensions(versionId, input.customDimensions());
    return get(courseId, challengeId, versionId);
  }

  /** Publica el overlay, validando que sus dimensiones custom sumen 100 (el.
   * @param courseId id del curso/cohorte
   * @param challengeId id del desafío
   * @param versionId id de la versión de overlay a publicar
   * @param actor docente que publica
   * @throws IllegalStateException si no tiene dimensiones custom o si fue */
  @Transactional
  public void publish(UUID courseId, UUID challengeId, UUID versionId, CallerIdentity actor) {
    var version = get(courseId, challengeId, versionId);
    if (version.customDimensions().isEmpty()) {
      throw new IllegalStateException(
          "El overlay debe tener al menos una dimensión custom para publicarse");
    }
    // El overlay es el conjunto efectivo completo: sus dimensiones deben sumar 100.
    RubricValidator.validateModularRubric(
        version.customDimensions().stream()
            .map(d -> new RubricValidator.DimensionCustomDefinition(d.key(), d.weight()))
            .toList());
    if (!rubrics.publishChallengeDraft(courseId, challengeId, versionId)) {
      throw new IllegalStateException("El overlay fue modificado mientras se publicaba");
    }
  }

  /** @param courseId id del curso/cohorte
   * @param challengeId id del desafío
   * @param publishedVersionId versión de overlay ya publicada a partir
   * @param actor docente que crea la nueva versión
   * @return el nuevo borrador de overlay
   * @throws IllegalStateException si {@code publishedVersionId} no está */
  @Transactional
  public ChallengeOverlayVersion createNextVersion(
      UUID courseId, UUID challengeId, UUID publishedVersionId, CallerIdentity actor) {
    return rubrics
        .createNextChallengeDraft(
            courseId, challengeId, publishedVersionId, actor.delegatedUserId())
        .map(this::toOverlayVersion)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Solo una versión publicada del overlay puede originar una nueva versión"));
  }

  /** @param courseId id del curso/cohorte
   * @param challengeId id del desafío
   * @param overlayVersionId versión de overlay a combinar con su baseline
   * @return perfil efectivo de dimensiones resultante */
  @Transactional(readOnly = true)
  public List<EffectiveRubricResolver.EffectiveDimension> getEffectiveProfile(
      UUID courseId, UUID challengeId, UUID overlayVersionId) {
    var overlay = get(courseId, challengeId, overlayVersionId);
    return resolver.resolve(overlay.baselineVersionId(), overlayVersionId);
  }

  private void validate(OverlayInput input) {
    if (input == null
        || input.name() == null
        || input.name().isBlank()
        || input.customDimensions() == null
        || input.customDimensions().isEmpty()) {
      throw new IllegalArgumentException(
          "El overlay debe incluir nombre y al menos una dimensión custom");
    }
    for (var dimension : input.customDimensions()) {
      if (dimension == null
          || dimension.key() == null
          || dimension.key().isBlank()
          || dimension.label() == null
          || dimension.label().isBlank()
          || dimension.criterion() == null
          || dimension.criterion().isBlank()) {
        throw new IllegalArgumentException(
            "Cada dimensión custom debe incluir clave, título y criterio");
      }
    }
    // El overlay es el conjunto efectivo completo: sus dimensiones suman 100.
    RubricValidator.validateModularRubric(
        input.customDimensions().stream()
            .map(d -> new RubricValidator.DimensionCustomDefinition(d.key().trim(), d.weight()))
            .toList());
  }

  private ChallengeOverlayVersion toOverlayVersion(RubricDraftService.RubricVersion version) {
    return new ChallengeOverlayVersion(
        version.id(),
        version.familyId(),
        version.version(),
        version.name(),
        version.state(),
        version.revision(),
        rubrics.rubricKindOf(version.id()),
        rubrics.userPromptOf(version.id()),
        rubrics.challengeCustomDimensions(version.id()),
        rubrics.baselineVersionIdOf(version.id()));
  }

  private CourseOverlayItem toCourseOverlayItem(
      UUID challengeId, RubricDraftService.RubricVersion version) {
    return new CourseOverlayItem(
        challengeId,
        version.id(),
        version.familyId(),
        version.version(),
        version.name(),
        version.state(),
        version.revision(),
        rubrics.rubricKindOf(version.id()),
        rubrics.baselineVersionIdOf(version.id()));
  }

  public record OverlayInput(
      String name,
      String userPrompt,
      List<RubricDraftService.DimensionCustomInput> customDimensions) { }

  public record ChallengeOverlayVersion(
      UUID id,
      UUID familyId,
      int version,
      String name,
      String state,
      long revision,
      String rubricKind,
      String userPrompt,
      List<RubricDraftService.DimensionCustomInput> customDimensions,
      UUID baselineVersionId) { }

  public record CourseOverlayItem(
      UUID challengeId,
      UUID id,
      UUID familyId,
      int version,
      String name,
      String state,
      long revision,
      String rubricKind,
      UUID baselineVersionId) { }
}
