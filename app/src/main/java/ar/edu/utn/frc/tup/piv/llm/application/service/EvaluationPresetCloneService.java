package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluationPresetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationPreset;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Applies deep cloning of a community preset to a target course. */
@Service
@SuppressWarnings("PMD.CommentSize")
public class EvaluationPresetCloneService {

  /** Operation name for idempotency. */
  private static final String OPERATION = "evaluation_preset.clone";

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
   * Creates a new evaluation preset clone service.
   * @param presetsParam preset repository
   * @param rubricRepositoryParam rubric repository
   * @param goldenSetRepositoryParam golden set repository
   * @param idempotencyParam idempotency repository
   * @param auditParam audit repository
   * @param mapperParam object mapper
   */
  public EvaluationPresetCloneService(EvaluationPresetRepository presetsParam,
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
   * Clones a preset to a target course.
   * @param presetId preset ID
   * @param targetCourseCohorteId target course/cohorte ID
   * @param actor caller identity
   * @param idempotencyKey idempotency key
   * @param payloadHash hash of the payload
   * @return created rubric version
   */
  @Transactional
  public RubricDraftService.RubricVersion clonePresetToCourse(
      UUID presetId, UUID targetCourseCohorteId, CallerIdentity actor, UUID idempotencyKey, String payloadHash) {
    Optional<JsonNode> replay = idempotency.replay(OPERATION, actor, idempotencyKey, payloadHash);
    if (replay.isPresent()) {
      return parse(replay.get());
    }

    // Get the preset
    PresetDetail preset = presets.findByIdAndVisible(presetId, actor.delegatedUserId())
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El preset no existe"));

    // 1. Clone the rubric using RubricVersionRepository
    var rubricOpt = rubricRepository.findById(preset.rubricVersionId());
    if (rubricOpt.isEmpty() || !"PUBLISHED".equals(rubricOpt.get().state())) {
      throw new IllegalStateException("La rúbrica del preset ya no está disponible");
    }
    var sourceRubric = rubricOpt.get();

    // Create rubric draft in target course
    var newRubricOpt = rubricRepository.createDraftFromPublishedTemplate(
        targetCourseCohorteId, sourceRubric.id(), preset.name(), actor.delegatedUserId());
    if (newRubricOpt.isEmpty()) {
      throw new IllegalStateException("No se pudo crear el borrador de rúbrica en el curso destino");
    }
    var newRubric = newRubricOpt.get();

    UUID goldenSetVersionId = null;
    // 2. Clone the golden set if it exists
    if (preset.goldenSetVersionId() != null) {
      var goldenSetOpt = goldenSetRepository.findDetail(sourceRubric.familyId(), preset.goldenSetVersionId());
      if (goldenSetOpt.isPresent() && "PUBLISHED".equals(goldenSetOpt.get().state())) {
        var sourceGoldenSet = goldenSetOpt.get();
        var newGoldenSetOpt = goldenSetRepository.copyPublishedPlatformVersion(
            targetCourseCohorteId, sourceGoldenSet.id(), actor.delegatedUserId());
        if (newGoldenSetOpt.isPresent()) {
          goldenSetVersionId = newGoldenSetOpt.get().id();
        }
      }
    }

    // 3. Create the new preset in the target course
    UUID newPresetId = UUID.randomUUID();
    Instant now = Instant.now();
    EvaluationPreset newPreset = new EvaluationPreset(
        newPresetId,
        targetCourseCohorteId,
        preset.name(),
        preset.description(),
        preset.visibility(),
        newRubric.id(),
        goldenSetVersionId,
        actor.delegatedUserId(),
        now,
        now);

    presets.save(newPreset);

    // 4. Return the created rubric (so client can continue editing)
    RubricDraftService.RubricVersion response = new RubricDraftService.RubricVersion(
        newRubric.id(),
        newRubric.familyId(),
        newRubric.version(),
        newRubric.name(),
        newRubric.state(),
        newRubric.revision(),
        newRubric.templateOriginVersionId(),
        newRubric.dimensions());

    audit.record("CLONE", "evaluation_preset", presetId, actor,
        "{\"targetCourseCohorteId\":\"" + targetCourseCohorteId + "\"}");

    idempotency.complete(OPERATION, actor, idempotencyKey, newRubric.id(), mapper.valueToTree(response));
    return response;
  }

  private RubricDraftService.RubricVersion parse(JsonNode node) {
    try {
      return mapper.treeToValue(node, RubricDraftService.RubricVersion.class);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo leer la respuesta idempotente del clon", exception);
    }
  }
}
