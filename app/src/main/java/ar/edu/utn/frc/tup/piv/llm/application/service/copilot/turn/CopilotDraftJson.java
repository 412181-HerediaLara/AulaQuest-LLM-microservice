package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.Edit;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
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

  /** Modo de acompañamiento en {@code draft_meta}; ausente hasta elegir. */
  public static final String GUIDE_MODE = "guide_mode";

  /** Idioma de las explicaciones del modo de acompañamiento, en {@code draft_meta}. */
  public static final String GUIDE_LANG = "guide_lang";

  /** Propuestas del modelo que esperan al docente, en {@code draft_meta}. */
  public static final String PENDING_PROPOSALS = "pending_proposals";

  /**
   * Casos que ya guardó cada turno de generación sin terminar, por id de turno,
   * en {@code draft_meta}: el reintento sigue desde ahí y no los repite.
   */
  public static final String GENERATED_BY_TURN = "generated_by_turn";

  /** Fábrica de nodos JSON. */
  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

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
        node.path("summary_approved").asBoolean(false), node.path("own_rubric").asBoolean(false), edits,
        guideOf(node.path(GUIDE_MODE).asText(null), node.path(GUIDE_LANG).asText(null)));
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
    ObjectNode out = CopilotCasesPolicy.keepCasesPolicy(JSON.objectNode(), previous);
    if (previous != null && previous.path(GENERATED_BY_TURN).isObject()) {
      out.set(GENERATED_BY_TURN, previous.get(GENERATED_BY_TURN).deepCopy());
    }
    putCases(out.putArray("case_status"), meta.caseStatus());
    out.put("skills_decision", meta.skillsDecision().name());
    out.put("summary_approved", meta.summaryApproved());
    out.put("own_rubric", meta.ownRubric());
    if (meta.guide().chosen()) {
      out.put(GUIDE_MODE, meta.guide().mode().name());
      out.put(GUIDE_LANG, meta.guide().lang());
    }
    ArrayNode edits = out.putArray("edits");
    for (Edit edit : meta.edits()) {
      edits.addObject().put("path", edit.path()).put("by", edit.by().name()).put("turn_no", edit.turnNo());
    }
    putCaseRequests(out, previous, newCaseRequests);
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
    return CopilotPatchOpJson.toJson(ops);
  }

  // Un estado por caso: revisión, ensayo, detalle del equipo y generación.
  private static void putCases(ArrayNode cases, List<CaseStatus> statuses) {
    for (CaseStatus status : statuses) {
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
      if (status.teamRehearsal() != null) {
        item.set("team_rehearsal", status.teamRehearsal());
      }
      if (status.generation() != null) {
        item.putObject("generation").put("attempts", status.generation().attempts())
            .put("outside_tolerance", status.generation().outsideTolerance());
      }
    }
  }

  // Los pedidos de casos pendientes anteriores, más los de este turno.
  private static void putCaseRequests(ObjectNode out, JsonNode previous, List<Map<String, Integer>> newCaseRequests) {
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

  // Entradas de un mapa ordenadas por clave, para escribir siempre igual.
  static List<Map.Entry<String, Integer>> sortedEntries(Map<String, Integer> values) {
    return new TreeMap<>(values).entrySet().stream().toList();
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
        RehearsalState.valueOf(item.path("rehearsal").asText(RehearsalState.NONE.name())), scores, generated,
        item.hasNonNull("team_rehearsal") ? item.get("team_rehearsal") : null);
  }

  private static SkillsDecision skillsDecisionOf(String value) {
    return value == null ? SkillsDecision.PENDING : SkillsDecision.valueOf(value);
  }

  private static CopilotDraftMeta.Guide guideOf(String mode, String lang) {
    if (mode == null) {
      return CopilotDraftMeta.Guide.UNSET;
    }
    return new CopilotDraftMeta.Guide(CopilotDraftMeta.GuideMode.valueOf(mode), lang);
  }

  private static JsonNode arrayOf(JsonNode node, String field) {
    if (node == null || !node.isObject()) {
      return JSON.arrayNode();
    }
    JsonNode value = node.get(field);
    return value != null && value.isArray() ? value : JSON.arrayNode();
  }
}
