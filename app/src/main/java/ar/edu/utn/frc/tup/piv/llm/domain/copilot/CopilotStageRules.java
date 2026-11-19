package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Item;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reglas de etapas del copiloto (diseño K1 §5, contrato v1).
 * El código decide si una etapa está completa; el modelo solo propone.
 * Función pura: no toca la sesión ni la base.
 * La validación del bundle v2 llega como dato ({@code bundleValid}).
 * El llamador la calcula con {@code CopilotBundleCheck}.
 * Cambio de alcance: el front pide confirmación antes del set_scope.
 */
public final class CopilotStageRules {

  /** Código: se intentó avanzar sin completar la etapa actual. */
  public static final String STAGE_INCOMPLETE = "COPILOT_STAGE_INCOMPLETE";
  /** Código: movimiento no permitido (terminal, salto, misma etapa). */
  public static final String STAGE_INVALID = "COPILOT_STAGE_INVALID";

  /** Etapas con checklist, en orden (SCOPE a SUMMARY). */
  public static final List<CopilotStage> CHECKED_STAGES = List.of(
      CopilotStage.SCOPE, CopilotStage.FOCUS, CopilotStage.CRITERIA,
      CopilotStage.SKILLS, CopilotStage.CASES, CopilotStage.REHEARSAL,
      CopilotStage.SUMMARY);

  /** Mínimo de dimensiones del checklist de FOCUS. */
  private static final int MIN_DIMENSIONS = 1;
  /** Máximo de dimensiones del checklist de FOCUS. */
  private static final int MAX_DIMENSIONS = 5;
  /** Mínimo de casos del checklist de CASES. */
  private static final int MIN_CASES = 3;
  /** Máximo de casos del checklist de CASES. */
  private static final int MAX_CASES = 5;
  /** Suma exacta de los pesos. */
  private static final BigDecimal TOTAL_WEIGHT = BigDecimal.valueOf(100);
  /** Clave de las dimensiones en el bundle. */
  private static final String DIMENSIONS = "dimensions";
  /** Clave de los casos en el bundle. */
  private static final String GOLDEN_CASES = "golden_cases";
  /** Clave de las skills en el bundle. */
  private static final String SKILLS = "skills";
  /** Ruta de la decisión de skills en las ediciones. */
  private static final String SKILLS_DECISION_PATH = "skills_decision";
  /** Ruta del resumen en las ediciones. */
  private static final String SUMMARY_PATH = "summary";

  private CopilotStageRules() {
  }

  /**
   * Resultado de pedir un movimiento de etapa.
   *
   * @param allowed {@code true} si el movimiento se permite
   * @param code motivo del rechazo; nulo si se permite
   */
  public record Transition(boolean allowed, String code) {

    /** @return movimiento permitido */
    static Transition ok() {
      return new Transition(true, null);
    }

    /**
     * @param code motivo del rechazo
     * @return movimiento rechazado
     */
    static Transition reject(String code) {
      return new Transition(false, code);
    }
  }

  /**
   * Resultado de reiniciar las etapas tras un cambio de alcance.
   *
   * @param bundleDraft borrador sin dimensiones ni casos
   * @param draftMeta metadatos sin casos, skills ni resumen decididos
   * @param stage etapa a la que vuelve la sesión: siempre SCOPE
   */
  public record ScopeReset(JsonNode bundleDraft, CopilotDraftMeta draftMeta,
      CopilotStage stage) {
  }

  /**
   * Calcula el checklist de cada etapa de trabajo.
   *
   * @param bundleDraft bundle v2 parcial
   * @param draftMeta metadatos del borrador
   * @param bundleValid si el borrador pasa la validación del bundle v2
   * @return un checklist por etapa de {@link #CHECKED_STAGES}
   */
  public static List<StageChecklist> evaluate(JsonNode bundleDraft,
      CopilotDraftMeta draftMeta, boolean bundleValid) {
    Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
    Objects.requireNonNull(draftMeta, "draftMeta es obligatorio");
    var dimensions = elements(bundleDraft, DIMENSIONS);
    var cases = elements(bundleDraft, GOLDEN_CASES);
    var statuses = statusesByIndex(draftMeta);
    var skills = elements(bundleDraft, SKILLS);
    boolean inherited = inheritsRubric(bundleDraft, draftMeta);
    return List.of(
        StageChecklist.of(CopilotStage.SCOPE,
            List.of(scopeItem(bundleDraft))),
        StageChecklist.of(CopilotStage.FOCUS, inherited ? inheritedFocusItems(dimensions) : focusItems(dimensions)),
        StageChecklist.of(CopilotStage.CRITERIA, inherited
            ? List.of(Item.of(Code.CRITERIA_ALL, true), Item.of(Code.LEVELS_ALL, true))
            : List.of(criteriaItem(dimensions), levelsItem(dimensions))),
        StageChecklist.of(CopilotStage.SKILLS,
            List.of(skillsItem(draftMeta.skillsDecision(), skills))),
        StageChecklist.of(CopilotStage.CASES,
            casesItems(dimensions, cases, statuses)),
        StageChecklist.of(CopilotStage.REHEARSAL,
            List.of(rehearsalItem(cases, statuses))),
        StageChecklist.of(CopilotStage.SUMMARY,
            List.of(summaryItem(draftMeta, bundleValid))));
  }

  /** Agrega el bloqueo de propuestas a los requisitos calculados. */
  public static List<StageChecklist> withPending(List<StageChecklist> checklist, JsonNode meta) {
    List<StageChecklist> result = new ArrayList<>();
    for (StageChecklist stage : checklist) {
      boolean pending = false;
      for (JsonNode proposal : meta.path("pending_proposals")) {
        if (stage.stage().name().equals(proposal.path("stage").asText())
            && "PENDING".equals(proposal.path("status").asText())) {
          pending = true;
        }
      }
      if (pending) {
        List<Item> items = new ArrayList<>(stage.items());
        items.add(Item.of(Code.PROPOSAL_PENDING, false));
        result.add(StageChecklist.of(stage.stage(), items));
      } else {
        result.add(stage);
      }
    }
    return result;
  }

  /**
   * Decide si la sesión puede pasar de una etapa a otra.
   *
   * @param from etapa actual
   * @param to etapa pedida
   * @param checklist checklist de {@link #evaluate}
   * @return resultado, con el motivo si no se permite
   */
  public static Transition checkMove(CopilotStage from, CopilotStage to,
      List<StageChecklist> checklist) {
    Objects.requireNonNull(from, "from es obligatorio");
    Objects.requireNonNull(to, "to es obligatorio");
    Objects.requireNonNull(checklist, "checklist es obligatorio");
    if (from.isTerminal() || to.isTerminal() || from == to) {
      return Transition.reject(STAGE_INVALID);
    }
    if (to.ordinal() < from.ordinal()) {
      return Transition.ok();
    }
    if (to.ordinal() > from.ordinal() + 1) {
      return Transition.reject(STAGE_INVALID);
    }
    return isComplete(checklist, from)
        ? Transition.ok()
        : Transition.reject(STAGE_INCOMPLETE);
  }

  /**
   * Reinicia las etapas siguientes a SCOPE tras un cambio de alcance
   * (quita dimensiones y casos). El set_scope lo confirma el docente antes.
   *
   * @param bundleDraft borrador actual; no se modifica
   * @param draftMeta metadatos actuales; no se modifican
   * @return borrador y metadatos reiniciados, y la etapa SCOPE
   */
  public static ScopeReset afterScopeChange(JsonNode bundleDraft,
      CopilotDraftMeta draftMeta) {
    Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
    Objects.requireNonNull(draftMeta, "draftMeta es obligatorio");
    ObjectNode root = bundleDraft.isObject()
        ? ((ObjectNode) bundleDraft).deepCopy()
        : JsonNodeFactory.instance.objectNode();
    root.putArray(DIMENSIONS);
    root.putArray(GOLDEN_CASES);
    // Un desafío vuelve a heredar las skills del curso (sin skills propias).
    boolean challenge = "CHALLENGE".equals(root.path("kind").asText(null));
    if (challenge) {
      root.putArray(SKILLS);
    }
    List<CopilotDraftMeta.Edit> kept = draftMeta.edits().stream()
        .filter(edit -> !belongsToResetStages(edit.path()))
        .toList();
    var reset = new CopilotDraftMeta(List.of(), challenge ? SkillsDecision.INHERIT : SkillsDecision.PENDING,
        false, draftMeta.ownRubric(), kept);
    return new ScopeReset(root, reset, CopilotStage.SCOPE);
  }

  /**
   * Un desafío con la rúbrica del curso: foco y criterios vienen resueltos,
   * porque las dimensiones son las de la calibración activa del curso y no se
   * editan.
   * @param bundleDraft borrador
   * @param draftMeta metadatos
   * @return si el desafío hereda la rúbrica
   */
  private static boolean inheritsRubric(JsonNode bundleDraft, CopilotDraftMeta draftMeta) {
    return kindOf(bundleDraft) == BundleKind.CHALLENGE && !draftMeta.ownRubric();
  }

  private static List<Item> inheritedFocusItems(List<JsonNode> dimensions) {
    return List.of(
        new Item(Code.DIMENSIONS_COUNT, true, Map.of("count", dimensions.size())),
        new Item(Code.WEIGHTS_SUM_100, true, Map.of("sum", TOTAL_WEIGHT)));
  }

  private static Item scopeItem(JsonNode bundle) {
    BundleKind kind = kindOf(bundle);
    boolean ok = kind == BundleKind.COURSE
        || (kind == BundleKind.CHALLENGE
        && isText(bundle, "challenge_id"));
    return Item.of(Code.SCOPE_SET, ok);
  }

  private static List<Item> focusItems(List<JsonNode> dimensions) {
    int count = dimensions.size();
    boolean countOk = count >= MIN_DIMENSIONS && count <= MAX_DIMENSIONS
        && dimensions.stream().allMatch(d -> isText(d, "key")
        && isText(d, "name") && isNumber(d.get("weight")));
    BigDecimal sum = dimensions.stream()
        .map(d -> d.path("weight"))
        .filter(CopilotStageRules::isNumber)
        .map(JsonNode::decimalValue)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    return List.of(
        new Item(Code.DIMENSIONS_COUNT, countOk, Map.of("count", count)),
        new Item(Code.WEIGHTS_SUM_100,
            sum.compareTo(TOTAL_WEIGHT) == 0, Map.of("sum", sum)));
  }

  private static Item criteriaItem(List<JsonNode> dimensions) {
    boolean ok = !dimensions.isEmpty()
        && dimensions.stream().allMatch(d -> isText(d, "description"));
    return Item.of(Code.CRITERIA_ALL, ok);
  }

  /**
   * Niveles completos en cada dimensión. Una dimensión heredada de la rúbrica
   * del curso trae sus niveles; si no los trae, el ítem queda incompleto y el
   * código no los inventa.
   * @param dimensions dimensiones del borrador
   * @return el ítem LEVELS_ALL
   */
  private static Item levelsItem(List<JsonNode> dimensions) {
    boolean ok = !dimensions.isEmpty() && dimensions.stream().allMatch(CopilotStageRules::hasAllLevels);
    return Item.of(Code.LEVELS_ALL, ok);
  }

  private static boolean hasAllLevels(JsonNode dimension) {
    JsonNode levels = dimension.path("levels");
    return Arrays.stream(CopilotLevel.values()).allMatch(level -> {
      JsonNode node = levels.path(level.jsonKey());
      return isText(node, "behavior") && isText(node, "example");
    });
  }

  private static Item skillsItem(SkillsDecision decision,
      List<JsonNode> skills) {
    boolean ok = decision == SkillsDecision.SKIP
        || decision == SkillsDecision.INHERIT
        || (decision == SkillsDecision.USE && !skills.isEmpty());
    return Item.of(Code.SKILLS_DECIDED, ok);
  }

  private static List<Item> casesItems(List<JsonNode> dimensions,
      List<JsonNode> cases, Map<Integer, CaseStatus> statuses) {
    int count = cases.size();
    boolean countOk = count >= MIN_CASES && count <= MAX_CASES;
    boolean confirmed = !cases.isEmpty() && allCases(cases,
        (index, golden) -> statusOf(statuses, index).status()
            == ReviewStatus.CONFIRMED && hasNotesFor(golden, dimensions));
    return List.of(
        new Item(Code.CASES_COUNT, countOk, Map.of("count", count)),
        Item.of(Code.CASE_NOTES_CONFIRMED, confirmed));
  }

  private static Item rehearsalItem(List<JsonNode> cases,
      Map<Integer, CaseStatus> statuses) {
    boolean ok = !cases.isEmpty() && allCases(cases, (index, golden) -> {
      RehearsalState state = statusOf(statuses, index).rehearsal();
      return state == RehearsalState.DONE
          || state == RehearsalState.SKIPPED;
    });
    return Item.of(Code.REHEARSAL_DONE, ok);
  }

  private static Item summaryItem(CopilotDraftMeta draftMeta,
      boolean bundleValid) {
    return Item.of(Code.SUMMARY_APPROVED,
        draftMeta.summaryApproved() && bundleValid);
  }

  private static boolean isComplete(List<StageChecklist> checklist,
      CopilotStage stage) {
    return checklist.stream()
        .filter(checklistOfStage -> checklistOfStage.stage() == stage)
        .findFirst()
        .map(StageChecklist::complete)
        .orElse(false);
  }

  private static boolean hasNotesFor(JsonNode golden,
      List<JsonNode> dimensions) {
    JsonNode scores = golden.path("reference_scores");
    return dimensions.stream()
        .allMatch(d -> isNumber(scores.get(d.path("key").asText(""))));
  }

  private static boolean belongsToResetStages(String path) {
    return path.startsWith(DIMENSIONS) || path.startsWith(GOLDEN_CASES)
        || SKILLS_DECISION_PATH.equals(path)
        || SUMMARY_PATH.equals(path);
  }

  private static Map<Integer, CaseStatus> statusesByIndex(
      CopilotDraftMeta draftMeta) {
    Map<Integer, CaseStatus> byIndex = new HashMap<>();
    draftMeta.caseStatus().forEach(s -> byIndex.put(s.index(), s));
    return byIndex;
  }

  /**
   * Estado de un caso; sin registro figura por revisar y sin ensayo.
   *
   * @param statuses estados por índice
   * @param index posición del caso
   * @return el estado del caso
   */
  private static CaseStatus statusOf(Map<Integer, CaseStatus> statuses,
      int index) {
    return statuses.getOrDefault(index, CaseStatus.initial(index));
  }

  private static boolean allCases(List<JsonNode> cases, CaseCheck check) {
    for (int i = 0; i < cases.size(); i++) {
      if (!check.test(i, cases.get(i))) {
        return false;
      }
    }
    return true;
  }

  /** Chequeo de un caso por índice. */
  @FunctionalInterface
  private interface CaseCheck {

    /**
     * @param index posición del caso
     * @param golden caso del bundle
     * @return si el caso cumple
     */
    boolean test(int index, JsonNode golden);
  }

  private static BundleKind kindOf(JsonNode bundle) {
    JsonNode kind = bundle.path("kind");
    if (!kind.isTextual()) {
      return null;
    }
    for (BundleKind candidate : BundleKind.values()) {
      if (candidate.name().equals(kind.asText())) {
        return candidate;
      }
    }
    return null;
  }

  private static List<JsonNode> elements(JsonNode bundle, String field) {
    JsonNode node = bundle.path(field);
    List<JsonNode> out = new ArrayList<>();
    if (node.isArray()) {
      node.forEach(out::add);
    }
    return out;
  }

  private static boolean isText(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isTextual() && !value.asText().isBlank();
  }

  private static boolean isNumber(JsonNode node) {
    return node != null && node.isNumber();
  }
}
