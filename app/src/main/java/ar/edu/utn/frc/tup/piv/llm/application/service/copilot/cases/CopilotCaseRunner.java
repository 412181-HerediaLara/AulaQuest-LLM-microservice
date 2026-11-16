package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCaseDrafter;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Corre los turnos de casos ({@code GENERATE_CASES} y {@code REHEARSE}).
 * <p>Diseño: docs/03-capacidades-de-ia/10-copiloto-authoring-operacion.md.
 */
public class CopilotCaseRunner {

  /** Fase: se escribe un caso. */
  static final String PHASE_GENERATING = "GENERATING_CASE";
  /** Fase: se puntúa un caso. */
  static final String PHASE_REHEARSING = "REHEARSING_CASE";
  /**
   * Código: el borrador no tiene sus tres niveles completos en alguna
   * dimensión; el ensayo no arranca.
   */
  static final String VALIDATION = "COPILOT_VALIDATION";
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
  /** Armado de la rúbrica del generador y del caso del bundle. */
  private final CopilotCaseDraftBuilder drafts;
  /** Guarda el resultado en la sesión. */
  private final CopilotCaseApplier applier;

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
    this.drafts = new CopilotCaseDraftBuilder(mapperParam);
    this.applier = new CopilotCaseApplier(storeParam, clockParam);
  }

  /**
   * Corre el turno según su tipo.
   * @param session sesión tal como la leyó el trabajo
   * @param turn turno {@code GENERATE_CASES} o {@code REHEARSE} en curso
   * @return el resultado; el turno ya quedó SUCCEEDED si el resultado es
   *     exitoso
   */
  public Outcome run(CopilotSession session, CopilotTurn turn) {
    return switch (turn.kind()) {
      case GENERATE_CASES -> generate(session, turn);
      case REHEARSE -> rehearse(session, turn);
      default -> throw new IllegalArgumentException("El turno no es de casos: " + turn.kind());
    };
  }

  // Un caso por objetivo, en orden. Los que se terminen antes de un fallo se
  // guardan.
  private Outcome generate(CopilotSession session, CopilotTurn turn) {
    List<Map<String, Integer>> requested = CopilotCaseRequestPatch.targetsOf(turn.patch());
    JsonNode bundle = session.bundleDraft();
    List<String> keys = CopilotBundleView.keysOf(bundle);
    String data = GoldenCaseDrafter.data(CopilotBundleView.statementOf(session),
        CopilotBundleView.teacherPromptOf(bundle), drafts.rubricJson(bundle), keys);
    List<JsonNode> produced = new ArrayList<>();
    String failure = null;
    for (int i = 0; i < requested.size() && failure == null; i++) {
      markRunning(turn, PHASE_GENERATING, i + 1, requested.size());
      try {
        produced.add(caseFor(session, produced, requested.get(i), keys, data));
      } catch (RuntimeException e) {
        failure = CopilotCaseFailure.codeOf(e);
        LOG.warn("Turno {} de casos: falló el caso {} de {} ({})", turn.id(), i + 1, requested.size(),
            e.getClass().getSimpleName());
      }
    }
    if (produced.isEmpty() && failure != null) {
      return Outcome.failed(failure);
    }
    if (!applier.applyGenerated(session, turn, produced, failure == null, false)) {
      return Outcome.failed(REVISION_CONFLICT);
    }
    if (failure != null) {
      markRunning(turn, PHASE_GENERATING, produced.size(), requested.size());
      return Outcome.failed(failure);
    }
    LOG.info("Turno {} de casos: {} casos generados", turn.id(), produced.size());
    return Outcome.ok();
  }

  // Escribe el caso, lo lee y comprueba que el borrador con ese caso siga
  // siendo válido.
  private JsonNode caseFor(CopilotSession session, List<JsonNode> produced, Map<String, Integer> target,
      List<String> keys, String data) {
    ProposedGoldenCase drafted = GoldenCaseDrafter.draft(mapper, model, data, target).drafted();
    ProposedGoldenCase checked = drafted.requireKeys(keys);
    JsonNode golden = drafts.goldenJson(checked, CopilotBundleView.statementOf(session));
    List<JsonNode> candidate = new ArrayList<>(produced);
    candidate.add(golden);
    if (!CopilotBundleView.contentIsValid(CopilotBundleView.withCases(session.bundleDraft(), candidate))) {
      throw new InvalidAuthoringOutputException("El caso no pasa el validador del borrador");
    }
    return golden;
  }

  // Puntúa los casos pedidos (o el indicado) y guarda solo las notas del
  // ensayo.
  private Outcome rehearse(CopilotSession session, CopilotTurn turn) {
    JsonNode bundle = session.bundleDraft();
    // REHEARSAL exige CRITERIA completa, así que esto no debería pasar; la
    // guarda evita puntuar con anclas incompletas.
    if (!CopilotRehearsalDimensions.levelsComplete(bundle)) {
      return Outcome.failed(VALIDATION);
    }
    List<RubricDimensionSpec> dimensions;
    try {
      dimensions = CopilotRehearsalDimensions.specsOf(bundle);
    } catch (IllegalArgumentException invalid) {
      return Outcome.failed(VALIDATION);
    }
    JsonNode golden = CopilotBundleView.goldenCasesOf(bundle);
    CopilotDraftMeta meta = CopilotDraftJson.metaOf(session.draftMeta());
    List<Integer> indexes = CopilotRehearsalPlan.indexesOf(turn.focus(), golden.size(), meta);
    String statement = CopilotBundleView.statementOf(session);
    String teacherPrompt = CopilotBundleView.teacherPromptOf(bundle);
    Map<Integer, Map<String, Integer>> results = new LinkedHashMap<>();
    String failure = null;
    for (int k = 0; k < indexes.size() && failure == null; k++) {
      int index = indexes.get(k);
      markRunning(turn, PHASE_REHEARSING, k + 1, indexes.size());
      try {
        var transcript = CopilotRehearsalPlan.transcriptOf(golden.get(index));
        results.put(index, scorer.score(dimensions, statement, transcript, teacherPrompt));
      } catch (RuntimeException e) {
        failure = CopilotCaseFailure.codeOf(e);
        LOG.warn("Turno {} de ensayo: falló el caso {} ({})", turn.id(), index, e.getClass().getSimpleName());
      }
    }
    if (results.isEmpty() && failure != null) {
      return Outcome.failed(failure);
    }
    if (!applier.applyRehearsal(session, turn, results, failure == null, false)) {
      return Outcome.failed(REVISION_CONFLICT);
    }
    if (failure != null) {
      markRunning(turn, PHASE_REHEARSING, results.size(), indexes.size());
      return Outcome.failed(failure);
    }
    return Outcome.ok();
  }

  private void markRunning(CopilotTurn turn, String phase, int current, int total) {
    ObjectNode progress = mapper.createObjectNode().put("current", current).put("total", total);
    store.markRunning(turn.id(), phase, progress);
  }
}
