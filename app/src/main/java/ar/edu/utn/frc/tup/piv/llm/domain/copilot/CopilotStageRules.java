package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Item;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
  /** Suma exacta de los pesos. */
  private static final BigDecimal TOTAL_WEIGHT = BigDecimal.valueOf(100);
  /** Clave del peso de una dimensión. */
  private static final String WEIGHT = "weight";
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
  /** Lista de propuestas del modelo en {@code draft_meta}. */
  private static final String PENDING_PROPOSALS = "pending_proposals";
  /** Estado de una propuesta que espera al docente. */
  private static final String PENDING = "PENDING";
  /** Clave del estado de una propuesta. */
  private static final String STATUS = "status";
  /** Clave de la etapa de una propuesta. */
  private static final String STAGE = "stage";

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
    return evaluate(bundleDraft, draftMeta, bundleValid, false);
  }

  /** Evalúa la política nueva cuando la sesión lleva la marca cases_policy.
   * @param bundleDraft bundle v2 parcial
   * @param draftMeta metadatos del borrador
   * @param bundleValid si el bundle es válido
   * @param newPolicy si se exige cobertura completa
   * @return checklist por etapa */
  public static List<StageChecklist> evaluate(JsonNode bundleDraft,
      CopilotDraftMeta draftMeta, boolean bundleValid, boolean newPolicy) {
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
            CopilotCasesChecklist.items(dimensions, cases, statuses, newPolicy)),
        StageChecklist.of(CopilotStage.REHEARSAL,
            List.of(rehearsalItem(cases, statuses))),
        StageChecklist.of(CopilotStage.SUMMARY,
            List.of(summaryItem(draftMeta, bundleValid))));
  }

  /**
   * Agrega PROPOSAL_PENDING a las etapas con propuesta PENDING.
   * @param checklist checklist de evaluate
   * @param meta draft_meta con las propuestas
   * @return el checklist con ese bloqueo
   */
  public static List<StageChecklist> withPending(List<StageChecklist> checklist, JsonNode meta) {
    Set<String> pendingStages = new HashSet<>();
    for (JsonNode proposal : meta.path(PENDING_PROPOSALS)) {
      if (PENDING.equals(proposal.path(STATUS).asText())) {
        pendingStages.add(proposal.path(STAGE).asText());
      }
    }
    return checklist.stream()
        .map(stage -> pendingStages.contains(stage.stage().name()) ? blocked(stage) : stage)
        .toList();
  }

  // La etapa con la propuesta pendiente: lo que ya tenía, más el bloqueo.
  private static StageChecklist blocked(StageChecklist stage) {
    List<Item> items = new ArrayList<>(stage.items());
    items.add(Item.of(Code.PROPOSAL_PENDING, false));
    return StageChecklist.of(stage.stage(), items);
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
        false, draftMeta.ownRubric(), kept, draftMeta.guide());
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
        && isText(d, "name") && isNumber(d.get(WEIGHT)));
    BigDecimal sum = dimensions.stream()
        .map(d -> d.path(WEIGHT))
        .filter(CopilotStageRules::isNumber)
        .map(JsonNode::decimalValue)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    return List.of(
        new Item(Code.DIMENSIONS_COUNT, countOk, Map.of("count", count)),
        new Item(Code.WEIGHTS_SUM_100, weightsOk(dimensions), Map.of("sum", sum)));
  }

  // La guía común no pide que los pesos sumen 100: por defecto todos valen lo
  // mismo y la plataforma normaliza y avisa. Alcanza con que cada peso sea
  // un número mayor que cero. El código conserva su nombre porque es parte del
  // contrato cerrado que el front traduce.
  private static boolean weightsOk(List<JsonNode> dimensions) {
    return !dimensions.isEmpty() && dimensions.stream().allMatch(d -> isNumber(d.get(WEIGHT))
        && d.get(WEIGHT).decimalValue().signum() > 0);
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

  private static Item rehearsalItem(List<JsonNode> cases,
      Map<Integer, CaseStatus> statuses) {
    boolean ok = !cases.isEmpty() && CopilotCasesChecklist.allCases(cases, (index, golden) -> {
      RehearsalState state = CopilotCasesChecklist.statusOf(statuses, index).rehearsal();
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
