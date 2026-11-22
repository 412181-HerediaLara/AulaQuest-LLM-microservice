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
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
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
  /** El curso no tiene calibración activa: no hay rúbrica que heredar. */
  static final String NOT_INHERITABLE = "CHALLENGE_RUBRIC_NOT_INHERITABLE";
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
  /** Skills y calibración activa del curso, para heredar. */
  private final BundleSkillSupport inheritance;

  /** @param packsParam packs
   * @param goldenSetsParam golden sets
   * @param promptsParam prompts
   * @param calibrationsParam borradores
   * @param confirmationsParam idempotencia
   * @param skillSupport skills y herencia */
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
    this.inheritance = skillSupport;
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
   * Valida sin guardar, con lo que depende del curso (rúbrica heredada).
   *
   * @param courseId curso
   * @param bundle bundle en JSON, v1 o v2
   * @return errores y avisos con su ruta
   */
  public BundleValidation validate(UUID courseId, JsonNode bundle) {
    return validate(courseId, bundle, null);
  }

  /**
   * Valida sin guardar, contra el destino que el docente eligió.
   * @param courseId curso
   * @param bundle bundle en JSON, v1 o v2
   * @param target destino elegido; nulo si el archivo decide
   * @return errores y avisos con su ruta
   */
  public BundleValidation validate(UUID courseId, JsonNode bundle, BundleTarget target) {
    try {
      return validateResolved(courseId, BundleTargetResolver.apply(bundle, target));
    } catch (InvalidRubricBundleException otherTarget) {
      return new BundleValidation(otherTarget.violations(), List.of(), null, null);
    }
  }

  private BundleValidation validateResolved(UUID courseId, JsonNode bundle) {
    BundleValidation base = validate(bundle);
    if (!base.valid() || base.v2() == null || !base.v2().inheritsRubric()) {
      return base;
    }
    List<BundleViolation> errors = new ArrayList<>(base.errors());
    List<BundleViolation> warnings = new ArrayList<>(base.warnings());
    Inherited inherited = inheritedRubric(courseId).orElse(null);
    if (inherited == null) {
      errors.add(new BundleViolation("/dimensions", NOT_INHERITABLE,
          "El curso no tiene una calibración activa: no hay rúbrica que heredar. "
              + "Calibrá el curso, o agregá 'dimensions' para una rúbrica propia del desafío"));
    } else {
      errors.addAll(keyMismatches(base.v2(), inherited.keys()));
      // Con la rúbrica heredada las anclas son las del curso: la misma regla de
      // cobertura que mide un bundle con rúbrica propia.
      if (errors.isEmpty()) {
        coverageOf(base.v2(), inherited.anchors()).forEach(issue ->
            (GoldenSetLevelCoverage.isWarning(issue) ? warnings : errors).add(issue));
      }
    }
    return errors.isEmpty() ? new BundleValidation(List.of(), warnings, base.v1(), base.v2())
        : new BundleValidation(errors, warnings, null, null);
  }

  private static List<BundleViolation> coverageOf(RubricBundleV2 bundle, Map<String, List<Integer>> anchors) {
    List<RubricBundleV2.GoldenCase> cases = bundle.goldenCases();
    return GoldenSetLevelCoverage.issues(cases.size(),
        cases.stream().map(RubricBundleV2.GoldenCase::referenceScores).toList(), anchors);
  }

  // Las notas de cada caso tienen que ser exactamente las de la rúbrica heredada.
  private static List<BundleViolation> keyMismatches(RubricBundleV2 bundle, List<String> keys) {
    List<BundleViolation> problems = new ArrayList<>();
    List<RubricBundleV2.GoldenCase> cases = bundle.goldenCases();
    for (int i = 0; i < cases.size(); i++) {
      java.util.Set<String> given = cases.get(i).referenceScores().keySet();
      if (!given.equals(new java.util.HashSet<>(keys))) {
        problems.add(new BundleViolation("/golden_cases/" + i + "/reference_scores", BundleCasesReader.KEYS_MISMATCH,
            "Las notas del caso " + (i + 1) + " tienen que ser las de la rúbrica heredada del curso: " + keys));
      }
    }
    return problems;
  }

  // La rúbrica de la calibración activa del curso, con sus claves.
  private Optional<Inherited> inheritedRubric(UUID courseId) {
    return inheritance.courseRuns().activeCourseRun(courseId).flatMap(run ->
        inheritance.runs().findTargets(courseId, run).map(targets -> {
          PackVersion rubric = packs.get(courseId, targets.rubricVersionId());
          return new Inherited(run, rubric.id(),
              rubric.dimensions().stream().map(d -> d.key()).toList(), anchorsOf(rubric));
        }));
  }

  /** Rúbrica de la calibración activa del curso.
   * @param runId calibración activa
   * @param rubricVersionId rúbrica que fijó
   * @param keys claves de sus dimensiones
   * @param anchors notas de ancla por criterio, para la cobertura */
  private record Inherited(UUID runId, UUID rubricVersionId, List<String> keys,
      Map<String, List<Integer>> anchors) { }

  // Notas de ancla por criterio; un criterio sin las tres notas no se mide.
  private static Map<String, List<Integer>> anchorsOf(PackVersion rubric) {
    Map<String, List<Integer>> anchors = new java.util.LinkedHashMap<>();
    rubric.dimensions().forEach(dimension -> {
      var levels = dimension.anchors();
      if (levels != null && levels.low() != null && levels.medium() != null && levels.high() != null
          && levels.low().referenceScore() != null && levels.medium().referenceScore() != null
          && levels.high().referenceScore() != null) {
        anchors.put(dimension.key(), List.of(levels.low().referenceScore(), levels.medium().referenceScore(),
            levels.high().referenceScore()));
      }
    });
    return anchors;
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
    return create(courseId, idempotencyKey, bundle, null, actor);
  }

  /** @param courseId curso
   * @param idempotencyKey clave del pedido
   * @param rawBundle bundle en JSON, tal como llegó
   * @param target destino elegido; nulo si el archivo decide
   * @param actor docente, con su traza
   * @return ids creados; un bundle inválido o de otro destino no crea nada */
  @Transactional
  public Created create(UUID courseId, UUID idempotencyKey, JsonNode rawBundle, BundleTarget target,
      CallerIdentity actor) {
    confirmations.lockKey(courseId, idempotencyKey);
    JsonNode bundle = BundleTargetResolver.apply(rawBundle, target);
    String requestHash = requestHash(bundle);
    Optional<UUID> previous = calibrations.findIdByCreationKey(courseId, idempotencyKey, actor);
    if (previous.isPresent()) {
      requireSameRequest(courseId, idempotencyKey, actor, requestHash);
      return replay(previous.get(), actor);
    }
    BundleValidation validation = validate(courseId, bundle);
    if (!validation.valid()) {
      throw new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, validation.errors());
    }
    RubricBundleV2 v2 = validation.v2();
    boolean challenge = v2 != null && v2.kind() == BundleKind.CHALLENGE;
    UUID challengeId = challenge ? v2.challengeId() : null;
    Inherited inherited = v2 != null && v2.inheritsRubric() ? inheritedRubric(courseId).orElseThrow() : null;
    // Las skills van antes de guardar nada: una de catálogo sin versión
    // publicada corta el pedido sin efectos.
    List<UUID> skillIds = skillIds(validation, courseId, actor);
    UUID rubricVersionId;
    UUID goldenSetId;
    if (inherited != null) {
      rubricVersionId = inherited.rubricVersionId();
      goldenSetId = goldenSets.createPreparedDraft(courseId, inheritedGoldenSetName(validation),
          new CourseGoldenSetService.PreparedFor(rubricVersionId, inherited.keys()), actor).id();
      addCases(courseId, goldenSetId, validation, inherited.keys(), actor);
    } else {
      RubricBundle rubric = rubricBundle(validation);
      var saved = BundlePacks.save(new BundlePacks.Stores(packs, goldenSets), courseId,
          new BundlePacks.Content(name(validation), null, rubric), actor);
      var pack = saved.pack();
      if (challenge) {
        // La rúbrica propia del desafío no es una rúbrica más del curso.
        packs.ownByChallenge(courseId, pack.id(), challengeId);
      }
      rubricVersionId = pack.id();
      goldenSetId = goldenSets.createPreparedDraft(courseId, saved.goldenSetName(),
          new CourseGoldenSetService.PreparedFor(pack.id(), rubric.keys()), actor).id();
      addCases(courseId, goldenSetId, validation, rubric.keys(), actor);
      if (v2 != null && hasText(v2.teacherPrompt())) {
        prompts.approve(courseId, pack.id(), v2.teacherPrompt(), rubric, actor);
      }
    }
    CalibrationDraft draft = calibrations.create(courseId, challengeId, RubricBundleConfirmationService.BASELINE,
        new ResourceSelection(rubricVersionId, goldenSetId, challengeId, skillIds), actor);
    calibrations.bindCreationKey(draft.draftId(), idempotencyKey, requestHash);
    return new Created(draft.draftId(), rubricVersionId, goldenSetId, skillIds, validation.warnings(),
        challengeId);
  }

  private void addCases(UUID courseId, UUID goldenSetId, BundleValidation validation, List<String> keys,
      CallerIdentity actor) {
    for (GoldenSetCaseInput input : cases(validation, keys)) {
      goldenSets.addCaseOfValidatedSet(courseId, goldenSetId, input, actor);
    }
  }

  // Un desafío que hereda la rúbrica no crea pack: solo su golden set lleva nombre.
  private static String inheritedGoldenSetName(BundleValidation validation) {
    String base = name(validation);
    String suffix = " · casos del desafío";
    return (base.length() > MAX_NAME - suffix.length() ? base.substring(0, MAX_NAME - suffix.length()) : base)
        + suffix;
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
        selection.skillVersionIds(), List.of(), selection.challengeId());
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
      String reason = item.scoreJustifications().get(key);
      reasons.put(key, reason == null ? BundleCasesReader.DEFAULT_JUSTIFICATION : reason);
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
        input.referenceScores(), input.scoreJustifications(), sources, input.rehearsalScores(),
        input.rehearsalTeam());
  }

  // COURSE: lo que trae el bundle. CHALLENGE: sin la clave 'skills' hereda las
  // que rigen al curso (versiones exactas de la foto de su calibración activa);
  // con [] no tiene ninguna; con una lista, esa lista las reemplaza.
  private List<UUID> skillIds(BundleValidation validation, UUID courseId, CallerIdentity actor) {
    if (validation.v2() == null) {
      return List.of();
    }
    if (validation.v2().inheritsSkills()) {
      return inheritance.courseRuns().activeCourseRun(courseId)
          .map(run -> inheritance.snapshots().findSnapshots(run).stream().map(snap -> snap.skillVersionId()).toList())
          .orElse(List.of());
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

  /** @param draftId borrador de calibración
   * @param rubricVersionId rúbrica
   * @param goldenSetVersionId golden set
   * @param skillVersionIds skills
   * @param warnings avisos del bundle
   * @param challengeId desafío, o {@code null} */
  public record Created(UUID draftId, UUID rubricVersionId, UUID goldenSetVersionId, List<UUID> skillVersionIds,
      List<BundleViolation> warnings, UUID challengeId) { }

}
