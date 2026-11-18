package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRubricPackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetRubricPackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPackAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import java.math.BigDecimal;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Ciclo de vida de los packs modulares de rúbrica que pertenecen a un curso. */
@Service
public class CourseRubricPackService {
  /** Máximo puntaje permitido para un ancla. */
  private static final int MAX_REFERENCE_SCORE = 100;
  /** Longitud máxima del nombre visible del pack. */
  private static final int MAX_PACK_NAME_LENGTH = 160;
  /** Longitud máxima de una clave de dimensión. */
  private static final int MAX_DIMENSION_KEY_LENGTH = 64;
  /** Longitud máxima del nombre visible de una dimensión. */
  private static final int MAX_DIMENSION_LABEL_LENGTH = 160;
  /** Tipo de recurso que se informa en los conflictos del pack. */
  private static final String RESOURCE_TYPE = "rubricPack";
  /** Detail of the 404 when the pack is not in the course. */
  private static final String PACK_NOT_FOUND = "El pack de rúbrica no existe en el curso";
  /** Detalle de un Golden Set que no es publicado ni del curso. */
  private static final String GOLDEN_SET_NOT_PUBLISHED =
      "Seleccioná un Golden Set publicado del mismo curso";
  /** Detalle de unas anclas baja, media y alta incompletas. */
  private static final String ANCHORS_INCOMPLETE =
      "Cada dimensión debe definir anclas baja, media y alta completas";
  /** Nombre del parámetro que identifica la dimensión inválida. */
  private static final String DIMENSION_KEY = "dimensionKey";
  /** Acceso a familias, versiones y dimensiones de rúbrica. */
  private final CourseRubricPackPort rubrics;
  /** Registro de operaciones auditables del ciclo de vida. */
  private final RubricPackAuditPort audit;
  /** Verifica pertenencia y referencias humanas del Golden Set. */
  private final GoldenSetRubricPackPort goldenSets;
  /** Avisa si la calibración vigente necesita recalibrar tras publicar el pack. */
  private final CalibrationExpirationService expirations;

  /**
   * Construye el servicio.
   * @param rubricsParam repositorio de rúbricas
   * @param auditParam repositorio de auditoría
   * @param goldenSetsParam repositorio de Golden Sets
   * @param expirationsParam aviso de recalibración tras publicar
   */
  public CourseRubricPackService(CourseRubricPackPort rubricsParam, RubricPackAuditPort auditParam,
      GoldenSetRubricPackPort goldenSetsParam, CalibrationExpirationService expirationsParam) {
    this.rubrics = rubricsParam;
    this.audit = auditParam;
    this.goldenSets = goldenSetsParam;
    this.expirations = expirationsParam;
  }

  /**
   * Lista los packs activos del curso.
   * @param courseId curso propietario
   * @return versiones de pack disponibles
   */
  @Transactional(readOnly = true)
  public List<PackVersion> list(UUID courseId) {
    return rubrics.list(courseId).stream().map(CourseRubricPackService::toPackVersion).toList();
  }

  /**
   * Indica si el curso ya tiene una rúbrica activa con ese nombre.
   * @param courseId curso propietario
   * @param name nombre pedido
   * @return true si el nombre ya está tomado
   */
  @Transactional(readOnly = true)
  public boolean nameTaken(UUID courseId, String name) {
    return rubrics.nameTaken(courseId, name);
  }

  /**
   * Obtiene un pack perteneciente al curso.
   * @param courseId curso propietario
   * @param versionId versión solicitada
   * @return versión del pack
   */
  @Transactional(readOnly = true)
  public PackVersion get(UUID courseId, UUID versionId) {
    return rubrics.find(courseId, versionId)
        .map(CourseRubricPackService::toPackVersion)
        .orElseThrow(() -> new ResourceNotFoundException(PACK_NOT_FOUND));
  }

  /**
   * Deja el pack como la rúbrica propia de un desafío: no aparece en la lista de
   * rúbricas del curso.
   * @param courseId curso propietario
   * @param versionId versión del pack recién creado
   * @param challengeId desafío dueño de la rúbrica
   */
  public void ownByChallenge(UUID courseId, UUID versionId, UUID challengeId) {
    if (!rubrics.ownByChallenge(courseId, versionId, challengeId)) {
      throw new ResourceNotFoundException(PACK_NOT_FOUND);
    }
  }

  /**
   * Crea el primer borrador de una familia de pack.
   * @param courseId curso propietario
   * @param input nombre y dimensiones iniciales
   * @param actor docente que realiza la acción
   * @return borrador creado
   */
  @Transactional
  public PackVersion create(UUID courseId, PackInput input, CallerIdentity actor) {
    validateDraft(input);
    var created = rubrics.create(courseId, input.name().trim(), input.dimensions(),
        actor.delegatedUserId());
    recordAudit("rubric_pack.created", created.id(), courseId, actor);
    return toPackVersion(created);
  }

  /**
   * @param courseId curso propietario
   * @param versionId versión a actualizar
   * @param revision revisión esperada
   * @param input contenido nuevo del borrador
   * @param actor docente que realiza la acción
   * @return borrador actualizado
   */
  @Transactional
  public PackVersion update(UUID courseId, UUID versionId, long revision, PackInput input,
      CallerIdentity actor) {
    validateDraft(input);
    if (!rubrics.update(courseId, versionId, revision, input.name().trim(),
        input.dimensions())) {
      throw new RubricDraftService.OptimisticLockException(
          "El borrador fue actualizado en otro dispositivo; recargá antes de guardar");
    }
    var updated = get(courseId, versionId);
    recordAudit("rubric_pack.updated", versionId, courseId, actor);
    return updated;
  }

  /**
   * Publica un borrador válido; no expira la calibración vigente, avisa.
   * @param courseId curso propietario
   * @param versionId versión a publicar
   * @param goldenSetVersionId Golden Set de referencia
   * @param actor docente que realiza la acción
   * @return versión publicada y el aviso de recalibración
   */
  @Transactional
  public PublishedPack publish(UUID courseId, UUID versionId, UUID goldenSetVersionId,
      CallerIdentity actor) {
    var pack = rubrics.find(courseId, versionId)
        .orElseThrow(() -> new ResourceNotFoundException(PACK_NOT_FOUND));
    validateForPublication(pack.dimensions());
    var goldenSet = goldenSets.find(courseId, goldenSetVersionId)
        .filter(set -> "PUBLISHED".equals(set.state()))
        .orElseThrow(() -> goldenSetNotPublished(goldenSetVersionId));
    var keys = pack.dimensions().stream().map(RubricDraftService.DimensionCustomInput::key).toList();
    if (!goldenSets.hasCompleteReferenceScores(goldenSet.id(), keys)) {
      throw new CodedException(
          CatalogCodes.LLM_GOLDEN_SET_REFERENCES_INCOMPLETE,
          "El Golden Set no tiene referencias humanas completas para cada dimensión del pack");
    }
    if (!rubrics.publish(courseId, versionId)) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
          "El pack ya no es un borrador publicable",
          RESOURCE_TYPE);
    }
    recordAudit("rubric_pack.published", versionId, courseId, actor);
    var published = get(courseId, versionId);
    return new PublishedPack(published, expirations.rubricPublished(published.familyId()));
  }

  /**
   * Deriva un Golden Set con las claves del pack ya estampadas.
   * @param courseId curso propietario
   * @param versionId versión del pack que motiva la derivación
   * @param goldenSetVersionId Golden Set publicado del que se parte
   * @param actor docente que realiza la acción
   * @return el nuevo borrador de Golden Set
   */
  @Transactional
  public CourseGoldenSetVersion deriveGoldenSet(UUID courseId, UUID versionId,
      UUID goldenSetVersionId, CallerIdentity actor) {
    var pack = rubrics.find(courseId, versionId)
        .orElseThrow(() -> new ResourceNotFoundException(PACK_NOT_FOUND));
    var goldenSet = goldenSets.find(courseId, goldenSetVersionId)
        .filter(set -> "PUBLISHED".equals(set.state()))
        .orElseThrow(() -> goldenSetNotPublished(goldenSetVersionId));
    var keys = pack.dimensions().stream().map(RubricDraftService.DimensionCustomInput::key).toList();
    var derived = goldenSets.createNextDraft(
            courseId, goldenSet.id(), actor.delegatedUserId(), versionId, keys)
        .orElseThrow(() -> CatalogCodes.resourceConflict(
            CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
            "Sólo una versión publicada del curso puede originar un nuevo borrador",
            "goldenSet"));
    recordAudit("golden_set.derived_for_pack", derived.id(), courseId, actor);
    return derived;
  }

  /**
   * Clona una versión publicada como nuevo borrador.
   * @param courseId curso propietario
   * @param versionId versión publicada de origen
   * @param actor docente que realiza la acción
   * @return nueva versión en borrador
   */
  @Transactional
  public PackVersion nextVersion(UUID courseId, UUID versionId, CallerIdentity actor) {
    var created = rubrics.createNext(courseId, versionId, actor.delegatedUserId())
        .orElseThrow(() -> CatalogCodes.resourceConflict(
            CatalogCodes.LLM_VERSION_SOURCE_NOT_PUBLISHED,
            "Sólo una versión publicada puede originar un nuevo borrador",
            RESOURCE_TYPE));
    recordAudit("rubric_pack.next_version_created", created.id(), courseId, actor);
    return toPackVersion(created);
  }

  /**
   * Da de baja un pack, aunque esté publicado o ya calibrado, con sus casos.
   * @param courseId curso propietario
   * @param versionId versión de la familia a retirar
   * @param actor docente que realiza la acción
   */
  @Transactional
  public void retire(UUID courseId, UUID versionId, CallerIdentity actor) {
    rubrics.find(courseId, versionId)
        .orElseThrow(() -> new ResourceNotFoundException(PACK_NOT_FOUND));
    if (!rubrics.retire(courseId, versionId, actor.delegatedUserId())) {
      throw CatalogCodes.resourceConflict(
          CatalogCodes.LLM_RESOURCE_IN_USE,
          "La rúbrica está en uso: calibrándose, activa en el curso o asignada a un desafío",
          RESOURCE_TYPE);
    }
    recordAudit("rubric_pack.retired", versionId, courseId, actor);
  }

  private static void validateDraft(PackInput input) {
    if (input == null || blank(input.name())) {
      throw CatalogCodes.unprocessable("El nombre del pack es obligatorio", "name",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (input.name().trim().length() > MAX_PACK_NAME_LENGTH) {
      throw CatalogCodes.unprocessable("El nombre del pack es obligatorio", "name",
          CatalogCodes.VALIDATION_TOO_LONG, Map.of("max", MAX_PACK_NAME_LENGTH));
    }
    if (input.dimensions() == null) {
      throw CatalogCodes.unprocessable("Las dimensiones del pack son obligatorias", "dimensions",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    Set<String> keys = new HashSet<>();
    for (var dimension : input.dimensions()) {
      validateDimension(dimension, keys);
    }
  }

  private static void validateForPublication(List<RubricDraftService.DimensionCustomInput> dimensions) {
    RubricRules.validateModularRubric(dimensions.stream()
        .map(dimension -> new RubricValidator.DimensionCustomDefinition(dimension.key(), dimension.weight()))
        .toList());
    for (var dimension : dimensions) {
      var anchors = dimension.anchors();
      if (incomplete(anchors)) {
        throw anchorsInvalid(dimension.key());
      }
    }
  }

  // Una dimensión sin niveles es válida; una con niveles a medias, no.
  private static boolean incomplete(RubricDraftService.Anchors anchors) {
    if (anchors == null || anchors.absent()) {
      return false;
    }
    return !complete(anchors.low()) || !complete(anchors.medium()) || !complete(anchors.high());
  }

  private static CodedException anchorsInvalid(String dimensionKey) {
    return new CodedException(
        CatalogCodes.LLM_RUBRIC_ANCHORS_INVALID, ANCHORS_INCOMPLETE,
        Map.of(DIMENSION_KEY, dimensionKey));
  }

  private static CodedException goldenSetNotPublished(UUID goldenSetVersionId) {
    return new CodedException(
        CatalogCodes.LLM_GOLDEN_SET_NOT_PUBLISHED, GOLDEN_SET_NOT_PUBLISHED,
        Map.of("goldenSetId", String.valueOf(goldenSetVersionId)));
  }

  private static boolean complete(RubricDraftService.Anchor anchor) {
    return anchor != null && !blank(anchor.behavior()) && !blank(anchor.example())
        && anchor.referenceScore() != null && anchor.referenceScore() >= 0
        && anchor.referenceScore() <= MAX_REFERENCE_SCORE;
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  private static void validateDimension(RubricDraftService.DimensionCustomInput dimension,
      Set<String> keys) {
    if (dimension == null || blank(dimension.key()) || blank(dimension.label())
        || blank(dimension.criterion()) || dimension.key().length() > MAX_DIMENSION_KEY_LENGTH
        || !dimension.key().equals(dimension.key().trim())
        || dimension.label().length() > MAX_DIMENSION_LABEL_LENGTH
        || !keys.add(dimension.key().trim())) {
      throw new CodedException(
          CatalogCodes.LLM_RUBRIC_DIMENSIONS_INVALID,
          "Cada dimensión requiere clave, nombre y criterio",
          dimension == null || blank(dimension.key())
              ? Map.of() : Map.of(DIMENSION_KEY, dimension.key()));
    }
    if (dimension.weight() == null || dimension.weight().signum() <= 0
        || dimension.weight().compareTo(BigDecimal.valueOf(MAX_REFERENCE_SCORE)) > 0) {
      throw new CodedException(
          CatalogCodes.LLM_RUBRIC_WEIGHTS_INVALID,
          "Cada peso debe ser mayor que cero y no superar 100",
          Map.of("min", 0, "max", MAX_REFERENCE_SCORE));
    }
    if (incomplete(dimension.anchors())) {
      throw anchorsInvalid(dimension.key());
    }
  }

  private void recordAudit(String event, UUID versionId, UUID courseId, CallerIdentity actor) {
    audit.record(event, versionId, courseId, actor);
  }

  /**
   * Contenido editable de un pack.
   * @param name nombre visible
   * @param dimensions dimensiones configuradas
   */
  public record PackInput(String name, List<RubricDraftService.DimensionCustomInput> dimensions) { }

  public record PackVersion(UUID id, UUID familyId, int version, String name, String state,
      long revision, List<RubricDraftService.DimensionCustomInput> dimensions) { }

  /**
   * Pack publicado con el aviso de recalibración de la calibración vigente.
   * @param pack versión publicada
   * @param recalibration aviso; {@code required} si hace falta recalibrar
   */
  public record PublishedPack(PackVersion pack,
      CalibrationExpirationService.RecalibrationNotice recalibration) { }

  private static PackVersion toPackVersion(CourseRubricPackPort.PackVersion source) {
    return new PackVersion(source.id(), source.familyId(), source.version(), source.name(),
        source.state(), source.revision(), source.dimensions());
  }
}
