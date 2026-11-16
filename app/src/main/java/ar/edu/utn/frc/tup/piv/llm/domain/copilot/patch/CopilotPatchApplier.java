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

/** Aplica un parche al borrador (bundle v2 parcial + metadatos). Función pura: nunca muta la entrada.
 * Reglas duras (diseno-copiloto-k1.md §4b y §6):
 * <ul>
 *   <li>Las operaciones de juicio del docente ({@code set_case_note}, {@code confirm_case_notes},
 *       {@code skip_rehearsal}, {@code approve_summary}) solo las manda {@link CopilotPatchAuthor#TEACHER}.</li>
 *   <li>Con foco, cualquier operación que toque otro elemento se rechaza.</li>
 *   <li>Todo o nada: si hay una violación, no se aplica ninguna operación del parche.</li>
 *   <li>Efectos en cadena: cambiar una nota deja ese caso por revisar; agregar o quitar una dimensión con casos
 *       armados deja todos los casos por revisar; cambiar dimensiones, criterios, skills o el prompt deja STALE
 *       los ensayos hechos; cualquier cambio anula la aprobación del resumen.</li>
 *   <li>{@code request_cases} no toca el borrador: los pedidos se devuelven para que otra tarea los encole.</li>
 * </ul>
 * Los pesos no se fuerzan a sumar 100: eso lo controla el checklist de etapas. */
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

  private CopilotPatchApplier() {
  }

  /** Resultado de aplicar un parche.
   * @param bundleDraft borrador nuevo, o una copia del anterior si hubo violaciones
   * @param draftMeta metadatos nuevos, o los anteriores si hubo violaciones
   * @param applied operaciones aplicadas; vacío si hubo violaciones
   * @param violations motivos por los que no se aplicó nada
   * @param caseRequests pedidos de generación, para que los encole otra tarea */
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

  /** Aplica el parche.
   * @param bundleDraft bundle v2 parcial actual; no se modifica
   * @param draftMeta metadatos actuales; no se modifican
   * @param ops operaciones ya parseadas
   * @param author quién propone el parche
   * @param focus foco del turno, o null si no hay foco
   * @param turnNo número del turno, para registrar las ediciones
   * @return borrador y metadatos nuevos, o violaciones sin cambios */
  public static Result apply(JsonNode bundleDraft, CopilotDraftMeta draftMeta, List<CopilotPatchOp> ops,
      CopilotPatchAuthor author, CopilotFocus focus, int turnNo) {
    Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
    Objects.requireNonNull(draftMeta, "draftMeta es obligatorio");
    Objects.requireNonNull(ops, "ops es obligatorio");
    Objects.requireNonNull(author, "author es obligatorio");
    var work = new Work(bundleDraft, draftMeta, author, focus, turnNo);
    for (int i = 0; i < ops.size(); i++) {
      work.apply(i, ops.get(i));
    }
    if (!work.violations.isEmpty()) {
      return new Result(bundleDraft.deepCopy(), draftMeta, List.of(), work.violations, List.of());
    }
    return work.result(ops);
  }

  /** Estado de trabajo mutable de una aplicación. Vive solo dentro de {@link #apply}. */
  private static final class Work {
    private final ObjectNode root;
    private final ArrayNode dimensions;
    private final ArrayNode cases;
    private final CopilotPatchAuthor author;
    private final CopilotFocus focus;
    private final int turnNo;
    private final Map<Integer, CaseStatus> caseStatus = new LinkedHashMap<>();
    private final Map<String, CopilotDraftMeta.Edit> edits = new LinkedHashMap<>();
    private final List<CopilotPatchViolation> violations = new ArrayList<>();
    private final List<CopilotPatchOp.CaseRequest> caseRequests = new ArrayList<>();
    private SkillsDecision skillsDecision;
    private boolean summaryApproved;
    private boolean ownRubric;

    Work(JsonNode source, CopilotDraftMeta meta, CopilotPatchAuthor author, CopilotFocus focus, int turnNo) {
      this.root = source.isObject() ? ((ObjectNode) source).deepCopy() : JsonNodeFactory.instance.objectNode();
      this.dimensions = arrayOf(DIMENSIONS);
      this.cases = arrayOf(GOLDEN_CASES);
      this.author = author;
      this.focus = focus;
      this.turnNo = turnNo;
      meta.caseStatus().forEach(status -> caseStatus.put(status.index(), status));
      meta.edits().forEach(edit -> edits.put(edit.path(), edit));
      this.skillsDecision = meta.skillsDecision();
      this.summaryApproved = meta.summaryApproved();
      this.ownRubric = meta.ownRubric();
    }

    private ArrayNode arrayOf(String field) {
      JsonNode existing = root.get(field);
      if (existing != null && existing.isArray()) {
        return (ArrayNode) existing;
      }
      return root.putArray(field);
    }

    void apply(int index, CopilotPatchOp op) {
      if (author == CopilotPatchAuthor.COPILOT && teacherOnly(op)) {
        reject(index, CopilotPatchViolation.NOT_ALLOWED_FOR_AUTHOR,
            "Esa operación solo la confirma el docente");
        return;
      }
      switch (op) {
        case CopilotPatchOp.SetScope o -> setScope(index, o);
        case CopilotPatchOp.UpsertDimension o -> upsertDimension(index, o);
        case CopilotPatchOp.RemoveDimension o -> removeDimension(index, o);
        case CopilotPatchOp.SetTeacherPrompt o -> setTeacherPrompt(index, o);
        case CopilotPatchOp.SelectSkill o -> selectSkill(index, o);
        case CopilotPatchOp.AttachSkillMarkdown o -> attachSkillMarkdown(index, o);
        case CopilotPatchOp.RequestCases o -> requestCases(index, o);
        case CopilotPatchOp.SetCaseNote o -> setCaseNote(index, o);
        case CopilotPatchOp.ConfirmCaseNotes o -> confirmCaseNotes(index, o);
        case CopilotPatchOp.SkipRehearsal o -> skipRehearsal(index, o);
        case CopilotPatchOp.ApproveSummary o -> approveSummary(index, o);
        case CopilotPatchOp.SetSkillsDecision o -> setSkillsDecision(index, o);
      }
    }

    private static boolean teacherOnly(CopilotPatchOp op) {
      return op instanceof CopilotPatchOp.SetCaseNote
          || op instanceof CopilotPatchOp.ConfirmCaseNotes
          || op instanceof CopilotPatchOp.SkipRehearsal
          || op instanceof CopilotPatchOp.ApproveSummary;
    }

    private void reject(int index, String code, String message) {
      violations.add(new CopilotPatchViolation("/patch/" + index + "/op", code, message));
    }

    private void rejectField(int index, String field, String code, String message) {
      violations.add(new CopilotPatchViolation("/patch/" + index + "/" + field, code, message));
    }

    /** Con foco, solo se permite el mismo elemento; sin foco, cualquiera. */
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

    private void setScope(int index, CopilotPatchOp.SetScope op) {
      if (outOfFocus(index)) {
        return;
      }
      if (op.kind() == BundleKind.CHALLENGE && op.challengeId() == null) {
        reject(index, CopilotPatchViolation.INVALID_VALUE, "Un desafío necesita challenge_id");
        return;
      }
      if (op.kind() == BundleKind.COURSE && op.challengeId() != null) {
        reject(index, CopilotPatchViolation.INVALID_VALUE, "Un curso no lleva challenge_id");
        return;
      }
      String currentKind = root.path("kind").asText(null);
      String currentChallenge = root.path("challenge_id").isTextual() ? root.get("challenge_id").asText() : null;
      String newChallenge = op.challengeId() == null ? null : op.challengeId().toString();
      if (op.kind().name().equals(currentKind)
          && Objects.equals(newChallenge, currentChallenge)
          && op.ownRubric() == ownRubric) {
        return;
      }
      root.put("kind", op.kind().name());
      if (newChallenge == null) {
        root.putNull("challenge_id");
      } else {
        root.put("challenge_id", newChallenge);
      }
      ownRubric = op.ownRubric();
      touch("scope");
    }

    private void upsertDimension(int index, CopilotPatchOp.UpsertDimension op) {
      if (focus != null && (focus.kind() != CopilotFocus.Kind.DIMENSION_FIELD || !op.key().equals(focus.key()))) {
        reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La operación toca otra dimensión que el foco");
        return;
      }
      ObjectNode dim = findDimension(op.key());
      if (dim == null) {
        upsertNewDimension(index, op);
        return;
      }
      List<String> changed = new ArrayList<>();
      if (op.name() != null && !op.name().equals(dim.path("name").asText(null))) {
        changed.add("name");
      }
      if (op.weight() != null && !sameWeight(dim.get("weight"), op.weight())) {
        changed.add("weight");
      }
      if (op.description() != null && !op.description().equals(dim.path("description").asText(null))) {
        changed.add("description");
      }
      if (changed.isEmpty()) {
        return;
      }
      if (focus != null && !changed.stream().allMatch(field -> field.equals(focus.field()))) {
        reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "El foco es otro campo de la dimensión");
        return;
      }
      if (op.name() != null) {
        dim.put("name", op.name());
      }
      if (op.weight() != null) {
        dim.put("weight", op.weight());
      }
      if (op.description() != null) {
        dim.put("description", op.description());
      }
      for (String field : changed) {
        touch(DIMENSIONS + "[" + op.key() + "]." + field);
      }
      markRehearsalsStale();
    }

    private void upsertNewDimension(int index, CopilotPatchOp.UpsertDimension op) {
      if (outOfFocus(index)) {
        return;
      }
      if (op.name() == null || op.weight() == null || op.description() == null) {
        reject(index, CopilotPatchViolation.REQUIRED, "Una dimensión nueva necesita nombre, peso y descripción");
        return;
      }
      if (dimensions.size() >= MAX_DIMENSIONS) {
        reject(index, CopilotPatchViolation.TOO_MANY_DIMENSIONS, "Un borrador admite hasta 10 dimensiones");
        return;
      }
      ObjectNode dim = dimensions.addObject();
      dim.put("key", op.key());
      dim.put("name", op.name());
      dim.put("weight", op.weight());
      dim.put("description", op.description());
      touch(DIMENSIONS + "[" + op.key() + "]");
      markRehearsalsStale();
      markAllCasesForReview();
    }

    private void removeDimension(int index, CopilotPatchOp.RemoveDimension op) {
      if (outOfFocus(index)) {
        return;
      }
      int position = positionOfDimension(op.key());
      if (position < 0) {
        reject(index, CopilotPatchViolation.UNKNOWN_DIMENSION, "La dimensión no existe en el borrador");
        return;
      }
      dimensions.remove(position);
      for (JsonNode golden : cases) {
        for (String field : List.of(REFERENCE_SCORES, SCORE_SOURCE, SCORE_JUSTIFICATIONS)) {
          if (golden.get(field) instanceof ObjectNode node) {
            node.remove(op.key());
          }
        }
      }
      touch(DIMENSIONS + "[" + op.key() + "]");
      markRehearsalsStale();
      markAllCasesForReview();
    }

    private void setTeacherPrompt(int index, CopilotPatchOp.SetTeacherPrompt op) {
      if (focus != null && focus.kind() != CopilotFocus.Kind.TEACHER_PROMPT) {
        reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La operación toca las instrucciones y el foco no");
        return;
      }
      if (op.text().equals(root.path(TEACHER_PROMPT).asText(null))) {
        return;
      }
      root.put(TEACHER_PROMPT, op.text());
      touch(TEACHER_PROMPT);
      markRehearsalsStale();
    }

    private void selectSkill(int index, CopilotPatchOp.SelectSkill op) {
      if (outOfFocus(index)) {
        return;
      }
      ArrayNode skills = arrayOf(SKILLS);
      for (JsonNode skill : skills) {
        if (op.key().equals(skill.path("key").asText(null))) {
          return;
        }
      }
      skills.addObject().put("key", op.key());
      touch(SKILLS);
      markRehearsalsStale();
    }

    private void attachSkillMarkdown(int index, CopilotPatchOp.AttachSkillMarkdown op) {
      if (outOfFocus(index)) {
        return;
      }
      ArrayNode skills = arrayOf(SKILLS);
      for (JsonNode skill : skills) {
        if (op.name().equals(skill.path("name").asText(null)) && !skill.has("key")) {
          if (op.markdown().equals(skill.path("markdown").asText(null))) {
            return;
          }
          ((ObjectNode) skill).put("markdown", op.markdown());
          touch(SKILLS);
          markRehearsalsStale();
          return;
        }
      }
      ObjectNode inline = skills.addObject();
      inline.put("name", op.name());
      inline.put("markdown", op.markdown());
      touch(SKILLS);
      markRehearsalsStale();
    }

    private void requestCases(int index, CopilotPatchOp.RequestCases op) {
      if (outOfFocus(index)) {
        return;
      }
      caseRequests.addAll(op.cases());
    }

    private void setCaseNote(int index, CopilotPatchOp.SetCaseNote op) {
      if (focus != null && !caseFocusIs(op.caseIndex())) {
        reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "La nota es de otro caso que el foco");
        return;
      }
      if (!caseExists(op.caseIndex())) {
        rejectField(index, "case", CopilotPatchViolation.CASE_NOT_FOUND,
            "El índice de caso tiene que estar entre 0 y la cantidad de casos menos 1");
        return;
      }
      if (findDimension(op.key()) == null) {
        reject(index, CopilotPatchViolation.UNKNOWN_DIMENSION, "La dimensión no existe en el borrador");
        return;
      }
      ObjectNode golden = (ObjectNode) cases.get(op.caseIndex());
      ObjectNode scores = objectOf(golden, REFERENCE_SCORES);
      JsonNode previous = scores.get(op.key());
      if (previous != null && previous.isIntegralNumber() && previous.intValue() == op.score()) {
        return;
      }
      scores.put(op.key(), op.score());
      objectOf(golden, SCORE_SOURCE).put(op.key(), TEACHER);
      CaseStatus current = statusOf(op.caseIndex());
      RehearsalState rehearsal = current.rehearsal() == RehearsalState.DONE
          ? RehearsalState.STALE : current.rehearsal();
      caseStatus.put(op.caseIndex(),
          new CaseStatus(op.caseIndex(), ReviewStatus.TO_REVIEW, rehearsal, current.rehearsalScores()));
      touch(GOLDEN_CASES + "[" + op.caseIndex() + "].reference_scores." + op.key());
    }

    private void confirmCaseNotes(int index, CopilotPatchOp.ConfirmCaseNotes op) {
      if (focus != null && !caseFocusIs(op.caseIndex())) {
        reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "El caso no es el del foco");
        return;
      }
      if (!caseExists(op.caseIndex())) {
        rejectField(index, "case", CopilotPatchViolation.CASE_NOT_FOUND,
            "El índice de caso tiene que estar entre 0 y la cantidad de casos menos 1");
        return;
      }
      CaseStatus current = statusOf(op.caseIndex());
      if (current.status() == ReviewStatus.CONFIRMED) {
        return;
      }
      caseStatus.put(op.caseIndex(),
          new CaseStatus(op.caseIndex(), ReviewStatus.CONFIRMED, current.rehearsal(), current.rehearsalScores()));
      touch(GOLDEN_CASES + "[" + op.caseIndex() + "].confirmed");
    }

    private void skipRehearsal(int index, CopilotPatchOp.SkipRehearsal op) {
      if (focus != null && !caseFocusIs(op.caseIndex())) {
        reject(index, CopilotPatchViolation.OUT_OF_FOCUS, "El caso no es el del foco");
        return;
      }
      if (!caseExists(op.caseIndex())) {
        rejectField(index, "case", CopilotPatchViolation.CASE_NOT_FOUND,
            "El índice de caso tiene que estar entre 0 y la cantidad de casos menos 1");
        return;
      }
      CaseStatus current = statusOf(op.caseIndex());
      if (current.rehearsal() == RehearsalState.SKIPPED) {
        return;
      }
      caseStatus.put(op.caseIndex(), new CaseStatus(op.caseIndex(), current.status(),
          RehearsalState.SKIPPED, current.rehearsalScores()));
      touch(GOLDEN_CASES + "[" + op.caseIndex() + "].rehearsal");
    }

    private void approveSummary(int index, CopilotPatchOp.ApproveSummary op) {
      if (outOfFocus(index)) {
        return;
      }
      summaryApproved = true;
      edits.put("summary", new CopilotDraftMeta.Edit("summary", author, turnNo));
    }

    private void setSkillsDecision(int index, CopilotPatchOp.SetSkillsDecision op) {
      if (outOfFocus(index)) {
        return;
      }
      SkillsDecision next = op.useSkills() ? SkillsDecision.USE : SkillsDecision.SKIP;
      if (next == skillsDecision) {
        return;
      }
      skillsDecision = next;
      touch("skills_decision");
      markRehearsalsStale();
    }

    /** Registra la edición de un elemento y anula la aprobación del resumen: cualquier cambio la anula. */
    private void touch(String path) {
      edits.put(path, new CopilotDraftMeta.Edit(path, author, turnNo));
      summaryApproved = false;
    }

    private void markRehearsalsStale() {
      for (int i = 0; i < cases.size(); i++) {
        CaseStatus current = statusOf(i);
        if (current.rehearsal() == RehearsalState.DONE) {
          caseStatus.put(i, new CaseStatus(i, current.status(), RehearsalState.STALE, current.rehearsalScores()));
        }
      }
    }

    private void markAllCasesForReview() {
      for (int i = 0; i < cases.size(); i++) {
        CaseStatus current = statusOf(i);
        caseStatus.put(i, new CaseStatus(i, ReviewStatus.TO_REVIEW, current.rehearsal(), current.rehearsalScores()));
      }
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
        if (key.equals(dimensions.get(i).path("key").asText(null))) {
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
          new ArrayList<>(edits.values()));
      return new Result(root, meta, ops, List.of(), caseRequests);
    }
  }
}
