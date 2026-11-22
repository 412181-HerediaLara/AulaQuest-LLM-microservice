package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotBundleCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.SessionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.TurnSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotCasesPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Vistas del copiloto (SessionView y TurnView del contrato v1). Solo lo que el
 * docente ve: nunca prompts, contexto de
 * materiales ni ids internos de trabajo.
 */
public final class CopilotViews {

  /** Estado de una propuesta que todavía espera al docente. */
  private static final String PENDING = "PENDING";


  // Sesión con su estado. Componentes: id, courseId, challengeId, stage,
  // revision, turnCount, turnLimit, expiresAt, bundleDraft, checklist,
  // caseStatus, edits, skillsDecision, summaryApproved, turns, pendingTurn.
  // Solo en una sesión de desafío (opcionales, ausentes en una de curso):
  // ownRubric (rúbrica propia; false hereda la del curso),
  // courseCalibrationActive (el curso tiene una calibración que heredar) y
  // challengeFrozen (la calibración del desafío está congelada).
  // guideMode (opcional, aditivo): FIRST_TIME o DIRECT; ausente hasta que el
  // docente elige cómo quiere que lo acompañen.
  public record SessionView(
      UUID id,
      @JsonProperty("course_id") UUID courseId,
      @JsonProperty("challenge_id") UUID challengeId,
      String stage,
      long revision,
      @JsonProperty("turn_count") int turnCount,
      @JsonProperty("turn_limit") int turnLimit,
      @JsonProperty("expires_at") String expiresAt,
      @JsonProperty("bundle_draft") JsonNode bundleDraft,
      List<StageChecklistView> checklist,
      @JsonProperty("pending_proposals") List<JsonNode> pendingProposals,
      @JsonProperty("case_status") List<CaseStatusView> caseStatus,
      List<EditView> edits,
      @JsonProperty("skills_decision") String skillsDecision,
      @JsonProperty("summary_approved") boolean summaryApproved,
      List<TurnView> turns,
      @JsonProperty("pending_turn") TurnView pendingTurn,
      @JsonProperty("own_rubric") @JsonInclude(JsonInclude.Include.NON_NULL) Boolean ownRubric,
      @JsonProperty("course_calibration_active") @JsonInclude(JsonInclude.Include.NON_NULL)
      Boolean courseCalibrationActive,
      @JsonProperty("challenge_frozen") @JsonInclude(JsonInclude.Include.NON_NULL) Boolean challengeFrozen,
      @JsonProperty("guide_mode") @JsonInclude(JsonInclude.Include.NON_NULL) String guideMode) {
  }

  /**
   * Resultado de la entrega.
   *
   * @param calibrationDraftId borrador de calibración creado por B3
   */
  public record HandoffView(@JsonProperty("calibration_draft_id") UUID calibrationDraftId) {
  }

  /**
   * Checklist de una etapa.
   *
   * @param stage etapa
   * @param items requisitos
   * @param complete si todos se cumplen
   */
  public record StageChecklistView(String stage, List<ItemView> items, boolean complete) {
  }

  /**
   * Requisito de una etapa.
   *
   * @param code código cerrado del requisito
   * @param done si se cumple
   * @param detail datos del requisito, o nulo
   * @param details detalle por criterio del requisito (decisión 13), o nulo
   */
  public record ItemView(String code, boolean done, Map<String, Object> detail,
      @JsonInclude(JsonInclude.Include.NON_NULL) Object details) {
  }

  // Estado de un caso. Componentes: index, status, rehearsal,
  // rehearsalScores, generation.
  public record CaseStatusView(
      int index,
      String status,
      String rehearsal,
      @JsonProperty("rehearsal_scores") Map<String, Integer> rehearsalScores,
      GenerationView generation,
      @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("team_rehearsal") JsonNode teamRehearsal) {
  }

  /**
   * Cómo se generó un caso: informativo, no cambia la referencia.
   *
   * @param attempts intentos de generación, desde 1
   * @param outsideTolerance si el elegido quedó fuera de la tolerancia del ensayo
   */
  public record GenerationView(int attempts, @JsonProperty("outside_tolerance") boolean outsideTolerance) {
  }

  /**
   * Última edición de un elemento.
   *
   * @param path elemento editado
   * @param by {@code TEACHER} o {@code COPILOT}
   * @param turnNo turno de la edición
   */
  public record EditView(String path, String by, @JsonProperty("turn_no") int turnNo) {
  }

  // Turno de la conversación. Componentes: id, turnNo, author, text, focus,
  // status, phase, progress, errorCode, quickOptions, stageSuggestion, patch,
  // createdAt.
  public record TurnView(
      UUID id,
      @JsonProperty("turn_no") int turnNo,
      String author,
      String text,
      String focus,
      String status,
      String phase,
      JsonNode progress,
      @JsonProperty("error_code") String errorCode,
      @JsonProperty("quick_options") List<String> quickOptions,
      @JsonProperty("stage_suggestion") String stageSuggestion,
      JsonNode patch,
      @JsonProperty("created_at") String createdAt) {
  }

  /**
   * Estado de un turno (operación 5).
   *
   * @param turn turno
   * @param session sesión, solo si el turno terminó; si no, nulo
   */
  public record TurnStatusView(TurnView turn, SessionView session) {
  }



  /**
   * @param snapshot sesión con sus turnos recientes y el turno en curso
   * @return la vista SessionView del contrato
   */
  public static SessionView session(SessionSnapshot snapshot) {
    CopilotSession session = snapshot.session();
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    boolean bundleValid = CopilotBundleCheck.check(session.bundleDraft()).valid();
    List<TurnView> turns = new ArrayList<>();
    snapshot.turns().forEach(turn -> turns.add(turn(turn)));
    return new SessionView(session.id(), session.courseCohortId(), session.challengeId(), session.stage().name(),
        session.revision(), session.turnCount(), CopilotPolicy.MAX_MESSAGE_TURNS_PER_SESSION,
        session.expiresAt().toString(), session.bundleDraft(), checklist(session, meta, bundleValid),
        pendingProposals(session), caseStatus(session, meta), edits(meta), meta.skillsDecision().name(),
        meta.summaryApproved(), turns,
        snapshot.pending() == null ? null : turn(snapshot.pending()), ownRubric(session, snapshot),
        snapshot.challenge() == null ? null : snapshot.challenge().courseCalibrationActive(),
        snapshot.challenge() == null ? null : snapshot.challenge().frozen(),
        meta.guide().chosen() ? meta.guide().mode().name() : null);
  }

  // Solo una sesión de desafío dice si usa rúbrica propia.
  private static Boolean ownRubric(CopilotSession session, SessionSnapshot snapshot) {
    return snapshot.challenge() == null ? null : CopilotDraftJson.metaOf(session.draftMeta()).ownRubric();
  }

  /**
   * @param snapshot turno y, si terminó, la sesión
   * @return la vista TurnStatusView del contrato
   */
  public static TurnStatusView turnStatus(TurnSnapshot snapshot) {
    return new TurnStatusView(turn(snapshot.turn()),
        snapshot.session() == null ? null : session(snapshot.session()));
  }

  /**
   * @param turn turno
   * @return la vista TurnView del contrato
   */
  public static TurnView turn(CopilotTurn turn) {
    return new TurnView(turn.id(), turn.turnNo(), turn.author().name(), turn.text(), turn.focus(),
        turn.status().name(), turn.phase(), turn.progress(), turn.errorCode(), quickOptions(turn.quickOptions()),
        turn.stageSuggestion(), patchOf(turn.patch()), turn.createdAt().toString());
  }

  // Checklist de cada etapa de trabajo, calculado por el servidor.
  private static List<StageChecklistView> checklist(CopilotSession session, CopilotDraftMeta meta,
      boolean bundleValid) {
    return CopilotStageRules.withPending(CopilotStageRules.evaluate(session.bundleDraft(), meta, bundleValid,
        CopilotCasesPolicy.newCasesPolicy(session.draftMeta())), session.draftMeta()).stream()
        .map(stage -> new StageChecklistView(stage.stage().name(), stage.items().stream()
            .map(item -> new ItemView(item.code().name(), item.done(), detailOf(item),
                item.detail().get("details")))
            .toList(), stage.complete()))
        .toList();
  }

  private static List<JsonNode> pendingProposals(CopilotSession session) {
    List<JsonNode> result = new ArrayList<>();
    for (JsonNode node : session.draftMeta().path("pending_proposals")) {
      if (PENDING.equals(node.path("status").asText())) {
        var copy = ((ObjectNode) node).deepCopy();
        copy.remove("status");
        result.add(copy);
      }
    }
    return result;
  }

  // Detalle del requisito; vacío se muestra como nulo.
  private static Map<String, Object> detailOf(StageChecklist.Item item) {
    return item.detail() == null || item.detail().isEmpty() ? null : item.detail();
  }

  // Un estado por caso de golden_cases; sin registro, por revisar y sin ensayo.
  private static List<CaseStatusView> caseStatus(CopilotSession session, CopilotDraftMeta meta) {
    Map<Integer, CopilotDraftMeta.CaseStatus> byIndex = new HashMap<>();
    meta.caseStatus().forEach(status -> byIndex.put(status.index(), status));
    int count = session.bundleDraft().path("golden_cases").size();
    return IntStream.range(0, count).mapToObj(index -> {
      CopilotDraftMeta.CaseStatus status = byIndex.getOrDefault(index, CopilotDraftMeta.CaseStatus.initial(index));
      var generation = status.generation() == null ? null
          : new GenerationView(status.generation().attempts(), status.generation().outsideTolerance());
      return new CaseStatusView(index, status.status().name(), status.rehearsal().name(), status.rehearsalScores(),
          generation, status.teamRehearsal());
    }).toList();
  }

  private static List<EditView> edits(CopilotDraftMeta meta) {
    List<EditView> out = new ArrayList<>();
    meta.edits().forEach(edit -> out.add(new EditView(edit.path(), edit.by().name(), edit.turnNo())));
    return out;
  }

  private static List<String> quickOptions(JsonNode options) {
    List<String> out = new ArrayList<>();
    if (options != null && options.isArray()) {
      options.forEach(option -> out.add(option.asText()));
    }
    return out;
  }

  private static JsonNode patchOf(JsonNode patch) {
    return patch == null ? JsonNodeFactory.instance.arrayNode() : patch;
  }
}
