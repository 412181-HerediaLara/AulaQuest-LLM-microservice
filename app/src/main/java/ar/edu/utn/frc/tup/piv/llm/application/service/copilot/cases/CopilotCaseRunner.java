package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCaseDrafter;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotBundleCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Corre los turnos {@code GENERATE_CASES} y {@code REHEARSE} de la cola {@code COPILOT_TURN} (diseño K1 §6, contrato
 * operaciones 8 y 9). Lo llama {@link ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask}.
 *
 * <p><b>Generación:</b> por cada objetivo escribe la conversación con el modelo de la función CALIBRATION_COPILOT
 * (el prompt de C1, {@link GoldenCaseDrafter}) y arma el caso del bundle v2 con {@code score_source} TARGET. Lo
 * agrega al borrador como {@code TO_REVIEW} y sin ensayo. Si un caso falla, los anteriores se guardan igual.
 *
 * <p><b>Ensayo:</b> puntúa cada caso con {@link ProposedCaseScorer#scoreDraft}, que usa el modelo de calibración del
 * curso. El resultado va solo a {@code case_status[i].rehearsal_scores} y el estado pasa a {@code DONE}; el bundle,
 * y con él {@code reference_scores}, no se toca.
 *
 * <p>Atribución del consumo: la generación pasa por el gateway y se atribuye a CALIBRATION_COPILOT (el trabajo
 * declara ese dominio). El ensayo no pasa por el gateway: {@code ProposedCaseScorer} registra el uso en el modelo de
 * calibración del curso, con la operación {@code EVALUATION}, como ya lo hace la calibración.
 *
 * <p>Los casos y las notas se aplican con la revisión que se leyó al empezar. Si la revisión cambió, se vuelve a
 * aplicar una vez sobre la vigente, siempre que los casos y las dimensiones sigan iguales; si no, el turno falla con
 * {@code COPILOT_REVISION_CONFLICT}. Un fallo no revierte lo ya aplicado de forma parcial, y el turno lo informa en
 * {@code progress}.
 */
public class CopilotCaseRunner {

  /** Fase: se escribe un caso. */
  static final String PHASE_GENERATING = "GENERATING_CASE";
  /** Fase: se puntúa un caso. */
  static final String PHASE_REHEARSING = "REHEARSING_CASE";
  /** Prefijo de la ruta de un caso en {@code focus}. */
  static final String FOCUS_PREFIX = "golden_cases[";
  /** Código del contrato: el borrador cambió y no se pudo reaplicar. */
  static final String REVISION_CONFLICT = CopilotTurnTask.REVISION_CONFLICT;

  /** Registro sin prompts ni texto del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotCaseRunner.class);

  /** Modelo de la función CALIBRATION_COPILOT. */
  private final EvaluatorAuthoringModelPort model;
  /** Ensayo con el modelo de calibración del curso. */
  private final ProposedCaseScorer scorer;
  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Reloj del sistema. */
  private final Clock clock;

  /**
   * Resultado de un turno de casos.
   *
   * @param succeeded {@code true} si terminó completo
   * @param errorCode código del contrato si falló, o {@code null}
   */
  public record Outcome(boolean succeeded, String errorCode) {

    /** @return resultado exitoso */
    static Outcome ok() {
      return new Outcome(true, null);
    }

    /** @param code código del contrato
     * @return resultado fallido */
    static Outcome failed(String code) {
      return new Outcome(false, code);
    }
  }

  /**
   * @param modelParam modelo de la función CALIBRATION_COPILOT
   * @param scorerParam ensayo con el modelo de calibración del curso
   * @param storeParam sesiones y turnos
   * @param mapperParam serializador JSON
   * @param clockParam reloj del sistema
   */
  public CopilotCaseRunner(EvaluatorAuthoringModelPort modelParam, ProposedCaseScorer scorerParam,
      CopilotSessionStore storeParam, ObjectMapper mapperParam, Clock clockParam) {
    this.model = modelParam;
    this.scorer = scorerParam;
    this.store = storeParam;
    this.mapper = mapperParam;
    this.clock = clockParam;
  }

  /**
   * Corre el turno según su tipo.
   *
   * @param session sesión tal como la leyó el trabajo
   * @param turn turno {@code GENERATE_CASES} o {@code REHEARSE} en curso
   * @return el resultado; el turno ya quedó SUCCEEDED si el resultado es exitoso
   */
  public Outcome run(CopilotSession session, CopilotTurn turn) {
    return switch (turn.kind()) {
      case GENERATE_CASES -> generate(session, turn);
      case REHEARSE -> rehearse(session, turn);
      default -> throw new IllegalArgumentException("El turno no es de casos: " + turn.kind());
    };
  }

  // Un caso por objetivo, en orden. Los que se terminen antes de un fallo se guardan.
  private Outcome generate(CopilotSession session, CopilotTurn turn) {
    List<Map<String, Integer>> requested = CopilotCaseService.targetsOf(turn.patch());
    JsonNode bundle = session.bundleDraft();
    List<String> keys = CopilotCaseService.keysOf(bundle);
    String data = GoldenCaseDrafter.data(statementOf(session), teacherPromptOf(bundle), rubricJson(bundle), keys);
    List<JsonNode> produced = new ArrayList<>();
    String failure = null;
    for (int i = 0; i < requested.size() && failure == null; i++) {
      markRunning(turn, PHASE_GENERATING, i + 1, requested.size());
      try {
        produced.add(caseFor(session, produced, requested.get(i), keys, data));
      } catch (RuntimeException e) {
        failure = codeOf(e);
        LOG.warn("Turno {} de casos: falló el caso {} de {} ({})", turn.id(), i + 1, requested.size(),
            e.getClass().getSimpleName());
      }
    }
    if (produced.isEmpty() && failure != null) {
      return Outcome.failed(failure);
    }
    if (!applyGenerated(session, turn, produced, failure == null, false)) {
      return Outcome.failed(REVISION_CONFLICT);
    }
    if (failure != null) {
      markRunning(turn, PHASE_GENERATING, produced.size(), requested.size());
      return Outcome.failed(failure);
    }
    LOG.info("Turno {} de casos: {} casos generados", turn.id(), produced.size());
    return Outcome.ok();
  }

  // Escribe el caso, lo lee y comprueba que el borrador con ese caso siga siendo válido.
  private JsonNode caseFor(CopilotSession session, List<JsonNode> produced, Map<String, Integer> target,
      List<String> keys, String data) {
    ProposedGoldenCase drafted = GoldenCaseDrafter.draft(mapper, model, data, target).drafted();
    ProposedGoldenCase checked = drafted.requireKeys(keys);
    JsonNode golden = goldenJson(checked, statementOf(session));
    List<JsonNode> candidate = new ArrayList<>(produced);
    candidate.add(golden);
    if (!contentIsValid(withCases(session.bundleDraft(), candidate))) {
      throw new InvalidAuthoringOutputException("El caso no pasa el validador del borrador");
    }
    return golden;
  }

  // Aplica los casos nuevos: borrador, estado de cada caso (TO_REVIEW, sin ensayo) y la revisión. No suma
  // turn_count. Si la revisión cambió, reaplica una vez sobre la vigente si el borrador sigue igual.
  private boolean applyGenerated(CopilotSession session, CopilotTurn turn, List<JsonNode> produced, boolean complete,
      boolean retry) {
    JsonNode bundle = session.bundleDraft();
    int first = CopilotCaseService.goldenCasesOf(bundle).size();
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    List<CaseStatus> statuses = alignedTo(meta.caseStatus(), first);
    for (int k = 0; k < produced.size(); k++) {
      statuses.add(CaseStatus.initial(first + k));
    }
    ObjectNode metaJson = CopilotDraftJson.toJson(new CopilotDraftMeta(statuses, meta.skillsDecision(),
        meta.summaryApproved(), meta.ownRubric(), meta.edits()), session.draftMeta(), List.of());
    var outcome = store.applyTurnResult(new ApplyTurnResult(session.organizationId(), session.courseCohortId(),
        session.id(), session.revision(), complete ? turn.id() : null, null, withCases(bundle, produced), metaJson,
        null, clock.instant()));
    if (outcome instanceof ApplyOutcome.Applied) {
      return true;
    }
    if (outcome instanceof ApplyOutcome.RevisionConflict && !retry) {
      Optional<CopilotSession> latest = store.find(session.organizationId(), session.courseCohortId(), session.id());
      if (latest.isPresent() && sameDraft(bundle, latest.get().bundleDraft())) {
        return applyGenerated(latest.get(), turn, produced, complete, true);
      }
    }
    return false;
  }

  // Puntúa los casos pedidos (o el indicado) y guarda solo las notas del ensayo.
  private Outcome rehearse(CopilotSession session, CopilotTurn turn) {
    JsonNode bundle = session.bundleDraft();
    JsonNode golden = CopilotCaseService.goldenCasesOf(bundle);
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    List<Integer> indexes = indexesOf(turn.focus(), golden.size(), meta);
    List<ProposedCaseScorer.DraftDimension> dimensions = CopilotCaseService.draftDimensionsOf(bundle);
    String statement = statementOf(session);
    String teacherPrompt = teacherPromptOf(bundle);
    Map<Integer, Map<String, Integer>> results = new LinkedHashMap<>();
    String failure = null;
    for (int k = 0; k < indexes.size() && failure == null; k++) {
      int index = indexes.get(k);
      markRunning(turn, PHASE_REHEARSING, k + 1, indexes.size());
      try {
        results.put(index, scorer.scoreDraft(dimensions, statement, transcriptOf(golden.get(index)), teacherPrompt));
      } catch (RuntimeException e) {
        failure = codeOf(e);
        LOG.warn("Turno {} de ensayo: falló el caso {} ({})", turn.id(), index, e.getClass().getSimpleName());
      }
    }
    if (results.isEmpty() && failure != null) {
      return Outcome.failed(failure);
    }
    if (!applyRehearsal(session, turn, results, failure == null, false)) {
      return Outcome.failed(REVISION_CONFLICT);
    }
    if (failure != null) {
      markRunning(turn, PHASE_REHEARSING, results.size(), indexes.size());
      return Outcome.failed(failure);
    }
    return Outcome.ok();
  }

  // Escribe las notas del ensayo solo en el estado de cada caso. El bundle no cambia.
  private boolean applyRehearsal(CopilotSession session, CopilotTurn turn, Map<Integer, Map<String, Integer>> results,
      boolean complete, boolean retry) {
    JsonNode bundle = session.bundleDraft();
    int count = CopilotCaseService.goldenCasesOf(bundle).size();
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    List<CaseStatus> statuses = alignedTo(meta.caseStatus(), count);
    results.forEach((index, scores) -> {
      CaseStatus old = statuses.get(index);
      statuses.set(index, new CaseStatus(index, old.status(), RehearsalState.DONE, scores));
    });
    ObjectNode metaJson = CopilotDraftJson.toJson(new CopilotDraftMeta(statuses, meta.skillsDecision(),
        meta.summaryApproved(), meta.ownRubric(), meta.edits()), session.draftMeta(), List.of());
    var outcome = store.applyTurnResult(new ApplyTurnResult(session.organizationId(), session.courseCohortId(),
        session.id(), session.revision(), complete ? turn.id() : null, null, null, metaJson, null, clock.instant()));
    if (outcome instanceof ApplyOutcome.Applied) {
      return true;
    }
    if (outcome instanceof ApplyOutcome.RevisionConflict && !retry) {
      Optional<CopilotSession> latest = store.find(session.organizationId(), session.courseCohortId(), session.id());
      if (latest.isPresent() && goldenCasesOf(bundle).equals(goldenCasesOf(latest.get().bundleDraft()))) {
        return applyRehearsal(latest.get(), turn, results, complete, true);
      }
    }
    return false;
  }

  // Casos a ensayar: el pedido, o todos menos los que el docente salteó.
  private List<Integer> indexesOf(String focus, int count, CopilotDraftMeta meta) {
    List<Integer> out = new ArrayList<>();
    Integer only = indexOf(focus);
    for (int i = 0; i < count; i++) {
      if (only != null) {
        if (only == i) {
          out.add(i);
        }
      } else if (rehearsalOf(meta, i) != RehearsalState.SKIPPED) {
        out.add(i);
      }
    }
    return out;
  }

  private static Integer indexOf(String focus) {
    if (focus == null || !focus.startsWith(FOCUS_PREFIX) || !focus.endsWith("]")) {
      return null;
    }
    try {
      return Integer.valueOf(focus.substring(FOCUS_PREFIX.length(), focus.length() - 1));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static RehearsalState rehearsalOf(CopilotDraftMeta meta, int index) {
    return index < meta.caseStatus().size() ? meta.caseStatus().get(index).rehearsal() : RehearsalState.NONE;
  }

  // La lista de estados alineada con los casos: la existente hasta count, y NONE/TO_REVIEW para lo que falte.
  private static List<CaseStatus> alignedTo(List<CaseStatus> existing, int count) {
    List<CaseStatus> out = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      out.add(i < existing.size() && existing.get(i).index() == i ? existing.get(i) : CaseStatus.initial(i));
    }
    return out;
  }

  // Caso del bundle v2, con la referencia = objetivo y procedencia TARGET. Sin soluciones ni notas del modelo.
  private JsonNode goldenJson(ProposedGoldenCase golden, String challengeStatement) {
    ObjectNode out = mapper.createObjectNode();
    out.put("level_hint", golden.targetLevel());
    ArrayNode transcript = out.putArray("transcript");
    for (ProposedGoldenCase.Turn turn : golden.transcript()) {
      transcript.addObject().put("role", turn.role()).put("content", turn.content());
    }
    ObjectNode scores = out.putObject("reference_scores");
    new TreeMap<>(golden.referenceScores()).forEach(scores::put);
    ObjectNode justifications = out.putObject("score_justifications");
    new TreeMap<>(golden.scoreJustifications()).forEach(justifications::put);
    ObjectNode source = out.putObject("score_source");
    for (String key : golden.referenceScores().keySet()) {
      source.put(key, ProposedGoldenCase.TARGET_SOURCE);
    }
    if (challengeStatement != null) {
      out.put("challenge_context", challengeStatement);
    }
    return out;
  }

  // El validador del bundle v2 completo exige al menos 3 casos; un borrador en armado tiene menos. Ese error de
  // cantidad no cuenta aquí (la cantidad la valida el servicio); sí cuenta cualquier error del contenido de un caso.
  private static boolean contentIsValid(JsonNode candidate) {
    return CopilotBundleCheck.check(candidate).errors().stream()
        .allMatch(error -> "/golden_cases".equals(error.path()));
  }

  // Copia del borrador con los casos agregados al final de golden_cases.
  private JsonNode withCases(JsonNode bundle, List<JsonNode> cases) {
    ObjectNode out = (ObjectNode) bundle.deepCopy();
    ArrayNode target = out.withArray("golden_cases");
    cases.forEach(target::add);
    return out;
  }

  private JsonNode goldenCasesOf(JsonNode bundle) {
    return CopilotCaseService.goldenCasesOf(bundle);
  }

  private static boolean sameDraft(JsonNode before, JsonNode after) {
    return CopilotCaseService.keysOf(before).equals(CopilotCaseService.keysOf(after))
        && CopilotCaseService.goldenCasesOf(before).size() == CopilotCaseService.goldenCasesOf(after).size();
  }

  private static List<ProposedGoldenCase.Turn> transcriptOf(JsonNode golden) {
    List<ProposedGoldenCase.Turn> turns = new ArrayList<>();
    for (JsonNode turn : golden.path("transcript")) {
      turns.add(new ProposedGoldenCase.Turn(turn.path("role").asText(), turn.path("content").asText()));
    }
    return turns;
  }

  private String rubricJson(JsonNode bundle) {
    ArrayNode out = mapper.createArrayNode();
    for (JsonNode dimension : bundle.path("dimensions")) {
      ObjectNode item = out.addObject();
      item.put("key", dimension.path("key").asText());
      item.put("name", dimension.path("name").asText());
      item.put("weight", dimension.path("weight").asDouble());
      item.put("description", dimension.path("description").asText());
    }
    return out.toString();
  }

  // El enunciado solo es de un desafío; un curso sin desafío no tiene enunciado.
  private static String statementOf(CopilotSession session) {
    return session.challengeId() == null ? null : session.bundleDraft().path("context").path("statement").asText(null);
  }

  private static String teacherPromptOf(JsonNode bundle) {
    return bundle.path("teacher_prompt").asText(null);
  }

  private void markRunning(CopilotTurn turn, String phase, int current, int total) {
    ObjectNode progress = mapper.createObjectNode().put("current", current).put("total", total);
    store.markRunning(turn.id(), phase, progress);
  }

  // Mismos códigos que el turno de chat: presupuesto, curso sin IA, respuesta inválida o proveedor.
  static String codeOf(RuntimeException e) {
    if (e instanceof BudgetExceededException
        || e instanceof ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException) {
      return CopilotTurnTask.QUOTA_EXCEEDED;
    }
    if (e instanceof CourseAiDisabledException) {
      return CopilotTurnTask.AI_DISABLED;
    }
    if (e instanceof InvalidAuthoringOutputException || e instanceof InvalidModelResponseException) {
      return CopilotTurnTask.INVALID_RESPONSE;
    }
    return CopilotTurnTask.PROVIDER_UNAVAILABLE;
  }
}
