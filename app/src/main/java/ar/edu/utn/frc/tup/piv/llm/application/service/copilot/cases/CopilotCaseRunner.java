package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseTeamScorer;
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
   * dimensión; ni la generación ni el ensayo arrancan.
   */
  static final String VALIDATION = "COPILOT_VALIDATION";
  /** Código del contrato: el borrador cambió y no se pudo reaplicar. */
  static final String REVISION_CONFLICT = CopilotTurnTask.REVISION_CONFLICT;

  /** Registro sin prompts ni texto del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotCaseRunner.class);

  /** Escribe cada caso con el modelo del copiloto. */
  private final GoldenCaseDrafter drafter;
  /** Ensayo con el equipo de la calibración del curso. */
  private final ProposedCaseTeamScorer scorer;
  /** Skills y reglas del docente que ve el equipo en el ensayo. */
  private final CopilotRehearsalSetup setup;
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
   * @param drafterParam generador de casos, con el modelo del copiloto
   * @param scorerParam ensayo con el equipo de la calibración del curso
   * @param setupParam skills y reglas del docente del ensayo
   * @param storeParam sesiones y turnos
   * @param mapperParam serializador JSON
   * @param clockParam reloj del sistema
   */
  public CopilotCaseRunner(GoldenCaseDrafter drafterParam, ProposedCaseTeamScorer scorerParam,
      CopilotRehearsalSetup setupParam, CopilotSessionStore storeParam, ObjectMapper mapperParam,
      Clock clockParam) {
    this.drafter = drafterParam;
    this.scorer = scorerParam;
    this.setup = setupParam;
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
  // guardan, y el reintento del turno sigue desde el primero que falta: así el
  // borrador nunca queda con casos repetidos.
  private Outcome generate(CopilotSession session, CopilotTurn turn) {
    List<Map<String, Integer>> all = CopilotCaseRequestPatch.targetsOf(turn.patch());
    int saved = CopilotCaseProgress.savedOf(session.draftMeta(), turn.id(), all.size());
    List<Map<String, Integer>> requested = all.subList(saved, all.size());
    JsonNode bundle = session.bundleDraft();
    List<String> keys = CopilotBundleView.keysOf(bundle);
    String data = GoldenCaseDrafter.data(CopilotBundleView.statementOf(session),
        CopilotBundleView.teacherPromptOf(bundle), drafts.rubricJson(bundle), keys);
    GoldenCaseDrafter.Scoring scoring = scoringOf(session, bundle);
    if (scoring == null) {
      return Outcome.failed(VALIDATION);
    }
    List<JsonNode> produced = new ArrayList<>();
    List<ProposedGoldenCase.Generation> generations = new ArrayList<>();
    String failure = null;
    for (int i = 0; i < requested.size() && failure == null; i++) {
      markRunning(turn, PHASE_GENERATING, saved + i + 1, all.size());
      try {
        GeneratedCase generated = caseFor(session, produced, requested.get(i), keys, data, scoring);
        produced.add(generated.golden());
        generations.add(generated.generation());
      } catch (RuntimeException e) {
        failure = CopilotCaseFailure.codeOf(e);
        LOG.warn("Turno {} de casos: falló el caso {} de {} ({})", turn.id(), saved + i + 1, all.size(),
            e.getClass().getSimpleName());
      }
    }
    if (produced.isEmpty() && failure != null) {
      return Outcome.failed(failure);
    }
    if (!applier.applyGenerated(session, turn, produced, generations, failure == null, false)) {
      return Outcome.failed(REVISION_CONFLICT);
    }
    if (failure != null) {
      markRunning(turn, PHASE_GENERATING, saved + produced.size(), all.size());
      return Outcome.failed(failure);
    }
    LOG.info("Turno {} de casos: {} casos generados", turn.id(), produced.size());
    return Outcome.ok();
  }

  // Con los tres niveles completos el generador ensaya cada caso y, si cae fuera
  // de la tolerancia, lo regenera; sin ellos no hay con qué puntuar y el borrador
  // tampoco pasa el validador.
  private static GoldenCaseDrafter.Scoring scoringOf(CopilotSession session, JsonNode bundle) {
    if (!CopilotRehearsalDimensions.levelsComplete(bundle)) {
      return null;
    }
    try {
      return new GoldenCaseDrafter.Scoring(CopilotRehearsalDimensions.specsOf(bundle),
          CopilotBundleView.statementOf(session), CopilotBundleView.teacherPromptOf(bundle));
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  // Escribe el caso (con el mismo generador que el golden set asistido: si el
  // ensayo cae fuera de la tolerancia lo regenera), lo lee y comprueba que el
  // borrador con ese caso siga siendo válido. El ensayo del generador solo
  // filtra: el estado de ensayo del caso queda sin hacer.
  private GeneratedCase caseFor(CopilotSession session, List<JsonNode> produced, Map<String, Integer> target,
      List<String> keys, String data, GoldenCaseDrafter.Scoring scoring) {
    ProposedGoldenCase drafted = drafter.draft(data, target, keys, scoring).drafted();
    JsonNode golden = drafts.goldenJson(drafted, CopilotBundleView.statementOf(session));
    List<JsonNode> candidate = new ArrayList<>(produced);
    candidate.add(golden);
    if (!CopilotBundleView.contentIsValid(CopilotBundleView.withCases(session.bundleDraft(), candidate))) {
      throw new InvalidAuthoringOutputException("El caso no pasa el validador del borrador");
    }
    return new GeneratedCase(golden, drafted.generation());
  }

  // Puntúa los casos pedidos (o el indicado) con el equipo y guarda solo el
  // ensayo: notas finales sin dudas y detalle por criterio.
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
    ProposedCaseTeamScorer.Package extras;
    try {
      extras = setup.of(session);
    } catch (CopilotRehearsalSetup.SetupException invalid) {
      return Outcome.failed(VALIDATION);
    }
    ProposedCaseTeamScorer.Reservation reservation;
    try {
      reservation = scorer.reserve(turn.id(), session.courseCohortId(), indexes.size());
    } catch (RuntimeException e) {
      return Outcome.failed(CopilotCaseFailure.codeOf(e));
    }
    Map<Integer, CopilotTeamRehearsal.Result> results = new LinkedHashMap<>();
    long[] used = new long[2];
    String failure = null;
    try {
      for (int k = 0; k < indexes.size() && failure == null; k++) {
        int index = indexes.get(k);
        markRunning(turn, PHASE_REHEARSING, k + 1, indexes.size());
        try {
          var transcript = CopilotRehearsalPlan.transcriptOf(golden.get(index));
          var scored = scorer.score(dimensions, statement, transcript, teacherPrompt, extras);
          results.put(index, teamResultOf(scored));
          used[0] += scored.usage().calls();
          used[1] += scored.usage().tokens();
        } catch (RuntimeException e) {
          failure = CopilotCaseFailure.codeOf(e);
          LOG.warn("Turno {} de ensayo: falló el caso {} ({})", turn.id(), index, e.getClass().getSimpleName());
        }
      }
    } finally {
      scorer.settle(reservation, (int) used[0], used[1]);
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

  // Con equipo guarda el detalle por criterio; sin equipo (A solo) solo las notas.
  private CopilotTeamRehearsal.Result teamResultOf(ProposedCaseTeamScorer.Result scored) {
    return scored.outcomes().isEmpty() ? new CopilotTeamRehearsal.Result(scored.scores(), null)
        : CopilotTeamRehearsal.from(scored.outcomes(), mapper);
  }

  // Un caso nuevo: el JSON del bundle y cómo se generó.
  private record GeneratedCase(JsonNode golden, ProposedGoldenCase.Generation generation) { }

  private void markRunning(CopilotTurn turn, String phase, int current, int total) {
    ObjectNode progress = mapper.createObjectNode().put("current", current).put("total", total);
    store.markRunning(turn.id(), phase, progress);
  }
}
