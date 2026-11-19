package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.Edit;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Conversión entre el JSON de {@code draft_meta} y {@link CopilotDraftMeta}, y
 * entre las operaciones del parche y su forma JSON.
 */
public final class CopilotDraftJson {

  /** Clave de los pedidos de casos pendientes dentro de {@code draft_meta}. */
  public static final String PENDING_CASE_REQUESTS = "pending_case_requests";

  /** Propuestas del modelo que esperan al docente, en {@code draft_meta}. */
  public static final String PENDING_PROPOSALS = "pending_proposals";

  /** Fábrica de nodos JSON. */
  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  /** Clave JSON de un elemento que se identifica por clave. */
  private static final String KEY = "key";

  private CopilotDraftJson() {
  }

  /**
   * @param node {@code draft_meta} guardado; puede ser nulo o vacío
   * @return los metadatos del borrador, con valores por defecto para lo que
   *     falte
   */
  public static CopilotDraftMeta metaOf(JsonNode node) {
    if (node == null || !node.isObject()) {
      return CopilotDraftMeta.empty();
    }
    List<CaseStatus> cases = new ArrayList<>();
    for (JsonNode item : arrayOf(node, "case_status")) {
      cases.add(caseStatusOf(item));
    }
    List<Edit> edits = new ArrayList<>();
    for (JsonNode item : arrayOf(node, "edits")) {
      edits.add(new Edit(item.path("path").asText(), CopilotPatchAuthor.valueOf(item.path("by").asText("TEACHER")),
          item.path("turn_no").asInt()));
    }
    return new CopilotDraftMeta(cases, skillsDecisionOf(node.path("skills_decision").asText(null)),
        node.path("summary_approved").asBoolean(false), node.path("own_rubric").asBoolean(false), edits);
  }

  /**
   * @param meta metadatos nuevos del dominio
   * @param previous {@code draft_meta} anterior, del que se conservan los
   *     pedidos pendientes; puede ser nulo
   * @param newCaseRequests pedidos de casos de este turno, que se suman a los
   *     pendientes
   * @return {@code draft_meta} nuevo
   */
  public static ObjectNode toJson(CopilotDraftMeta meta, JsonNode previous, List<Map<String, Integer>> newCaseRequests) {
    ObjectNode out = JSON.objectNode();
    ArrayNode cases = out.putArray("case_status");
    for (CaseStatus status : meta.caseStatus()) {
      ObjectNode item = cases.addObject();
      item.put("index", status.index());
      item.put("status", status.status().name());
      item.put("rehearsal", status.rehearsal().name());
      if (status.rehearsalScores() == null) {
        item.putNull("rehearsal_scores");
      } else {
        ObjectNode scores = item.putObject("rehearsal_scores");
        for (Map.Entry<String, Integer> score : sortedEntries(status.rehearsalScores())) {
          scores.put(score.getKey(), score.getValue());
        }
      }
      if (status.generation() != null) {
        item.putObject("generation").put("attempts", status.generation().attempts())
            .put("outside_tolerance", status.generation().outsideTolerance());
      }
    }
    out.put("skills_decision", meta.skillsDecision().name());
    out.put("summary_approved", meta.summaryApproved());
    out.put("own_rubric", meta.ownRubric());
    ArrayNode edits = out.putArray("edits");
    for (Edit edit : meta.edits()) {
      edits.addObject().put("path", edit.path()).put("by", edit.by().name()).put("turn_no", edit.turnNo());
    }
    ArrayNode pending = out.putArray(PENDING_CASE_REQUESTS);
    for (JsonNode old : arrayOf(previous, PENDING_CASE_REQUESTS)) {
      pending.add(old);
    }
    for (Map<String, Integer> targets : newCaseRequests) {
      ObjectNode request = pending.addObject();
      ObjectNode map = request.putObject("targets");
      for (Map.Entry<String, Integer> target : sortedEntries(targets)) {
        map.put(target.getKey(), target.getValue());
      }
    }
    ArrayNode proposals = out.putArray(PENDING_PROPOSALS);
    for (JsonNode proposal : arrayOf(previous, PENDING_PROPOSALS)) {
      proposals.add(proposal.deepCopy());
    }
    return out;
  }

  /**
   * @param ops operaciones aplicadas, en el orden recibido
   * @return la forma JSON de cada operación, con los nombres del contrato v1
   */
  public static ArrayNode opsToJson(List<CopilotPatchOp> ops) {
    ArrayNode out = JSON.arrayNode();
    for (CopilotPatchOp op : ops) {
      out.add(opToJson(op));
    }
    return out;
  }

  /**
   * @param node {@code draft_meta} guardado
   * @return los pedidos de casos que quedan pendientes para la generación de
   *     casos (KB3), vacío si no hay
   */
  public static List<JsonNode> pendingCaseRequestsOf(JsonNode node) {
    List<JsonNode> out = new ArrayList<>();
    arrayOf(node, PENDING_CASE_REQUESTS).forEach(out::add);
    return out;
  }

  // Escribe los niveles del parche; la nota de referencia la pone el código.
  private static void putLevels(ObjectNode node, CopilotPatchOp.SetLevels o) {
    for (CopilotLevel level : CopilotLevel.values()) {
      CopilotPatchOp.LevelText text = o.of(level);
      if (text != null) {
        node.putObject(level.jsonKey()).put("behavior", text.behavior()).put("example", text.example());
      }
    }
  }

  // Entradas de un mapa ordenadas por clave, para escribir siempre igual.
  private static List<Map.Entry<String, Integer>> sortedEntries(Map<String, Integer> values) {
    return new TreeMap<>(values).entrySet().stream().toList();
  }

  private static ObjectNode opToJson(CopilotPatchOp op) {
    ObjectNode node = JSON.objectNode();
    switch (op) {
      case CopilotPatchOp.SetScope o -> {
        node.put("op", "set_scope");
        node.put("kind", o.kind().name());
        if (o.challengeId() == null) {
          node.putNull("challenge_id");
        } else {
          node.put("challenge_id", o.challengeId().toString());
        }
        node.put("own_rubric", o.ownRubric());
      }
      case CopilotPatchOp.UpsertDimension o -> {
        node.put("op", "upsert_dimension");
        node.put(KEY, o.key());
        putIfPresent(node, "name", o.name());
        if (o.weight() != null) {
          node.put("weight", o.weight());
        }
        putIfPresent(node, "description", o.description());
      }
      case CopilotPatchOp.SetLevels o -> {
        node.put("op", "set_levels");
        node.put(KEY, o.key());
        putLevels(node, o);
      }
      case CopilotPatchOp.RemoveDimension o -> {
        node.put("op", "remove_dimension");
        node.put(KEY, o.key());
      }
      case CopilotPatchOp.SetTeacherPrompt o -> {
        node.put("op", "set_teacher_prompt");
        node.put("text", o.text());
      }
      case CopilotPatchOp.SelectSkill o -> {
        node.put("op", "select_skill");
        node.put(KEY, o.key());
      }
      case CopilotPatchOp.AttachSkillMarkdown o -> {
        node.put("op", "attach_skill_markdown");
        node.put("name", o.name());
        node.put("markdown", o.markdown());
      }
      case CopilotPatchOp.RemoveSkill o -> {
        node.put("op", "remove_skill");
        putIfPresent(node, KEY, o.key());
        putIfPresent(node, "name", o.name());
      }
      case CopilotPatchOp.RequestCases o -> {
        node.put("op", "request_cases");
        ArrayNode cases = node.putArray("cases");
        for (CopilotPatchOp.CaseRequest request : o.cases()) {
          ObjectNode target = cases.addObject();
          ObjectNode targets = target.putObject("targets");
          for (Map.Entry<String, Integer> entry : sortedEntries(request.targets())) {
            targets.put(entry.getKey(), entry.getValue());
          }
        }
      }
      case CopilotPatchOp.SetCaseNote o -> {
        node.put("op", "set_case_note");
        node.put("case", o.caseIndex());
        node.put(KEY, o.key());
        node.put("score", o.score());
      }
      case CopilotPatchOp.ConfirmCaseNotes o -> {
        node.put("op", "confirm_case_notes");
        node.put("case", o.caseIndex());
      }
      case CopilotPatchOp.SkipRehearsal o -> {
        node.put("op", "skip_rehearsal");
        node.put("case", o.caseIndex());
      }
      case CopilotPatchOp.ApproveSummary o -> node.put("op", "approve_summary");
      case CopilotPatchOp.SetSkillsDecision o -> {
        node.put("op", "set_skills_decision");
        if (o.decision() == SkillsDecision.INHERIT) {
          node.put("inherit", true);
        } else {
          node.put("use_skills", o.useSkills());
        }
      }
    }
    return node;
  }

  private static void putIfPresent(ObjectNode node, String field, String value) {
    if (value != null) {
      node.put(field, value);
    }
  }

  private static CaseStatus caseStatusOf(JsonNode item) {
    Map<String, Integer> scores = null;
    JsonNode raw = item.get("rehearsal_scores");
    if (raw != null && raw.isObject()) {
      scores = new TreeMap<>();
      Iterator<Map.Entry<String, JsonNode>> fields = raw.fields();
      while (fields.hasNext()) {
        Map.Entry<String, JsonNode> field = fields.next();
        scores.put(field.getKey(), field.getValue().asInt());
      }
    }
    JsonNode generation = item.get("generation");
    var generated = generation != null && generation.isObject() && generation.path("attempts").asInt() >= 1
        ? new ProposedGoldenCase.Generation(generation.path("attempts").asInt(),
            generation.path("outside_tolerance").asBoolean(false))
        : null;
    return new CaseStatus(item.path("index").asInt(),
        ReviewStatus.valueOf(item.path("status").asText(ReviewStatus.TO_REVIEW.name())),
        RehearsalState.valueOf(item.path("rehearsal").asText(RehearsalState.NONE.name())), scores, generated);
  }

  private static SkillsDecision skillsDecisionOf(String value) {
    return value == null ? SkillsDecision.PENDING : SkillsDecision.valueOf(value);
  }

  private static JsonNode arrayOf(JsonNode node, String field) {
    if (node == null || !node.isObject()) {
      return JSON.arrayNode();
    }
    JsonNode value = node.get(field);
    return value != null && value.isArray() ? value : JSON.arrayNode();
  }
}
