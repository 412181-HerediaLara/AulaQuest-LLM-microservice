package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationDraftRevisionConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail.CaseItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Edición del borrador de calibración antes de calibrar: los criterios con sus
 * pesos y niveles, y cada caso de prueba (conversación, notas y justificación).
 *
 * <p>Cada guardado valida con las mismas reglas y límites que la carga del
 * bundle (los mismos lectores) y avanza la revisión del borrador: el cliente
 * manda la revisión que conoce y un guardado desactualizado responde 409. Una
 * vez que el borrador se calibró, la rúbrica y los casos quedan publicados y
 * ninguno se edita: 409.
 */
@Service
public class CalibrationDraftReviewService {
  /** Los pesos de la rúbrica no suman 100. */
  static final String WEIGHTS_SUM_INVALID = "WEIGHTS_SUM_INVALID";
  /** Se agregaron, quitaron o renombraron claves de criterio. */
  static final String KEYS_CHANGED = "KEYS_CHANGED";
  /** Tipo de recurso que se informa en el conflicto del borrador. */
  private static final String DRAFT_RESOURCE = "calibrationDraft";
  /** Tipo de recurso que se informa en el conflicto de la rúbrica. */
  private static final String RUBRIC_RESOURCE = "rubricPack";
  /** Estado de un borrador de rúbrica o de casos. */
  private static final String DRAFT_STATE = "DRAFT";
  /** Ruta de la lista de criterios en los errores. */
  private static final String DIMENSIONS = "dimensions";
  /** Campo de las notas de referencia. */
  private static final String REFERENCE_SCORES = "reference_scores";
  /** Total que tienen que sumar los pesos. */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Fábrica de nodos JSON. */
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  /** Borradores de calibración. */
  private final CalibrationDraftService calibrations;
  /** Rúbricas del curso. */
  private final CourseRubricPackService packs;
  /** Casos de prueba del curso. */
  private final CourseGoldenSetService goldenSets;

  /** @param calibrationsParam borradores de calibración
   * @param packsParam rúbricas del curso
   * @param goldenSetsParam casos de prueba del curso */
  public CalibrationDraftReviewService(CalibrationDraftService calibrationsParam, CourseRubricPackService packsParam,
      CourseGoldenSetService goldenSetsParam) {
    this.calibrations = calibrationsParam;
    this.packs = packsParam;
    this.goldenSets = goldenSetsParam;
  }

  /**
   * Guarda los criterios del borrador. Las claves no cambian (los casos las
   * usan): se editan nombre, descripción, peso y niveles.
   *
   * @param courseId curso
   * @param draftId borrador
   * @param revision revisión del borrador que conoce el cliente
   * @param dimensions criterios en el formato del bundle v2 ({@code key}, {@code name},
   *     {@code description}, {@code weight}, {@code levels})
   * @param actor docente, con su traza
   * @return la revisión nueva y los avisos
   * @throws InvalidRubricBundleException con todos los errores por campo
   */
  @Transactional
  public Saved saveRubric(UUID courseId, UUID draftId, long revision, JsonNode dimensions, CallerIdentity actor) {
    CalibrationDraft draft = editable(courseId, draftId, revision, actor);
    ResourceSelection selection = calibrations.getResourceSelection(draftId, actor);
    PackVersion rubric = packs.get(courseId, selection.rubricVersionId());
    if (!DRAFT_STATE.equals(rubric.state())) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_RESOURCE_NOT_DRAFT,
          "La rúbrica ya está publicada: no se edita", RUBRIC_RESOURCE);
    }
    BundleIssues issues = new BundleIssues();
    List<Dimension> read = readDimensions(issues, dimensions, rubric);
    if (issues.errorCount() > 0) {
      throw invalid(issues);
    }
    RubricBundle bundle = new RubricBundle(read.stream()
        .map(d -> new RubricDimensionSpec(d.key(), d.name(), d.weight(), d.description(), d.anchors()))
        .toList(), List.of(), new RubricBundle.Provenance(CalibrationBundleDraftService.ORIGIN, null, null));
    packs.update(courseId, rubric.id(), rubric.revision(), BundleResources.pack(rubric.name(), bundle), actor);
    return new Saved(calibrations.update(draftId, revision, draft.baseline(), null, actor).revision(),
        issues.result(null).warnings());
  }

  /**
   * Guarda un caso de prueba del borrador: la conversación turno por turno, la
   * nota de cada criterio y su justificación. La nota que cambia pasa a ser del
   * docente; las demás conservan su procedencia.
   *
   * @param courseId curso
   * @param draftId borrador
   * @param caseId caso a editar
   * @param revision revisión del borrador que conoce el cliente
   * @param content {@code transcript}, {@code reference_scores} y {@code score_justifications}
   * @param actor docente, con su traza
   * @return la revisión nueva y los avisos
   * @throws InvalidRubricBundleException con todos los errores por campo
   */
  @Transactional
  public Saved saveCase(UUID courseId, UUID draftId, UUID caseId, long revision, JsonNode content,
      CallerIdentity actor) {
    CalibrationDraft draft = editable(courseId, draftId, revision, actor);
    ResourceSelection selection = calibrations.getResourceSelection(draftId, actor);
    UUID goldenSetId = selection.goldenSetVersionId();
    CaseItem current = goldenSets.get(courseId, goldenSetId).cases().stream()
        .filter(item -> item.id().equals(caseId)).findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("El caso no existe en el borrador"));
    List<String> keys = packs.get(courseId, selection.rubricVersionId()).dimensions().stream()
        .map(DimensionCustomInput::key).toList();
    BundleIssues issues = new BundleIssues();
    RubricBundleV2.GoldenCase edited = RubricBundleV2CasesReader.goldenCase(issues,
        merged(content, current, keys), "", 1, keys);
    if (issues.errorCount() > 0) {
      throw invalid(issues);
    }
    goldenSets.updateCase(courseId, goldenSetId, caseId, input(current, edited, keys), actor);
    return new Saved(calibrations.update(draftId, revision, draft.baseline(), null, actor).revision(),
        issues.result(null).warnings());
  }

  // El borrador tiene que ser del docente, seguir en borrador y estar en la revisión que él conoce.
  private CalibrationDraft editable(UUID courseId, UUID draftId, long revision, CallerIdentity actor) {
    CalibrationDraft draft = calibrations.get(courseId, draftId, actor);
    if (draft.state() != CalibrationDraftState.DRAFT) {
      throw CatalogCodes.resourceConflict(CatalogCodes.LLM_CALIBRATION_DRAFT_NOT_EDITABLE,
          "El borrador ya se calibró: no se edita", DRAFT_RESOURCE);
    }
    if (draft.revision() != revision) {
      throw new CalibrationDraftRevisionConflictException();
    }
    return draft;
  }

  private static List<Dimension> readDimensions(BundleIssues issues, JsonNode dimensions, PackVersion rubric) {
    if (dimensions != null && dimensions.isArray()) {
      BigDecimal sum = BigDecimal.ZERO;
      List<String> keys = new ArrayList<>();
      for (JsonNode item : dimensions) {
        sum = item.path("weight").isNumber() ? sum.add(item.get("weight").decimalValue()) : sum;
        keys.add(item.path("key").asText(""));
      }
      List<String> current = rubric.dimensions().stream().map(DimensionCustomInput::key).toList();
      if (!keys.equals(current)) {
        issues.error("/" + DIMENSIONS, KEYS_CHANGED,
            "Los criterios se editan, no se agregan ni se quitan: " + current);
      }
      if (sum.compareTo(ONE_HUNDRED) != 0) {
        issues.error("/" + DIMENSIONS, WEIGHTS_SUM_INVALID, "Los pesos tienen que sumar 100; suman "
            + sum.stripTrailingZeros().toPlainString());
      }
    }
    return BundleDimensionsReader.read(issues, dimensions).valid();
  }

  // El caso como lo lee el bundle: lo que manda el docente más lo que no se edita.
  private static JsonNode merged(JsonNode content, CaseItem current, List<String> keys) {
    ObjectNode node = NODES.objectNode();
    JsonNode body = content == null ? NODES.objectNode() : content;
    node.set("transcript", body.get("transcript"));
    node.set(REFERENCE_SCORES, body.get(REFERENCE_SCORES));
    node.set("score_justifications", body.get("score_justifications"));
    ObjectNode sources = NODES.objectNode();
    JsonNode sent = body.path(REFERENCE_SCORES);
    keys.forEach(key -> {
      boolean same = sent.has(key) && sent.get(key).equals(current.referenceScores().path(key));
      String kept = current.scoreSources() == null ? "" : current.scoreSources().path(key).asText("");
      sources.put(key, same && !kept.isEmpty() ? kept : "TEACHER");
    });
    node.set("score_source", sources);
    if (current.challengeContext() != null && current.challengeContext().isTextual()) {
      node.set("challenge_context", current.challengeContext());
    }
    String hint = current.metadata() == null ? "" : current.metadata().path("level_hint").asText("");
    if (!hint.isEmpty()) {
      node.put("level_hint", hint);
    }
    return node;
  }

  private static GoldenSetCaseInput input(CaseItem current, RubricBundleV2.GoldenCase edited, List<String> keys) {
    var transcript = NODES.arrayNode();
    edited.transcript().forEach(turn -> transcript.addObject().put("role", turn.role())
        .put("content", turn.content()));
    ObjectNode scores = NODES.objectNode();
    ObjectNode reasons = NODES.objectNode();
    ObjectNode sources = NODES.objectNode();
    keys.forEach(key -> {
      scores.put(key, edited.referenceScores().get(key));
      reasons.put(key, edited.scoreJustifications().get(key));
      sources.put(key, edited.scoreSources().get(key).name());
    });
    return new GoldenSetCaseInput(transcript, current.challengeContext(), current.metadata(), null, scores, reasons,
        sources, current.rehearsalScores(), current.rehearsalTeam());
  }

  private static InvalidRubricBundleException invalid(BundleIssues issues) {
    return new InvalidRubricBundleException(InvalidRubricBundleException.INVALID, issues.result(null).errors());
  }

  /** @param revision revisión nueva del borrador, la que el cliente manda en el próximo guardado
   * @param warnings avisos de la validación, con su ruta */
  public record Saved(long revision, List<BundleViolation> warnings) { }
}
