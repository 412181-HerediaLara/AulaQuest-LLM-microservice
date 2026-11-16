package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ReferenceScoreSource;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Valida un bundle (v1 o v2) y crea, en una sola transacción y como
 * borrador, la rúbrica, el golden set, las skills y la calibración.
 * No publica ni lanza corridas: eso queda para
 * {@code POST /{draftId}/runs}. Reutiliza los servicios de la
 * confirmación de rúbricas.
 */
@Service
public class CalibrationBundleDraftService {
  /** Nombre por defecto cuando el bundle no trae {@code context.rubric_name}. */
  static final String DEFAULT_NAME_PREFIX = "Rúbrica del bundle ";
  /** Límite de nombre de rúbrica del curso. */
  private static final int MAX_NAME = 160;
  /** Límite de nombre y descripción de skill. */
  private static final int MAX_SKILL_KEY = 60;
  /** Largo del sufijo aleatorio de la clave de una skill en línea. */
  private static final int SUFFIX_LENGTH = 8;
  /** Clave de contexto que nombra la rúbrica. */
  static final String RUBRIC_NAME_CONTEXT = "rubric_name";
  /** Origen con el que se guardan los bundles v1 y v2 que llegan por esta vía. */
  static final RubricAuthoringOrigin ORIGIN = RubricAuthoringOrigin.EXTERNAL_AI;
  /** Fábrica de nodos JSON. */
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  /** Packs de rúbrica del curso. */
  private final CourseRubricPackService packs;
  /** Golden sets del curso. */
  private final CourseGoldenSetService goldenSets;
  /** Aprobación del prompt del docente. */
  private final BundlePromptApprover prompts;
  /** Borradores de calibración. */
  private final CalibrationDraftService calibrations;
  /** Bloqueo por clave de idempotencia. */
  private final RubricConfirmationLookupPort confirmations;
  /** Alta de skills en línea. */
  private final SkillManagementUseCase skills;
  /** Versiones de skills del catálogo. */
  private final SkillVersionPort skillVersions;

  /** @param packsParam packs de rúbrica
   * @param goldenSetsParam golden sets
   * @param promptsParam aprobación de prompts
   * @param calibrationsParam borradores de calibración
   * @param confirmationsParam bloqueo por idempotencia
   * @param skillSupport altas y versiones de skills */
  public CalibrationBundleDraftService(CourseRubricPackService packsParam, CourseGoldenSetService goldenSetsParam,
      BundlePromptApprover promptsParam, CalibrationDraftService calibrationsParam,
      RubricConfirmationLookupPort confirmationsParam, BundleSkillSupport skillSupport) {
    this.packs = packsParam;
    this.goldenSets = goldenSetsParam;
    this.prompts = promptsParam;
    this.calibrations = calibrationsParam;
    this.confirmations = confirmationsParam;
    this.skills = skillSupport.skills();
    this.skillVersions = skillSupport.versions();
  }

  /**
   * Valida sin guardar nada.
   *
   * @param bundle bundle en JSON, v1 o v2
   * @return errores y avisos con su ruta
   */
  public BundleValidation validate(JsonNode bundle) {
    return RubricBundleValidator.validateAny(bundle);
  }

  /**
   * Crea el borrador completo. La misma clave devuelve lo ya creado.
   * @param courseId curso
   * @param idempotencyKey clave del pedido
   * @param bundle bundle en JSON, v1 o v2
   * @param actor docente, con su traza
   * @return ids creados y avisos; un bundle inválido no crea nada
   */
  @Transactional
  public Created create(UUID courseId, UUID idempotencyKey, JsonNode bundle, CallerIdentity actor) {
    confirmations.lockKey(courseId, idempotencyKey);
    String requestHash = requestHash(bundle);
    Optional<UUID> previous = calibrations.findIdByCreationKey(courseId, idempotencyKey, actor);
    if (previous.isPresent()) {
      requireSameRequest(courseId, idempotencyKey, actor, requestHash);
      return replay(previous.get(), actor);
    }
    BundleValidation validation = validate(bundle);
    if (!validation.valid()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, validation.errors());
    }
    // Las skills van antes de guardar nada: una de catálogo sin versión
    // publicada corta el pedido sin efectos.
    List<UUID> skillIds = skillIds(validation, courseId, actor);
    RubricBundle rubric = rubricBundle(validation);
    var saved = BundlePacks.save(new BundlePacks.Stores(packs, goldenSets), courseId,
        new BundlePacks.Content(name(validation), null, rubric), actor);
    var pack = saved.pack();
    var goldenSet = goldenSets.createPreparedDraft(courseId, saved.goldenSetName(),
        new CourseGoldenSetService.PreparedFor(pack.id(), rubric.keys()), actor);
    for (GoldenSetCaseInput input : cases(validation, rubric.keys())) {
      goldenSets.addCase(courseId, goldenSet.id(), input, actor);
    }
    if (validation.v2() != null && hasText(validation.v2().teacherPrompt())) {
      prompts.approve(courseId, pack.id(), validation.v2().teacherPrompt(), rubric, actor);
    }
    UUID challengeId = validation.v2() != null && validation.v2().kind() == BundleKind.CHALLENGE
        ? validation.v2().challengeId() : null;
    CalibrationDraft draft = calibrations.create(courseId, challengeId, RubricBundleConfirmationService.BASELINE,
        new ResourceSelection(pack.id(), goldenSet.id(), challengeId, skillIds), actor);
    calibrations.bindCreationKey(draft.draftId(), idempotencyKey, requestHash);
    return new Created(draft.draftId(), pack.id(), goldenSet.id(), skillIds, validation.warnings());
  }

  // La misma clave con otro cuerpo no repite ni reemplaza lo creado:
  // es un conflicto.
  private void requireSameRequest(UUID courseId, UUID idempotencyKey, CallerIdentity actor, String requestHash) {
    calibrations.findCreationRequestHash(courseId, idempotencyKey, actor)
        .filter(stored -> !stored.equals(requestHash))
        .ifPresent(stored -> {
          throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
              "La Idempotency-Key fue usada con otro bundle");
        });
  }

  // Huella SHA-256 del cuerpo tal como llegó, para detectar una clave
  // reutilizada con otro contenido.
  static String requestHash(JsonNode bundle) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(String.valueOf(bundle).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 no disponible", impossible);
    }
  }

  private Created replay(UUID draftId, CallerIdentity actor) {
    ResourceSelection selection = calibrations.getResourceSelection(draftId, actor);
    return new Created(draftId, selection.rubricVersionId(), selection.goldenSetVersionId(),
        selection.skillVersionIds(), List.of());
  }

  static RubricBundle rubricBundle(BundleValidation validation) {
    if (validation.v1() != null) {
      return withOrigin(validation.v1());
    }
    RubricBundleV2 v2 = validation.v2();
    List<RubricDimensionSpec> dimensions = v2.dimensions().stream()
        .map(d -> new RubricDimensionSpec(d.key(), d.name(), d.weight(), d.description(), d.anchors()))
        .toList();
    return new RubricBundle(dimensions, List.of(), new RubricBundle.Provenance(ORIGIN, null, null));
  }

  private static RubricBundle withOrigin(RubricBundle v1) {
    return new RubricBundle(v1.dimensions(), v1.goldenCases(), new RubricBundle.Provenance(ORIGIN, null, null));
  }

  static String name(BundleValidation validation) {
    String fromContext = validation.v2() == null || validation.v2().context() == null ? null
        : validation.v2().context().get(RUBRIC_NAME_CONTEXT);
    if (hasText(fromContext)) {
      String trimmed = fromContext.trim();
      if (trimmed.length() > MAX_NAME) {
        throw CatalogCodes.unprocessable("rubric_name tiene más de 160 caracteres", "context/rubric_name",
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
      }
      return trimmed;
    }
    return DEFAULT_NAME_PREFIX + ZonedDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
  }

  static List<GoldenSetCaseInput> cases(BundleValidation validation, List<String> keys) {
    if (validation.v2() == null) {
      return BundleResources.cases(validation.v1()).stream()
          .map(c -> withSources(c, keys)).toList();
    }
    List<GoldenSetCaseInput> inputs = new ArrayList<>();
    for (RubricBundleV2.GoldenCase item : validation.v2().goldenCases()) {
      inputs.add(caseV2(item, keys));
    }
    return inputs;
  }

  private static GoldenSetCaseInput caseV2(RubricBundleV2.GoldenCase item, List<String> keys) {
    ArrayNode transcript = NODES.arrayNode();
    item.transcript().forEach(t -> transcript.addObject().put("role", t.role()).put("content", t.content()));
    ObjectNode scores = NODES.objectNode();
    ObjectNode reasons = NODES.objectNode();
    ObjectNode sources = NODES.objectNode();
    keys.forEach(key -> {
      scores.put(key, item.referenceScores().get(key));
      reasons.put(key, item.scoreJustifications().get(key));
      ReferenceScoreSource source = item.scoreSources().get(key);
      sources.put(key, (source == null ? ReferenceScoreSource.TEACHER : source).name());
    });
    ObjectNode metadata = NODES.objectNode().put("origin", ORIGIN.name()).put("level_hint", item.targetLevel());
    JsonNode challenge = item.challengeContext() == null ? null : NODES.textNode(item.challengeContext());
    return new GoldenSetCaseInput(transcript, challenge, metadata, null, scores, reasons, sources);
  }

  // Caso v1: el esquema 1 no trae procedencia, así que todas sus notas
  // son del docente.
  private static GoldenSetCaseInput withSources(GoldenSetCaseInput input, List<String> keys) {
    ObjectNode sources = NODES.objectNode();
    keys.forEach(key -> sources.put(key, ReferenceScoreSource.TEACHER.name()));
    return new GoldenSetCaseInput(input.transcript(), input.challengeContext(), input.metadata(), input.author(),
        input.referenceScores(), input.scoreJustifications(), sources, input.rehearsalScores());
  }

  private List<UUID> skillIds(BundleValidation validation, UUID courseId, CallerIdentity actor) {
    if (validation.v2() == null) {
      return List.of();
    }
    List<UUID> ids = new ArrayList<>();
    for (BundleSkill skill : validation.v2().skills()) {
      switch (skill) {
        case BundleSkill.CatalogRef ref -> ids.add(latestAvailable(ref.key()));
        case BundleSkill.Inline inline -> ids.add(createInline(inline, courseId, actor));
      }
    }
    return List.copyOf(ids);
  }

  private UUID latestAvailable(String skillKey) {
    return skillVersions.findVersions(skillKey).stream()
        .filter(v -> v.state() == SkillState.AVAILABLE)
        .max(Comparator.comparingInt(v -> v.versionNumber()))
        .map(v -> v.skillVersionId())
        .orElseThrow(() -> CatalogCodes.unprocessable(
            "La skill de catálogo no tiene una versión publicada", "skills",
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("skill_key", skillKey)));
  }

  private UUID createInline(BundleSkill.Inline inline, UUID courseId, CallerIdentity actor) {
    String key = inlineKey(inline.name());
    var created = skills.create(new SkillManagementUseCase.CreateCommand(key, inline.name(),
        inline.name(), "PRIVATE", inline.markdown(), actor.delegatedUserId(), courseId));
    return created.skillVersionId();
  }

  // Clave estable y legible a partir del nombre, con sufijo aleatorio
  // para no chocar.
  static String inlineKey(String name) {
    String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+)|(-+$)", "");
    int room = MAX_SKILL_KEY - "-".length() - SUFFIX_LENGTH;
    String base = slug.length() > room ? slug.substring(0, room) : slug;
    String suffix = UUID.randomUUID().toString().substring(0, SUFFIX_LENGTH);
    return (base.isEmpty() ? "skill" : base) + "-" + suffix;
  }

  private static boolean hasText(String value) {
    return value != null && !value.isBlank();
  }

  /**
   * Lo creado por el pedido.
   * @param draftId borrador de calibración
   * @param rubricVersionId versión de rúbrica en borrador
   * @param goldenSetVersionId golden set en borrador
   * @param skillVersionIds skills seleccionadas
   * @param warnings avisos del bundle; un reintento no los repite
   */
  public record Created(UUID draftId, UUID rubricVersionId, UUID goldenSetVersionId, List<UUID> skillVersionIds,
      List<BundleViolation> warnings) { }

}
