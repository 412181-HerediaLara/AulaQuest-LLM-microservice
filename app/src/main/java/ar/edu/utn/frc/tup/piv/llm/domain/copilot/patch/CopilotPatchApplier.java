package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Aplica un parche al borrador. Función pura: no muta la entrada. Todo o nada:
 * con una violación no se aplica nada. Con foco, solo se toca ese elemento. Las
 * operaciones de juicio del docente solo las manda TEACHER. Efectos en cadena
 * (cambios de nota, dimensiones, ensayos y resumen) y pesos: ver los métodos.
 */
public final class CopilotPatchApplier {

  /** Cantidad máxima de dimensiones del bundle v2. */
  public static final int MAX_DIMENSIONS = 10;
  /** Versión del esquema del borrador. */
  private static final int SCHEMA_VERSION = 2;
  /** Clave del arreglo de dimensiones. */
  private static final String DIMENSIONS = "dimensions";
  /** Clave del arreglo de casos. */
  private static final String GOLDEN_CASES = "golden_cases";
  /** Clave de las skills. */
  private static final String SKILLS = "skills";
  /** Clave del contenido Markdown de una skill en línea. */
  private static final String MARKDOWN = "markdown";
  /** Clave de las instrucciones del docente. */
  private static final String TEACHER_PROMPT = "teacher_prompt";
  /** Clave de la procedencia de las notas. */
  private static final String SCORE_SOURCE = "score_source";
  /** Clave de las notas de referencia. */
  private static final String REFERENCE_SCORES = "reference_scores";
  /** Clave de las justificaciones de las notas. */
  private static final String SCORE_JUSTIFICATIONS = "score_justifications";
  /** Fuente de las notas que pone el docente. */
  private static final String TEACHER = "TEACHER";
  /** Clave JSON de la dimensión. */
  private static final String KEY = "key";
  /** Clave JSON del desafío. */
  private static final String CHALLENGE_ID = "challenge_id";
  /** Clave JSON del nombre. */
  private static final String NAME = "name";
  /** Clave JSON del peso. */
  private static final String WEIGHT = "weight";
  /** Clave JSON de la descripción. */
  private static final String DESCRIPTION = "description";

  private CopilotPatchApplier() {
  }

  // Resultado de aplicar un parche: borrador y metadatos nuevos, o violaciones.
  /**
   * @param bundleDraft borrador nuevo, o copia del anterior si falló
   * @param draftMeta metadatos nuevos, o los anteriores si falló
   * @param applied operaciones aplicadas; vacío si hubo violaciones
   * @param violations motivos por los que no se aplicó nada
   * @param caseRequests pedidos de generación, para que otra tarea los encole
   */
  public record Result(JsonNode bundleDraft, CopilotDraftMeta draftMeta, List<CopilotPatchOp> applied,
      List<CopilotPatchViolation> violations, List<CopilotPatchOp.CaseRequest> caseRequests) {

    /** Copia defensiva de las listas. */
    public Result {
      applied = List.copyOf(applied);
      violations = List.copyOf(violations);
      caseRequests = List.copyOf(caseRequests);
    }

    /** @return si el parche se aplicó entero, sin violaciones */
    public boolean valid() {
      return violations.isEmpty();
    }
  }

  /**
   * Quién, con qué foco y en qué turno propone un parche.
   * @param author quién propone el parche
   * @param focus foco del turno, o null
   * @param turnNo número del turno
   * @param skillRules reglas de skills; sin reglas no se validan
   * @param inherited rúbrica heredable del curso; nulo si no se administra
   */
  public record Turn(CopilotPatchAuthor author, CopilotFocus focus, int turnNo, CopilotSkillRules skillRules,
      CopilotInheritedRubric inherited) {

    /** Las reglas de skills son obligatorias (sin reglas: {@code NONE}). */
    public Turn {
      Objects.requireNonNull(skillRules, "skillRules es obligatorio");
    }

    /**
     * Turno sin herencia administrada.
     * @param authorParam quién propone el parche
     * @param focusParam foco del turno, o null
     * @param turnNoParam número del turno
     * @param skillRulesParam reglas de skills
     */
    public Turn(CopilotPatchAuthor authorParam, CopilotFocus focusParam, int turnNoParam,
        CopilotSkillRules skillRulesParam) {
      this(authorParam, focusParam, turnNoParam, skillRulesParam, null);
    }

    /**
     * Turno sin catálogo ni control de skills en línea.
     * @param authorParam quién propone el parche
     * @param focusParam foco del turno, o null
     * @param turnNoParam número del turno
     */
    public Turn(CopilotPatchAuthor authorParam, CopilotFocus focusParam, int turnNoParam) {
      this(authorParam, focusParam, turnNoParam, CopilotSkillRules.NONE);
    }
  }

  /**
   * Aplica el parche al borrador. Ver {@link Turn} para autor, foco y turno.
   * @param bundleDraft bundle v2 parcial actual; no se modifica
   * @param draftMeta metadatos actuales; no se modifican
   * @param ops operaciones ya parseadas
   * @param turn autor, foco y número del turno
   * @return borrador y metadatos nuevos, o violaciones sin cambios
   */
  public static Result apply(JsonNode bundleDraft, CopilotDraftMeta draftMeta, List<CopilotPatchOp> ops,
      Turn turn) {
    Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
    Objects.requireNonNull(draftMeta, "draftMeta es obligatorio");
    Objects.requireNonNull(ops, "ops es obligatorio");
    Objects.requireNonNull(turn, "turn es obligatorio");
    var state = new DraftState(bundleDraft, draftMeta, turn);
    var dims = new DimensionOps(state);
    var cases = new CaseOps(state);
    for (int i = 0; i < ops.size(); i++) {
      dispatch(i, ops.get(i), state, dims, cases);
    }
    if (!state.violations.isEmpty()) {
      return new Result(bundleDraft.deepCopy(), draftMeta, List.of(), state.violations, List.of());
    }
    return state.result(ops);
  }


  /**
   * @param op operación del parche
   * @return si la operación es de juicio del docente (notas, ensayos, resumen)
   */
  private static boolean teacherOnly(CopilotPatchOp op) {
    return op instanceof CopilotPatchOp.SetCaseNote
        || op instanceof CopilotPatchOp.ConfirmCaseNotes
        || op instanceof CopilotPatchOp.SkipRehearsal
        || op instanceof CopilotPatchOp.ApproveSummary;
  }

  // Despacha una operación; las de juicio del docente solo las manda TEACHER.
  private static void dispatch(int index, CopilotPatchOp op, DraftState state, DimensionOps dims,
      CaseOps cases) {
    if (state.author == CopilotPatchAuthor.COPILOT && teacherOnly(op)) {
      state.reject(index, CopilotPatchViolation.NOT_ALLOWED_FOR_AUTHOR,
          "Esa operación solo la confirma el docente");
      return;
    }
    switch (op) {
      case CopilotPatchOp.SetScope o -> dims.setScope(index, o);
      case CopilotPatchOp.UpsertDimension o -> dims.upsertDimension(index, o);
      case CopilotPatchOp.SetLevels o -> dims.setLevels(index, o);
      case CopilotPatchOp.RemoveDimension o -> dims.removeDimension(index, o);
      case CopilotPatchOp.SetTeacherPrompt o -> dims.setTeacherPrompt(index, o);
      case CopilotPatchOp.SelectSkill o -> dims.selectSkill(index, o);
      case CopilotPatchOp.AttachSkillMarkdown o -> dims.attachSkillMarkdown(index, o);
      case CopilotPatchOp.RemoveSkill o -> dims.removeSkill(index, o);
      case CopilotPatchOp.RequestCases o -> cases.requestCases(index, o);
      case CopilotPatchOp.SetCaseNote o -> cases.setCaseNote(index, o);
      case CopilotPatchOp.ConfirmCaseNotes o -> cases.confirmCaseNotes(index, o);
      case CopilotPatchOp.SkipRehearsal o -> cases.skipRehearsal(index, o);
      case CopilotPatchOp.ApproveSummary o -> cases.approveSummary(index, o);
      case CopilotPatchOp.SetSkillsDecision o -> cases.setSkillsDecision(index, o);
      case CopilotPatchOp.SetGuideMode o -> cases.setGuideMode(index, o);
    }
  }

  /** Estado mutable de una aplicación; vive solo dentro de apply. */
  private static final class DraftState {
    /** Copia de trabajo del bundle parcial. */
    private final ObjectNode root;
    /** Arreglo de dimensiones dentro de la copia de trabajo. */
    private final ArrayNode dimensions;
    /** Arreglo de casos dentro de la copia de trabajo. */
    private final ArrayNode cases;
    /** Quién propone el parche. */
    private final CopilotPatchAuthor author;
    /** Foco del turno, o null si no hay foco. */
    private final CopilotFocus focus;
    /** Número del turno, para registrar las ediciones. */
    private final int turnNo;
    /** Estado de revisión y ensayo de cada caso, por índice. */
    private final Map<Integer, CaseStatus> caseStatus = new LinkedHashMap<>();
    /** Última edición por elemento. */
    private final Map<String, CopilotDraftMeta.Edit> edits = new LinkedHashMap<>();
    /** Motivos por los que el parche no se aplica. */
    private final List<CopilotPatchViolation> violations = new ArrayList<>();
    /** Pedidos de generación de casos. */
    private final List<CopilotPatchOp.CaseRequest> caseRequests = new ArrayList<>();
    /** Decisión sobre skills. */
    private SkillsDecision skillsDecision;
    /** Modo de acompañamiento. */
    private CopilotDraftMeta.Guide guide;
    /** Si el docente aprobó el resumen. */
    private boolean summaryApproved;
    /** Si el desafío usa rúbrica propia. */
    private boolean ownRubric;
    /** Catálogo y control de skills en línea. */
    private final CopilotSkillRules skillRules;
    /** Rúbrica heredable del curso; nulo si el llamador no administra la herencia. */
    private final CopilotInheritedRubric inherited;


    /**
     * @param source bundle parcial de partida
     * @param meta metadatos de partida
     * @param turnOf autor, foco, número y reglas de skills del turno
     */
    DraftState(JsonNode source, CopilotDraftMeta meta, Turn turnOf) {
      this.root = source.isObject() ? ((ObjectNode) source).deepCopy() : JsonNodeFactory.instance.objectNode();
      this.dimensions = arrayOf(DIMENSIONS);
      this.cases = arrayOf(GOLDEN_CASES);
      this.author = turnOf.author();
      this.focus = turnOf.focus();
      this.turnNo = turnOf.turnNo();
      this.skillRules = turnOf.skillRules();
      this.inherited = turnOf.inherited();
      meta.caseStatus().forEach(status -> caseStatus.put(status.index(), status));
      meta.edits().forEach(edit -> edits.put(edit.path(), edit));
      this.skillsDecision = meta.skillsDecision();
      this.guide = meta.guide();
      this.summaryApproved = meta.summaryApproved();
      this.ownRubric = meta.ownRubric();
    }

    private boolean isChallenge() {
      return "CHALLENGE".equals(root.path("kind").asText(null));
    }

    // Un desafío que hereda la rúbrica del curso: sus dimensiones son de solo
    // lectura. Solo si el llamador administra la herencia.
    private boolean rubricIsInherited() {
      return inherited != null && isChallenge() && !ownRubric;
    }

    // Cambia de rúbrica: quita dimensiones y casos (sus notas ya no
    // corresponden) y, si hereda, deja las del curso. Sin herencia
    // administrada no toca nada.
    private void resetRubricOnScopeChange(boolean inherits) {
      if (inherited == null) {
        return;
      }
      dimensions.removeAll();
      cases.removeAll();
      caseStatus.clear();
      summaryApproved = false;
      edits.keySet().removeIf(path -> path.startsWith(DIMENSIONS) || path.startsWith(GOLDEN_CASES)
          || "summary".equals(path));
      if (inherits) {
        inherited.copyOfDimensions().forEach(dimensions::add);
      }
    }

    private boolean hasSkills() {
      return !arrayOf(SKILLS).isEmpty();
    }

    // Elegir una skill es decidir usarla: la decisión pasa a USE desde PENDING,
    // SKIP o INHERIT. En un desafío que heredaba las del curso las reemplaza: no
    // se combinan (decisión 4 del plan §7.4b).
    private void useSkillsDecision() {
      if (skillsDecision != SkillsDecision.USE) {
        skillsDecision = SkillsDecision.USE;
        touch("skills_decision");
      }
    }

    private ArrayNode arrayOf(String field) {
      JsonNode existing = root.get(field);
      if (existing != null && existing.isArray()) {
        return (ArrayNode) existing;
      }
      return root.putArray(field);
    }

    private void reject(int index, String code, String message) {
      violations.add(new CopilotPatchViolation("/patch/" + index + "/op", code, message));
    }

    // Una skill rechazada se señala por su posición en skills[] (la que
    // tendría si se aceptara), para que el docente vea cuál es.
    private void rejectSkill(int position, String code, String message) {
      violations.add(new CopilotPatchViolation("skills[" + position + "]", code, message));
    }

    private void rejectField(int index, String field, String code, String message) {
      violations.add(new CopilotPatchViolation("/patch/" + index + "/" + field, code, message));
    }

    /**
     * Con foco, solo se permite el mismo elemento; sin foco, cualquiera.
     * @param index posición de la operación en el parche
     * @return true si la operación toca otro elemento que el foco
     */
    private boolean outOfFocus(int index) {
      if (focus == null) {
        return false;
      }
      reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La operación toca otro elemento que el foco");
      return true;
    }

    private boolean caseFocusIs(int caseIndex) {
      return focus != null && focus.kind() == CopilotFocus.Kind.CASE && focus.caseIndex() == caseIndex;
    }

    /**
     * Registra la edición de un elemento y anula la aprobación del resumen:
     * cualquier cambio la anula.
     * @param path elemento editado
     */
    private void touch(String path) {
      edits.put(path, new CopilotDraftMeta.Edit(path, author, turnNo));
      summaryApproved = false;
    }

    private void markRehearsalsStale() {
      for (int i = 0; i < cases.size(); i++) {
        if (statusOf(i).rehearsal() == RehearsalState.DONE) {
          setRehearsal(i, RehearsalState.STALE);
        }
      }
    }

    private void markAllCasesForReview() {
      for (int i = 0; i < cases.size(); i++) {
        setReview(i, ReviewStatus.TO_REVIEW);
      }
    }

    /**
     * Cambia el ensayo de un caso y conserva el resto de su estado.
     * @param index posición del caso
     * @param rehearsal ensayo nuevo
     */
    private void setRehearsal(int index, RehearsalState rehearsal) {
      CaseStatus current = statusOf(index);
      caseStatus.put(index, new CaseStatus(index, current.status(), rehearsal, current.rehearsalScores(),
          current.generation(), current.teamRehearsal()));
    }

    /**
     * Cambia la revisión de un caso y conserva el resto de su estado.
     * @param index posición del caso
     * @param review revisión nueva
     */
    private void setReview(int index, ReviewStatus review) {
      CaseStatus current = statusOf(index);
      caseStatus.put(index, new CaseStatus(index, review, current.rehearsal(), current.rehearsalScores(),
          current.generation(), current.teamRehearsal()));
    }

    private CaseStatus statusOf(int index) {
      return caseStatus.getOrDefault(index, CaseStatus.initial(index));
    }

    private boolean caseExists(int index) {
      return index >= 0 && index < cases.size() && cases.get(index).isObject();
    }

    private ObjectNode findDimension(String key) {
      int position = positionOfDimension(key);
      return position < 0 ? null : (ObjectNode) dimensions.get(position);
    }

    private int positionOfDimension(String key) {
      for (int i = 0; i < dimensions.size(); i++) {
        if (key.equals(dimensions.get(i).path(KEY).asText(null))) {
          return i;
        }
      }
      return -1;
    }

    private static ObjectNode objectOf(ObjectNode parent, String field) {
      JsonNode existing = parent.get(field);
      if (existing instanceof ObjectNode node) {
        return node;
      }
      return parent.putObject(field);
    }

    private static boolean sameWeight(JsonNode current, BigDecimal weight) {
      return current != null && current.isNumber() && current.decimalValue().compareTo(weight) == 0;
    }

    private Result result(List<CopilotPatchOp> ops) {
      root.put("schema_version", SCHEMA_VERSION);
      List<CaseStatus> statuses = new ArrayList<>();
      for (int i = 0; i < cases.size(); i++) {
        statuses.add(statusOf(i));
      }
      var meta = new CopilotDraftMeta(statuses, skillsDecision, summaryApproved, ownRubric,
          new ArrayList<>(edits.values()), guide);
      return new Result(root, meta, ops, List.of(), caseRequests);
    }

  }

  /** Operaciones sobre alcance, dimensiones, instrucciones y skills. */
  static final class DimensionOps {
    /** Estado compartido de la aplicación. */
    private final DraftState s;

    DimensionOps(DraftState state) {
      this.s = state;
    }

    void setScope(int index, CopilotPatchOp.SetScope op) {
      if (s.outOfFocus(index)) {
        return;
      }
      if (op.kind() == BundleKind.CHALLENGE && op.challengeId() == null) {
        s.reject(index, CopilotPatchViolation.INVALID_VALUE, "Un desafío necesita challenge_id");
        return;
      }
      if (op.kind() == BundleKind.COURSE && op.challengeId() != null) {
        s.reject(index, CopilotPatchViolation.INVALID_VALUE, "Un curso no lleva challenge_id");
        return;
      }
      if (!inheritable(op)) {
        s.reject(index, CopilotPatchViolation.CHALLENGE_RUBRIC_NOT_INHERITABLE,
            "El curso no tiene calibración activa: no hay rúbrica que heredar");
        return;
      }
      String currentKind = s.root.path("kind").asText(null);
      String currentChallenge = s.root.path(CHALLENGE_ID).isTextual() ? s.root.get(CHALLENGE_ID).asText() : null;
      String newChallenge = op.challengeId() == null ? null : op.challengeId().toString();
      if (op.kind().name().equals(currentKind)
          && Objects.equals(newChallenge, currentChallenge)
          && op.ownRubric() == s.ownRubric) {
        return;
      }
      s.root.put("kind", op.kind().name());
      if (newChallenge == null) {
        s.root.putNull(CHALLENGE_ID);
      } else {
        s.root.put(CHALLENGE_ID, newChallenge);
      }
      s.ownRubric = op.ownRubric();
      s.resetRubricOnScopeChange(op.kind() == BundleKind.CHALLENGE && !op.ownRubric());
      s.touch("scope");
    }

    // Heredar solo se puede si el curso tiene una calibración activa.
    private boolean inheritable(CopilotPatchOp.SetScope op) {
      boolean inherits = op.kind() == BundleKind.CHALLENGE && !op.ownRubric();
      return s.inherited == null || !inherits || s.inherited.available();
    }

    // La rúbrica heredada del curso no se edita; para cambiarla hay que elegir
    // rúbrica propia.
    private boolean rejectIfInherited(int index) {
      if (!s.rubricIsInherited()) {
        return false;
      }
      s.reject(index, CopilotPatchViolation.RUBRIC_INHERITED, "La rúbrica del desafío es la del curso");
      return true;
    }

    void upsertDimension(int index, CopilotPatchOp.UpsertDimension op) {
      if (rejectIfInherited(index)) {
        return;
      }
      if (s.focus != null && (s.focus.kind() != CopilotFocus.Kind.DIMENSION_FIELD || !op.key().equals(s.focus.key()))) {
        s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La operación toca otra dimensión que el foco");
        return;
      }
      ObjectNode dim = s.findDimension(op.key());
      if (dim == null) {
        upsertNewDimension(index, op);
        return;
      }
      List<String> changed = changedFields(dim, op);
      if (changed.isEmpty()) {
        return;
      }
      if (s.focus != null && !changed.stream().allMatch(field -> field.equals(s.focus.field()))) {
        s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "El foco es otro campo de la dimensión");
        return;
      }
      writeFields(dim, op);
      for (String field : changed) {
        s.touch(DIMENSIONS + "[" + op.key() + "]." + field);
      }
      s.markRehearsalsStale();
    }

    /**
     * Campos de la dimensión que el parche cambia respecto de lo guardado.
     * @param dim dimensión guardada
     * @param op operación del parche
     * @return nombres de los campos que cambian
     */
    private static List<String> changedFields(ObjectNode dim, CopilotPatchOp.UpsertDimension op) {
      List<String> changed = new ArrayList<>();
      if (op.name() != null && !op.name().equals(dim.path(NAME).asText(null))) {
        changed.add(NAME);
      }
      if (op.weight() != null && !DraftState.sameWeight(dim.get(WEIGHT), op.weight())) {
        changed.add(WEIGHT);
      }
      if (op.description() != null && !op.description().equals(dim.path(DESCRIPTION).asText(null))) {
        changed.add(DESCRIPTION);
      }
      return changed;
    }

    /**
     * Escribe en la dimensión los campos que trae el parche.
     * @param dim dimensión a escribir
     * @param op operación del parche
     */
    private static void writeFields(ObjectNode dim, CopilotPatchOp.UpsertDimension op) {
      if (op.name() != null) {
        dim.put(NAME, op.name());
      }
      if (op.weight() != null) {
        dim.put(WEIGHT, op.weight());
      }
      if (op.description() != null) {
        dim.put(DESCRIPTION, op.description());
      }
    }

    void upsertNewDimension(int index, CopilotPatchOp.UpsertDimension op) {
      if (s.outOfFocus(index)) {
        return;
      }
      if (op.name() == null || op.weight() == null || op.description() == null) {
        s.reject(index, CopilotPatchViolation.REQUIRED, "Una dimensión nueva necesita nombre, peso y descripción");
        return;
      }
      if (s.dimensions.size() >= MAX_DIMENSIONS) {
        s.reject(index, CopilotPatchViolation.TOO_MANY_DIMENSIONS, "Un borrador admite hasta 10 dimensiones");
        return;
      }
      ObjectNode dim = s.dimensions.addObject();
      dim.put(KEY, op.key());
      dim.put(NAME, op.name());
      dim.put(WEIGHT, op.weight());
      dim.put(DESCRIPTION, op.description());
      s.touch(DIMENSIONS + "[" + op.key() + "]");
      s.markRehearsalsStale();
      s.markAllCasesForReview();
    }

    /**
     * Cambia los niveles pedidos de una dimensión. Con foco, solo se toca ese
     * nivel. Cada nivel cambiado marca el ensayo como desactualizado y anula el
     * resumen (vía {@code touch}); un nivel igual al guardado no cuenta. La
     * nota de referencia la pone el código ({@link CopilotLevel}).
     * @param index posición de la operación en el parche
     * @param op niveles pedidos
     */
    void setLevels(int index, CopilotPatchOp.SetLevels op) {
      if (rejectIfInherited(index)) {
        return;
      }
      ObjectNode dim = s.findDimension(op.key());
      if (dim == null) {
        s.reject(index, CopilotPatchViolation.UNKNOWN_DIMENSION, "La dimensión no existe en el borrador");
        return;
      }
      if (s.focus != null && (s.focus.kind() != CopilotFocus.Kind.DIMENSION_FIELD || !op.key().equals(s.focus.key()))) {
        s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La operación toca otra dimensión que el foco");
        return;
      }
      List<CopilotLevel> changed = changedLevels(index, dim, op);
      if (changed.isEmpty()) {
        return;
      }
      ObjectNode levels = DraftState.objectOf(dim, "levels");
      for (CopilotLevel level : changed) {
        levels.set(level.jsonKey(), levelNode(op.of(level), level));
        s.touch(DIMENSIONS + "[" + op.key() + "]." + level.focusField());
      }
      s.markRehearsalsStale();
    }

    /**
     * Niveles que el parche cambia respecto de lo guardado.
     * @param index posición de la operación en el parche
     * @param dim dimensión a comparar
     * @param op niveles pedidos
     * @return niveles que cambian; vacío si no cambia ninguno o el foco no lo deja
     */
    private List<CopilotLevel> changedLevels(int index, ObjectNode dim, CopilotPatchOp.SetLevels op) {
      JsonNode stored = dim.get("levels");
      List<CopilotLevel> changed = new ArrayList<>();
      for (CopilotLevel level : CopilotLevel.values()) {
        CopilotPatchOp.LevelText text = op.of(level);
        if (text == null) {
          continue;
        }
        if (s.focus != null && !level.focusField().equals(s.focus.field())) {
          s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "El foco es otro nivel de la dimensión");
          return List.of();
        }
        JsonNode current = stored == null ? null : stored.get(level.jsonKey());
        if (!levelNode(text, level).equals(current)) {
          changed.add(level);
        }
      }
      return changed;
    }

    /**
     * Nodo de un nivel del bundle v2: conducta, ejemplo y la nota de referencia
     * fija.
     * @param text conducta y ejemplo del nivel
     * @param level nivel, de donde sale la nota
     * @return {@code {behavior, example, reference_score}}
     */
    private static ObjectNode levelNode(CopilotPatchOp.LevelText text, CopilotLevel level) {
      ObjectNode node = JsonNodeFactory.instance.objectNode();
      node.put("behavior", text.behavior());
      node.put("example", text.example());
      node.put("reference_score", level.referenceScore());
      return node;
    }

    void removeDimension(int index, CopilotPatchOp.RemoveDimension op) {
      if (rejectIfInherited(index)) {
        return;
      }
      if (s.outOfFocus(index)) {
        return;
      }
      int position = s.positionOfDimension(op.key());
      if (position < 0) {
        s.reject(index, CopilotPatchViolation.UNKNOWN_DIMENSION, "La dimensión no existe en el borrador");
        return;
      }
      s.dimensions.remove(position);
      for (JsonNode golden : s.cases) {
        for (String field : List.of(REFERENCE_SCORES, SCORE_SOURCE, SCORE_JUSTIFICATIONS)) {
          if (golden.get(field) instanceof ObjectNode node) {
            node.remove(op.key());
          }
        }
      }
      s.touch(DIMENSIONS + "[" + op.key() + "]");
      s.markRehearsalsStale();
      s.markAllCasesForReview();
    }

    void setTeacherPrompt(int index, CopilotPatchOp.SetTeacherPrompt op) {
      if (s.focus != null && s.focus.kind() != CopilotFocus.Kind.TEACHER_PROMPT) {
        s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La operación toca las instrucciones y el foco no");
        return;
      }
      if (op.text().equals(s.root.path(TEACHER_PROMPT).asText(null))) {
        return;
      }
      s.root.put(TEACHER_PROMPT, op.text());
      s.touch(TEACHER_PROMPT);
      s.markRehearsalsStale();
    }

    void selectSkill(int index, CopilotPatchOp.SelectSkill op) {
      if (s.outOfFocus(index)) {
        return;
      }
      ArrayNode skills = s.arrayOf(SKILLS);
      for (JsonNode skill : skills) {
        if (op.key().equals(skill.path(KEY).asText(null))) {
          return;
        }
      }
      if (!s.skillRules.allows(op.key())) {
        s.rejectSkill(skills.size(), CopilotPatchViolation.SKILL_UNKNOWN,
            "La skill de la operación " + index + " no está en el catálogo disponible para el docente");
        return;
      }
      skills.addObject().put(KEY, op.key());
      s.useSkillsDecision();
      s.touch(SKILLS);
      s.markRehearsalsStale();
    }

    void attachSkillMarkdown(int index, CopilotPatchOp.AttachSkillMarkdown op) {
      if (s.outOfFocus(index)) {
        return;
      }
      ArrayNode skills = s.arrayOf(SKILLS);
      for (int i = 0; i < skills.size(); i++) {
        JsonNode skill = skills.get(i);
        if (op.name().equals(skill.path(NAME).asText(null)) && !skill.has(KEY)) {
          if (!op.markdown().equals(skill.path(MARKDOWN).asText(null)) && !inlineRejected(i, op)) {
            ((ObjectNode) skill).put(MARKDOWN, op.markdown());
            s.touch(SKILLS);
            s.markRehearsalsStale();
          }
          return;
        }
      }
      if (inlineRejected(skills.size(), op)) {
        return;
      }
      ObjectNode inline = skills.addObject();
      inline.put(NAME, op.name());
      inline.put(MARKDOWN, op.markdown());
      s.useSkillsDecision();
      s.touch(SKILLS);
      s.markRehearsalsStale();
    }

    private boolean inlineRejected(int position, CopilotPatchOp.AttachSkillMarkdown op) {
      var rejection = s.skillRules.inlineRejection(op.name(), op.markdown());
      rejection.ifPresent(reason -> s.rejectSkill(position, CopilotPatchViolation.SKILL_CONTENT_REJECTED, reason));
      return rejection.isPresent();
    }

    // Quita una skill por clave (catálogo) o por nombre (en línea). Si no está
    // en el borrador es una violación, como quitar una dimensión inexistente.
    void removeSkill(int index, CopilotPatchOp.RemoveSkill op) {
      if (s.outOfFocus(index)) {
        return;
      }
      ArrayNode skills = s.arrayOf(SKILLS);
      for (int i = 0; i < skills.size(); i++) {
        JsonNode skill = skills.get(i);
        boolean byKey = op.key() != null && op.key().equals(skill.path(KEY).asText(null));
        boolean byName = op.name() != null && !skill.has(KEY) && op.name().equals(skill.path(NAME).asText(null));
        if (byKey || byName) {
          skills.remove(i);
          s.touch(SKILLS);
          s.markRehearsalsStale();
          return;
        }
      }
      s.rejectField(index, op.key() != null ? KEY : NAME, CopilotPatchViolation.SKILL_NOT_SELECTED,
          "Esa skill no está elegida en el borrador");
    }

  }

  /** Operaciones sobre casos, ensayos, resumen y decisión de skills. */
  static final class CaseOps {
    /** Estado compartido de la aplicación. */
    private final DraftState s;

    CaseOps(DraftState state) {
      this.s = state;
    }

    void requestCases(int index, CopilotPatchOp.RequestCases op) {
      if (s.outOfFocus(index)) {
        return;
      }
      s.caseRequests.addAll(op.cases());
    }

    void setCaseNote(int index, CopilotPatchOp.SetCaseNote op) {
      if (s.focus != null && !s.caseFocusIs(op.caseIndex())) {
        s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La nota es de otro caso que el foco");
        return;
      }
      if (!s.caseExists(op.caseIndex())) {
        s.rejectField(index, "case", CopilotPatchViolation.CASE_NOT_FOUND,
            "El índice de caso tiene que estar entre 0 y la cantidad de casos menos 1");
        return;
      }
      if (s.findDimension(op.key()) == null) {
        s.reject(index, CopilotPatchViolation.UNKNOWN_DIMENSION, "La dimensión no existe en el borrador");
        return;
      }
      ObjectNode golden = (ObjectNode) s.cases.get(op.caseIndex());
      ObjectNode scores = DraftState.objectOf(golden, REFERENCE_SCORES);
      JsonNode previous = scores.get(op.key());
      if (previous != null && previous.isIntegralNumber() && previous.intValue() == op.score()) {
        return;
      }
      scores.put(op.key(), op.score());
      DraftState.objectOf(golden, SCORE_SOURCE).put(op.key(), TEACHER);
      CaseStatus current = s.statusOf(op.caseIndex());
      RehearsalState rehearsal = current.rehearsal() == RehearsalState.DONE
          ? RehearsalState.STALE : current.rehearsal();
      s.caseStatus.put(op.caseIndex(),
          new CaseStatus(op.caseIndex(), ReviewStatus.TO_REVIEW, rehearsal, current.rehearsalScores(),
              current.generation(), current.teamRehearsal()));
      s.touch(GOLDEN_CASES + "[" + op.caseIndex() + "].reference_scores." + op.key());
    }

    void confirmCaseNotes(int index, CopilotPatchOp.ConfirmCaseNotes op) {
      if (s.focus != null && !s.caseFocusIs(op.caseIndex())) {
        s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "El caso no es el del foco");
        return;
      }
      if (!s.caseExists(op.caseIndex())) {
        s.rejectField(index, "case", CopilotPatchViolation.CASE_NOT_FOUND,
            "El índice de caso tiene que estar entre 0 y la cantidad de casos menos 1");
        return;
      }
      CaseStatus current = s.statusOf(op.caseIndex());
      if (current.status() == ReviewStatus.CONFIRMED) {
        return;
      }
      s.caseStatus.put(op.caseIndex(),
          new CaseStatus(op.caseIndex(), ReviewStatus.CONFIRMED, current.rehearsal(), current.rehearsalScores(),
              current.generation(), current.teamRehearsal()));
      s.touch(GOLDEN_CASES + "[" + op.caseIndex() + "].confirmed");
    }

    void skipRehearsal(int index, CopilotPatchOp.SkipRehearsal op) {
      if (s.focus != null && !s.caseFocusIs(op.caseIndex())) {
        s.reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "El caso no es el del foco");
        return;
      }
      if (!s.caseExists(op.caseIndex())) {
        s.rejectField(index, "case", CopilotPatchViolation.CASE_NOT_FOUND,
            "El índice de caso tiene que estar entre 0 y la cantidad de casos menos 1");
        return;
      }
      CaseStatus current = s.statusOf(op.caseIndex());
      if (current.rehearsal() == RehearsalState.SKIPPED) {
        return;
      }
      s.caseStatus.put(op.caseIndex(), new CaseStatus(op.caseIndex(), current.status(),
          RehearsalState.SKIPPED, current.rehearsalScores(), current.generation(), current.teamRehearsal()));
      s.touch(GOLDEN_CASES + "[" + op.caseIndex() + "].rehearsal");
    }

    void approveSummary(int index, CopilotPatchOp.ApproveSummary op) {
      if (s.outOfFocus(index)) {
        return;
      }
      s.summaryApproved = true;
      s.edits.put("summary", new CopilotDraftMeta.Edit("summary", s.author, s.turnNo));
    }

    // El modo de acompañamiento no toca el bundle: solo cambia el draft_meta.
    void setGuideMode(int index, CopilotPatchOp.SetGuideMode op) {
      if (s.outOfFocus(index)) {
        return;
      }
      s.guide = new CopilotDraftMeta.Guide(op.mode(), op.lang());
    }

    // USE y SKIP: SKIP vacía las skills elegidas (sin skills no entrega
    // ninguna). INHERIT, solo en un desafío: vuelve a las skills del curso.
    void setSkillsDecision(int index, CopilotPatchOp.SetSkillsDecision op) {
      if (s.outOfFocus(index)) {
        return;
      }
      SkillsDecision next = op.decision();
      if (next == SkillsDecision.INHERIT && !s.isChallenge()) {
        s.rejectField(index, "inherit", CopilotPatchViolation.INVALID_VALUE,
            "Solo un desafío puede heredar las skills del curso");
        return;
      }
      boolean clears = next != SkillsDecision.USE && s.hasSkills();
      if (next == s.skillsDecision && !clears) {
        return;
      }
      s.skillsDecision = next;
      if (clears) {
        s.root.putArray(SKILLS);
        s.touch(SKILLS);
      }
      s.touch("skills_decision");
      s.markRehearsalsStale();
    }

  }
}
