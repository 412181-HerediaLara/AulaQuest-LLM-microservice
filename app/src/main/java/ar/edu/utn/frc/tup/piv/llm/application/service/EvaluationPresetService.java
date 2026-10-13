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
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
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
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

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
    this.idempotency = idempotencyParam;
    this.audit = auditParam;
    this.memberships = membershipsParam;
    this.mapper = mapperParam;
  }

  /** @param actor llamador autenticado.
   * @param query texto a buscar, opcional.
   * @param page número de página (desde 0).
   * @param size tamaño de página (1..100).
   * @return página de plantillas públicas y privadas propias. */
  @Transactional(readOnly = true)
  public PresetPage findAvailable(CallerIdentity actor, String query, int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("page debe ser >= 0 y size entre 1 y 100");
    }
    int total = presets.countAvailable(actor.delegatedUserId(), query);
    return new PresetPage(
        total == 0 ? List.of() : presets.findAvailable(actor.delegatedUserId(), query, page, size),
        total,
        page,
        size);
  }

  /** @param id plantilla buscada.
   * @param actor llamador autenticado.
   * @return la plantilla completa; una privada ajena da 404, como inexistente. */
  @Transactional(readOnly = true)
  public PresetDetail findById(UUID id, CallerIdentity actor) {
    return presets
        .findByIdAndVisible(id, actor.delegatedUserId())
        .orElseThrow(() -> new ResourceNotFoundException("La plantilla no existe"));
  }

  /** Publica la foto de una rúbrica modular y de un Golden Set opcional del
   * mismo curso. Solo puede hacerlo un docente activo del curso de origen.
   * @param command datos de la plantilla.
   * @param actor llamador autenticado.
   * @param idempotencyKey clave de idempotencia.
   * @return la plantilla creada, o la misma respuesta si la clave se repite. */
  @Transactional
  public PresetDetail publish(PublishPresetCommand command, CallerIdentity actor, UUID idempotencyKey) {
    Optional<JsonNode> replay =
        idempotency.replay(OPERATION_PUBLISH, actor, idempotencyKey, sha256(mapper.valueToTree(command).toString()));
    if (replay.isPresent()) {
      return convert(replay.get(), PresetDetail.class);
    }
    RubricSource rubric =
        presets
            .findPublishedModularRubric(command.sourceRubricVersionId())
            .orElseThrow(
                () -> new IllegalArgumentException(
                    "La rúbrica origen debe ser una rúbrica modular publicada de un curso"));
    if (!memberships.membership(rubric.courseId(), actor.delegatedUserId(), actor).isActiveTeacher()) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "El actor no puede administrar el curso origen");
    }
    String userPrompt = rubric.userPrompt() == null ? "" : rubric.userPrompt();
    ObjectNode rubricSnapshot = mapper.createObjectNode();
    rubricSnapshot.put("kind", MODULAR_KIND);
    rubricSnapshot.put("name", rubric.name());
    rubricSnapshot.put("userPrompt", userPrompt);
    rubricSnapshot.set("dimensions", rubric.dimensions());
    requireWithinLimit(rubricSnapshot);
    ObjectNode goldenSetSnapshot = null;
    if (command.sourceGoldenSetVersionId() != null) {
      GoldenSetSource goldenSet =
          presets
              .findPublishedGoldenSet(command.sourceGoldenSetVersionId())
              .orElseThrow(() -> new IllegalArgumentException("El Golden Set origen debe estar publicado"));
      if (!rubric.courseId().equals(goldenSet.courseId())) {
        throw new IllegalArgumentException("La rúbrica y el Golden Set deben pertenecer al mismo curso");
      }
      goldenSetSnapshot = mapper.createObjectNode();
      goldenSetSnapshot.set("cases", goldenSet.cases());
      requireWithinLimit(goldenSetSnapshot);
    }
    // Microsegundos = precisión de timestamptz: la respuesta iguala lo guardado.
    PresetDetail preset =
        new PresetDetail(
            UUID.randomUUID(),
            command.title().trim(),
            command.description().trim(),
            actor.delegatedUserId(),
            command.authorName().trim(),
            command.visibility(),
            rubricSnapshot,
            userPrompt,
            goldenSetSnapshot,
            Instant.now().truncatedTo(ChronoUnit.MICROS));
    presets.save(preset);
    ObjectNode details = mapper.createObjectNode();
    details.put("sourceCourseId", rubric.courseId().toString());
    details.put("sourceRubricVersionId", command.sourceRubricVersionId().toString());
    details.put(
        "sourceGoldenSetVersionId",
        command.sourceGoldenSetVersionId() == null ? null : command.sourceGoldenSetVersionId().toString());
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
    Optional<JsonNode> replay =
        idempotency.replay(OPERATION_CLONE, actor, idempotencyKey, sha256(presetId + "|" + targetCourseId));
    if (replay.isPresent()) {
      return convert(replay.get(), ClonedRubric.class);
    }
    PresetDetail preset = findById(presetId, actor);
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

  /** @param title título visible.
   * @param description descripción.
   * @param authorName nombre del autor.
   * @param visibility visibilidad.
   * @param sourceRubricVersionId rúbrica modular publicada de origen.
   * @param sourceGoldenSetVersionId Golden Set del mismo curso, opcional. */
  public record PublishPresetCommand(
      String title,
      String description,
      String authorName,
      PresetVisibility visibility,
      UUID sourceRubricVersionId,
      UUID sourceGoldenSetVersionId) { }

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

  /** El snapshot supera el tamaño permitido; responde 422 como dato inválido. */
  public static class SnapshotSizeException extends IllegalArgumentException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle expuesto en la respuesta. */
    public SnapshotSizeException(String message) {
      super(message);
    }
  }
}
