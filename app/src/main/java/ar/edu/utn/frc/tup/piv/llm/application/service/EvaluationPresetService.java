package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationPreset;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetPage;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Application service for the community evaluation preset library. */
@Service
@SuppressWarnings("PMD.CommentSize")
public class EvaluationPresetService {

  /** Operation name for idempotency. */
  private static final String OPERATION = "evaluation_preset.publish";
  /** Maximum snapshot size in bytes (256 KB). */
  private static final int MAX_SNAPSHOT_BYTES = 256 * 1024;

  /** Preset repository. */
  private final EvaluationPresetRepository presets;
  /** Rubric version repository. */
  private final RubricVersionRepository rubricRepository;
  /** Course golden set repository. */
  private final CourseGoldenSetRepository goldenSetRepository;
  /** Idempotency repository. */
  private final IdempotencyRepository idempotency;
  /** Audit repository. */
  private final AuditRepository audit;
  /** JSON object mapper. */
  private final ObjectMapper mapper;

  /**
   * Creates a new evaluation preset service.
   * @param presetsParam preset repository
   * @param rubricRepositoryParam rubric repository
   * @param goldenSetRepositoryParam golden set repository
   * @param idempotencyParam idempotency repository
   * @param auditParam audit repository
   * @param mapperParam object mapper
   */
  public EvaluationPresetService(EvaluationPresetRepository presetsParam,
      RubricVersionRepository rubricRepositoryParam,
      CourseGoldenSetRepository goldenSetRepositoryParam,
      IdempotencyRepository idempotencyParam,
      AuditRepository auditParam,
      ObjectMapper mapperParam) {
    this.presets = presetsParam;
    this.rubricRepository = rubricRepositoryParam;
    this.goldenSetRepository = goldenSetRepositoryParam;
    this.idempotency = idempotencyParam;
    this.audit = auditParam;
    this.mapper = mapperParam;
  }

  /**
   * Finds presets available to the actor.
   * @param actor caller identity
   * @param query optional search query
   * @param page page number
   * @param size page size
   * @return paginated preset page
   */
  @Transactional(readOnly = true)
  public PresetPage findAvailable(CallerIdentity actor, String query, int page, int size) {
    if (page < 0 || size <= 0) {
      throw new IllegalArgumentException("La página y el tamaño deben ser válidos");
    }
    int total = presets.countAvailable(actor.delegatedUserId(), query);
    if (total == 0) {
      return new PresetPage(java.util.List.of(), 0, page, size);
    }
    return new PresetPage(
        presets.findAvailable(actor.delegatedUserId(), query, page, size),
        total, page, size);
  }

  /**
   * Finds a preset by ID.
   * @param id preset ID
   * @param actor caller identity
   * @return preset detail
   */
  @Transactional(readOnly = true)
  public PresetDetail findById(UUID id, CallerIdentity actor) {
    return presets.findByIdAndVisible(id, actor.delegatedUserId())
        .orElseThrow(() -> new ResourceNotFoundException("El preset no existe"));
  }

  /**
   * Publishes a new evaluation preset.
   * @param command publish command
   * @param actor caller identity
   * @param idempotencyKey idempotency key
   * @return created preset detail
   */
  @Transactional
  public PresetDetail publish(PublishPresetCommand command, CallerIdentity actor, UUID idempotencyKey) {
    String hash = hash(command);
    Optional<JsonNode> replay = idempotency.replay(OPERATION, actor, idempotencyKey, hash);
    if (replay.isPresent()) {
      return parse(replay.get());
    }

    // Validate that the rubric exists, is published, and is of the correct type
    var rubricOpt = rubricRepository.findById(command.sourceRubricVersionId());
    if (rubricOpt.isEmpty() || !"PUBLISHED".equals(rubricOpt.get().state())) {
      throw new IllegalArgumentException("La rúbrica origen debe estar publicada");
    }
    var rubric = rubricOpt.get();

    // Validate that the golden set exists and is published (if provided)
    UUID goldenSetVersionId = command.sourceGoldenSetVersionId();
    Optional<GoldenSetDetail> goldenSetDetailOpt = Optional.empty();
    if (goldenSetVersionId != null) {
      goldenSetDetailOpt = goldenSetRepository.findDetail(rubric.familyId(), goldenSetVersionId);
      if (goldenSetDetailOpt.isEmpty() || !"PUBLISHED".equals(goldenSetDetailOpt.get().state())) {
        throw new IllegalArgumentException("El Golden Set origen debe estar publicado");
      }
      if (!rubric.familyId().equals(goldenSetDetailOpt.get().familyId())) {
        throw new IllegalArgumentException("La rúbrica y el Golden Set deben pertenecer a la misma familia");
      }
    }

    // Build snapshots
    ObjectNode rubricSnapshot = mapper.createObjectNode();
    rubricSnapshot.put("id", rubric.id().toString());
    rubricSnapshot.put("familyId", rubric.familyId().toString());
    rubricSnapshot.put("version", rubric.version());
    rubricSnapshot.put("name", rubric.name());
    rubricSnapshot.put("state", rubric.state());
    rubricSnapshot.put("revision", rubric.revision());
    if (rubric.templateOriginVersionId() != null) {
      rubricSnapshot.put("templateOriginVersionId", rubric.templateOriginVersionId().toString());
    }
    rubricSnapshot.put("kind", rubricRepository.rubricKindOf(rubric.id()));
    rubricSnapshot.put("userPrompt", rubricRepository.userPromptOf(rubric.id()));
    rubricSnapshot.set("dimensions", mapper.valueToTree(rubric.dimensions()));
    validateSnapshotSize(rubricSnapshot);

    JsonNode goldenSetSnapshot = null;
    if (goldenSetDetailOpt.isPresent()) {
      var detail = goldenSetDetailOpt.get();
      ObjectNode node = mapper.createObjectNode();
      node.put("id", detail.id().toString());
      node.put("familyId", detail.familyId().toString());
      node.put("versionNo", detail.version());
      node.put("state", detail.state());
      if (detail.basedOnVersionId() != null) {
        node.put("basedOnVersionId", detail.basedOnVersionId().toString());
      }
      node.set("cases", mapper.valueToTree(detail.cases()));
      validateSnapshotSize(node);
      goldenSetSnapshot = node;
    }

    UUID presetId = UUID.randomUUID();
    Instant now = Instant.now();
    EvaluationPreset preset = new EvaluationPreset(
        presetId,
        rubric.familyId(),
        command.name(),
        command.description(),
        command.visibility(),
        rubric.id(),
        goldenSetVersionId,
        actor.delegatedUserId(),
        now,
        now);

    EvaluationPreset saved = presets.save(preset);

    PresetDetail detail = new PresetDetail(
        saved.id(),
        saved.cursoCohorteId(),
        saved.name(),
        saved.description(),
        saved.visibility(),
        saved.rubricVersionId(),
        saved.goldenSetVersionId(),
        saved.createdByUserId(),
        saved.createdAt(),
        saved.updatedAt(),
        rubricSnapshot,
        goldenSetSnapshot);

    audit.record("PUBLISH", "evaluation_preset", saved.id(), actor,
        "{\"sourceRubricVersionId\":\"" + command.sourceRubricVersionId()
            + "\",\"sourceGoldenSetVersionId\":" + (goldenSetVersionId == null ? "null" : "\"" + goldenSetVersionId + "\"") + "}");

    idempotency.complete(OPERATION, actor, idempotencyKey, saved.id(), mapper.valueToTree(detail));
    return detail;
  }

  private void validateSnapshotSize(JsonNode snapshot) {
    int bytes = snapshot.toString().getBytes(StandardCharsets.UTF_8).length;
    if (bytes > MAX_SNAPSHOT_BYTES) {
      throw new SnapshotSizeException("El snapshot excede el límite de 256 KB");
    }
  }

  private PresetDetail parse(JsonNode node) {
    try {
      return mapper.treeToValue(node, PresetDetail.class);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo leer la respuesta idempotente del preset", exception);
    }
  }

  private String hash(PublishPresetCommand command) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      JsonNode node = mapper.valueToTree(command);
      return HexFormat.of().formatHex(digest.digest(node.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /**
   * Command to publish a preset.
   * @param name preset name
   * @param description preset description
   * @param visibility preset visibility
   * @param sourceRubricVersionId source rubric version ID
   * @param sourceGoldenSetVersionId source golden set version ID
   */
  public record PublishPresetCommand(
      String name,
      String description,
      PresetVisibility visibility,
      UUID sourceRubricVersionId,
      UUID sourceGoldenSetVersionId
  ) {
  }

  /** Exception thrown when snapshot exceeds size limit. */
  public static class SnapshotSizeException extends RuntimeException {
    /** Serial version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates a new snapshot size exception.
     * @param message detail message
     */
    public SnapshotSizeException(String message) {
      super(message);
    }
  }
}
