package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.ClonedDraft;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.DimensionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.GoldenSetSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.GoldenSetSource;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.RubricSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository.RubricSource;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationPresetCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetPage;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Biblioteca comunitaria de plantillas: catálogo, publicación y clonado. */
@Service
public class EvaluationPresetService {
  /** Operación idempotente de publicación. */
  private static final String OPERATION_PUBLISH = "evaluation_preset.publish";
  /** Operación idempotente de clonado. */
  private static final String OPERATION_CLONE = "evaluation_preset.clone";
  /** Tipo de recurso registrado en la auditoría. */
  private static final String RESOURCE_TYPE = "evaluation_preset";
  /** Tipo de la rúbrica de origen y de la rúbrica clonada. */
  private static final String MODULAR_KIND = "MODULAR_CUSTOM";
  /** Tamaño de página máximo, igual al del contrato. */
  private static final int MAX_PAGE_SIZE = 100;
  /** Tamaño máximo de cada snapshot serializado (256 KB). */
  private static final int MAX_SNAPSHOT_BYTES = 256 * 1024;

  /** Persistencia de plantillas y del clonado. */
  private final EvaluationPresetRepository presets;
  /** Catálogo visible al usuario y al conjunto de cursos autorizados. */
  private final EvaluationPresetCatalogPort catalog;
  /** Registro de claves de idempotencia. */
  private final IdempotencyRepository idempotency;
  /** Auditoría de publicaciones y clonados. */
  private final AuditRepository audit;
  /** Membresías de curso, dueñas de courses-service. */
  private final CourseMembershipPort memberships;
  /** Serializa snapshots, hashes y respuestas idempotentes. */
  private final ObjectMapper mapper;

  /** @param presetsParam persistencia de plantillas.
   * @param idempotencyParam registro de idempotencia.
   * @param auditParam auditoría.
   * @param membershipsParam membresías de curso.
   * @param mapperParam serializador JSON. */
  public EvaluationPresetService(
      EvaluationPresetRepository presetsParam,
      IdempotencyRepository idempotencyParam,
      AuditRepository auditParam,
      CourseMembershipPort membershipsParam,
      ObjectMapper mapperParam) {
    this.presets = presetsParam;
    this.catalog = presetsParam;
    this.idempotency = idempotencyParam;
    this.audit = auditParam;
    this.memberships = membershipsParam;
    this.mapper = mapperParam;
  }

  /** @param actor llamador autenticado.
   * @param query texto a buscar, opcional.
   * @param page número de página (desde 0).
   * @param size tamaño de página (1..100).
   * @return visible preset page. */
  @Transactional(readOnly = true)
  public PresetPage findAvailable(CallerIdentity actor, String query, int page, int size) {
    return findAvailable(actor, null, query, page, size);
  }

  /** @param actor caller
   * @param courseId authorized COURSE scope
   * @param query text filter
   * @param page zero-based page
   * @param size bounded size
   * @return visible preset page */
  @Transactional(readOnly = true)
  public PresetPage findAvailable(
      CallerIdentity actor, UUID courseId, String query, int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw pagingError(page, size);
    }
    List<UUID> courseIds = CoursePresetAccess.authorizedCourseIds(courseId, actor, memberships);
    int total = catalog.countAvailable(actor.delegatedUserId(), courseIds, query);
    return new PresetPage(
        total == 0
            ? List.of()
            : catalog.findAvailable(actor.delegatedUserId(), courseIds, query, page, size),
        total,
        page,
        size);
  }

  /** @param id plantilla buscada.
   * @param actor llamador autenticado.
   * @return la plantilla completa; una privada ajena da 404, como inexistente. */
  @Transactional(readOnly = true)
  public PresetDetail findById(UUID id, CallerIdentity actor) {
    return findById(id, null, actor);
  }

  /** Reads a visible preset, optionally including one authorized course.
   * @param id preset identifier
   * @param courseId optional course scope for COURSE visibility
   * @param actor authenticated caller
   * @return visible preset
   */
  @Transactional(readOnly = true)
  public PresetDetail findById(UUID id, UUID courseId, CallerIdentity actor) {
    return catalog
        .findByIdAndVisible(id, actor.delegatedUserId(),
            CoursePresetAccess.authorizedCourseIds(courseId, actor, memberships))
        .orElseThrow(() -> new ResourceNotFoundException("La plantilla no existe"));
  }

  /** Publicar copia contenido del curso: el docente de solo lectura, o al que
   * Cursos niega la escritura, no publica; un can_write ausente no bloquea.
   * @param membership membresía del actor en el curso de origen.
   * @return si el actor puede publicar desde ese curso. */
  private static boolean canPublishFrom(CourseMembershipPort.Membership membership) {
    return membership.isActiveCourseTeacher()
        && !"PROFESSOR_READ_ONLY".equalsIgnoreCase(membership.role().trim())
        && !Boolean.FALSE.equals(membership.canWrite());
  }

  /** Publica la foto de una rúbrica modular y de un Golden Set opcional del
   * mismo curso. Solo puede hacerlo un docente activo del curso de origen.
   * @param command datos de la plantilla.
   * @param actor llamador autenticado.
   * @param idempotencyKey clave de idempotencia.
   * @return la plantilla creada, o la misma respuesta si la clave se repite. */
  @Transactional
  public PresetDetail publish(PublishPresetCommand command, CallerIdentity actor, UUID idempotencyKey) {
    if (command.visibility() == PresetVisibility.COURSE && command.courseId() == null) {
      throw new InvalidPresetVisibilityException("COURSE requiere course_id");
    }
    if (command.visibility() != PresetVisibility.COURSE && command.courseId() != null) {
      throw new InvalidPresetVisibilityException("course_id solo corresponde a visibilidad COURSE");
    }
    if (command.visibility() == PresetVisibility.COURSE
        && !memberships.membership(command.courseId(), actor.delegatedUserId(), actor).isActiveCourseTeacher()) {
      throw new CourseVisibilityException("COURSE requiere un curso administrable por el actor");
    }
    Optional<JsonNode> replay =
        idempotency.replay(OPERATION_PUBLISH, actor, idempotencyKey, sha256(mapper.valueToTree(command).toString()));
    if (replay.isPresent()) {
      return convert(replay.get(), PresetDetail.class);
    }
    RubricSource rubric =
        presets
            .findPublishedModularRubric(command.sources().rubricVersionId())
            .orElseThrow(
                () -> new CodedException(
                    CatalogCodes.LLM_PRESET_SOURCE_RUBRIC_INVALID,
                    "La rúbrica origen debe ser una rúbrica modular publicada de un curso"));
    var sourceCourse = rubric.courseId();
    if (!canPublishFrom(memberships.membership(sourceCourse, actor.delegatedUserId(), actor))) {
      throw new CodedException(
          CatalogCodes.LLM_COURSE_NOT_TEACHER,
          "El actor no puede administrar el curso origen",
          Map.of("courseId", sourceCourse.toString()));
    }
    String userPrompt = rubric.userPrompt() == null ? "" : rubric.userPrompt();
    ObjectNode rubricSnapshot = mapper.createObjectNode();
    rubricSnapshot.put("kind", MODULAR_KIND);
    rubricSnapshot.put("name", rubric.name());
    rubricSnapshot.put("userPrompt", userPrompt);
    rubricSnapshot.set("dimensions", rubric.dimensions());
    requireWithinLimit(rubricSnapshot);
    ObjectNode goldenSetSnapshot = null;
    if (command.sources().goldenSetVersionId() != null) {
      GoldenSetSource goldenSet =
          presets
              .findPublishedGoldenSet(command.sources().goldenSetVersionId())
              .orElseThrow(
                  () -> new CodedException(
                      CatalogCodes.LLM_GOLDEN_SET_NOT_PUBLISHED,
                      "El Golden Set origen debe estar publicado",
                      Map.of("goldenSetId", command.sources().goldenSetVersionId().toString())));
      if (!rubric.courseId().equals(goldenSet.courseId())) {
        throw new CodedException(
            CatalogCodes.LLM_RESOURCES_COURSE_MISMATCH,
            "La rúbrica y el Golden Set deben pertenecer al mismo curso");
      }
      goldenSetSnapshot = mapper.createObjectNode();
      goldenSetSnapshot.set("cases", goldenSet.cases());
      requireWithinLimit(goldenSetSnapshot);
    }
    // Microsegundos = precisión de timestamptz: la respuesta iguala lo
    // guardado.
    PresetDetail preset =
        new PresetDetail(
            UUID.randomUUID(),
            command.title().trim(),
            command.description().trim(),
            actor.delegatedUserId(),
            command.authorName().trim(),
            command.visibility(),
            command.courseId(),
            rubricSnapshot,
            userPrompt,
            goldenSetSnapshot,
            Instant.now().truncatedTo(ChronoUnit.MICROS));
    presets.save(preset);
    ObjectNode details = mapper.createObjectNode();
    details.put("sourceCourseId", rubric.courseId().toString());
    details.put("sourceRubricVersionId", command.sources().rubricVersionId().toString());
    details.put(
        "sourceGoldenSetVersionId",
        command.sources().goldenSetVersionId() == null
            ? null : command.sources().goldenSetVersionId().toString());
    audit.record("PUBLISH", RESOURCE_TYPE, preset.id(), actor, details.toString());
    idempotency.complete(OPERATION_PUBLISH, actor, idempotencyKey, preset.id(), mapper.valueToTree(preset));
    return preset;
  }

  /** Clona en profundidad una plantilla visible hacia un curso.
   * @param presetId plantilla a clonar.
   * @param targetCourseId curso destino.
   * @param actor docente del curso destino, ya autorizado por el controlador.
   * @param idempotencyKey clave de idempotencia.
   * @return el borrador de rúbrica creado, para seguir editándolo. */
  @Transactional
  public ClonedRubric clonePresetToCourse(
      UUID presetId, UUID targetCourseId, CallerIdentity actor, UUID idempotencyKey) {
    // Crea borradores nuevos (rúbrica MODULAR_CUSTOM y, si hay, Golden Set) en
    // el curso destino. La plantilla de origen no se modifica.
    PresetDetail preset = findById(presetId, targetCourseId, actor);
    Optional<JsonNode> replay =
        idempotency.replay(OPERATION_CLONE, actor, idempotencyKey, sha256(presetId + "|" + targetCourseId));
    if (replay.isPresent()) {
      return convert(replay.get(), ClonedRubric.class);
    }
    RubricSnapshot rubric = convert(preset.rubricSnapshot(), RubricSnapshot.class);
    ClonedDraft draft =
        presets.createModularRubricDraft(
            targetCourseId, preset.title(), preset.suggestedUserPrompt(), actor.delegatedUserId());
    presets.insertCustomDimensions(draft.versionId(), rubric.dimensions());
    if (preset.goldenSetSnapshot() != null) {
      GoldenSetSnapshot goldenSet = convert(preset.goldenSetSnapshot(), GoldenSetSnapshot.class);
      presets.createGoldenSetDraft(targetCourseId, preset.title(), goldenSet.cases(), actor.delegatedUserId());
    }
    ClonedRubric response =
        new ClonedRubric(
            draft.versionId(),
            draft.familyId(),
            1,
            preset.title(),
            "DRAFT",
            1L,
            MODULAR_KIND,
            preset.suggestedUserPrompt(),
            rubric.dimensions().stream().map(this::toCustomDimension).toList());
    ObjectNode details = mapper.createObjectNode();
    details.put("targetCourseId", targetCourseId.toString());
    details.put("rubricVersionId", draft.versionId().toString());
    audit.record("CLONE", RESOURCE_TYPE, presetId, actor, details.toString());
    idempotency.complete(OPERATION_CLONE, actor, idempotencyKey, draft.versionId(), mapper.valueToTree(response));
    return response;
  }

  private RubricDraftService.DimensionCustomInput toCustomDimension(DimensionSnapshot dimension) {
    return new RubricDraftService.DimensionCustomInput(
        dimension.key(),
        dimension.label(),
        dimension.criterion(),
        convert(dimension.anchors(), RubricDraftService.Anchors.class),
        dimension.weight());
  }

  private static CodedException pagingError(int page, int size) {
    var errors = new ArrayList<Map<String, Object>>();
    if (page < 0) {
      errors.add(
          CatalogCodes.fieldError("page", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 0)));
    }
    if (size < 1 || size > MAX_PAGE_SIZE) {
      errors.add(
          CatalogCodes.fieldError(
              "size", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", MAX_PAGE_SIZE)));
    }
    return CatalogCodes.unprocessable("page debe ser >= 0 y size entre 1 y 100", errors);
  }

  private void requireWithinLimit(JsonNode snapshot) {
    if (snapshot.toString().getBytes(StandardCharsets.UTF_8).length > MAX_SNAPSHOT_BYTES) {
      throw new SnapshotSizeException("El snapshot excede el límite de 256 KB");
    }
  }

  private <T> T convert(JsonNode node, Class<T> type) {
    try {
      return mapper.treeToValue(node, type);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo leer un snapshot o respuesta guardada", exception);
    }
  }

  private static String sha256(String payload) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** @param title title
   * @param description details
   * @param authorName author
   * @param visibility scope
   * @param courseId course
   * @param sources source version identifiers */
  public record PublishPresetCommand(
      String title,
      String description,
      String authorName,
      PresetVisibility visibility,
      UUID courseId,
      PresetSources sources) { }

  /** @param rubricVersionId published rubric version
   * @param goldenSetVersionId optional published Golden Set version */
  public record PresetSources(UUID rubricVersionId, UUID goldenSetVersionId) { }

  // Borrador creado por el clonado, con la forma de RubricVersion del contrato
  // (state DRAFT, rubricKind MODULAR_CUSTOM).
  public record ClonedRubric(
      UUID id,
      UUID familyId,
      int version,
      String name,
      String state,
      long revision,
      String rubricKind,
      String userPrompt,
      List<RubricDraftService.DimensionCustomInput> customDimensions) { }

  /** El snapshot supera el tamaño permitido; responde 413. */
  public static class SnapshotSizeException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle expuesto en la respuesta. */
    public SnapshotSizeException(String message) {
      super(message);
    }
  }

  /** COURSE visibility requires an active teacher membership for the course. */
  public static class CourseVisibilityException extends RuntimeException {
    /** Serialización estable para la excepción de aplicación. */
    private static final long serialVersionUID = 1L;

    /** @param message motivo del rechazo. */
    public CourseVisibilityException(String message) {
      super(message);
    }
  }

  /** Invalid relationship between visibility and course id. */
  public static class InvalidPresetVisibilityException extends IllegalArgumentException {
    /** Serialización estable para la excepción de validación. */
    private static final long serialVersionUID = 1L;

    /** @param message motivo de la validación. */
    public InvalidPresetVisibilityException(String message) {
      super(message);
    }
  }
}
