package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.TeamCallSettings;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort.TeamPrompts;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.CaseSlot;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.EvaluationRun;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.RepeatedScores;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.ArbiterPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterReading;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbitrationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.CaseTeamResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.CitableRuleIds;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationArbiter;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationTeamParser;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.MemberReading;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ScoreBands;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamResolution;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Resuelve un caso de la calibración con el equipo completo, igual que el
 * evaluador de intentos: A con la regla escalonada y B en paralelo, sin verse,
 * con el mismo prompt team-1.0; si coinciden de nivel vale A y si no decide el
 * árbitro, que elige un lado citando una regla o declara duda. */
final class CalibrationTeamEvaluator implements AutoCloseable {
  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationTeamEvaluator.class);
  /** Llamadas a B por caso, las mismas que al corregir un intento. */
  private static final int B_ATTEMPTS = TeamCallSettings.B_ATTEMPTS;
  /** Motivo cuando B no devolvió una evaluación válida. */
  static final String B_UNAVAILABLE = "El evaluador B no devolvió una evaluación válida";

  /** Evalúa los casos con A y B en paralelo. */
  private final CalibrationCaseEvaluator evaluator;
  /** Hilo por llamada de B, para que corra a la vez que las repeticiones de A. */
  private final ExecutorService memberThreads = Executors.newVirtualThreadPerTaskExecutor();

  CalibrationTeamEvaluator(CalibrationCaseEvaluator evaluatorParam) {
    this.evaluator = evaluatorParam;
  }

  /** Lo que se necesita para resolver un caso.
   * @param item caso del Golden Set
   * @param keys claves de dimensión de la rúbrica, con su grafía original
   * @param prompt prompt team-1.0 del caso, el mismo para A y para B
   * @param rules reglas que el árbitro puede citar
   * @param guide guía base de la corrida: la ve también el árbitro
   * @param bands rangos de puntaje por nivel (clave en minúscula) con que se
   *     corrige a A y a B; vacío si la rúbrica no los define
   * @param citableIds ids que A y B pueden citar en rules además de los de las
   *     reglas del árbitro (por ejemplo las pautas D1… del perfil efectivo) */
  record Request(CalibrationCase item, List<String> keys, String prompt, List<ArbiterRule> rules,
      BaseGuideContext guide, Map<String, ScoreBands> bands, java.util.Set<String> citableIds) {
    // La guía ausente es NONE, nunca nula.
    Request {
      java.util.Objects.requireNonNull(guide, "guide");
      bands = bands == null ? Map.of() : Map.copyOf(bands);
      citableIds = citableIds == null ? java.util.Set.of() : java.util.Set.copyOf(citableIds);
    }

    /** Con los rangos de puntaje y sin ids citables extra.
     * @param itemParam caso del Golden Set
     * @param keysParam claves de dimensión
     * @param promptParam prompt del caso
     * @param rulesParam reglas que el árbitro puede citar
     * @param guideParam guía base de la corrida
     * @param bandsParam rangos de puntaje por nivel */
    Request(CalibrationCase itemParam, List<String> keysParam, String promptParam, List<ArbiterRule> rulesParam,
        BaseGuideContext guideParam, Map<String, ScoreBands> bandsParam) {
      this(itemParam, keysParam, promptParam, rulesParam, guideParam, bandsParam, java.util.Set.of());
    }

    /** Sin rangos de puntaje.
     * @param itemParam caso del Golden Set
     * @param keysParam claves de dimensión
     * @param promptParam prompt del caso
     * @param rulesParam reglas que el árbitro puede citar
     * @param guideParam guía base de la corrida */
    Request(CalibrationCase itemParam, List<String> keysParam, String promptParam, List<ArbiterRule> rulesParam,
        BaseGuideContext guideParam) {
      this(itemParam, keysParam, promptParam, rulesParam, guideParam, Map.of());
    }

    /** Sin guía base.
     * @param itemParam caso del Golden Set
     * @param keysParam claves de dimensión
     * @param promptParam prompt del caso
     * @param rulesParam reglas que el árbitro puede citar */
    Request(CalibrationCase itemParam, List<String> keysParam, String promptParam, List<ArbiterRule> rulesParam) {
      this(itemParam, keysParam, promptParam, rulesParam, BaseGuideContext.NONE, Map.of());
    }
  }

  /** Caso resuelto por el equipo.
   * @param repeated notas del equipo por clave (las de A en las dimensiones en
   *     duda), con las repeticiones y el fingerprint de A; fallido si A no
   *     tuvo ninguna repetición válida
   * @param outcomes resultado por dimensión, vacío si el caso falló
   * @param prompts lo que leyeron A, B y el árbitro; nulo si no se registró */
  record Resolved(RepeatedScores<String> repeated, List<TeamDimensionOutcome> outcomes, TeamPrompts prompts) {
    /** Sin el registro de prompts.
     * @param repeatedParam notas del equipo
     * @param outcomesParam resultado por dimensión */
    Resolved(RepeatedScores<String> repeatedParam, List<TeamDimensionOutcome> outcomesParam) {
      this(repeatedParam, outcomesParam, null);
    }

    /** @return si el equipo dejó alguna dimensión en duda: el caso es una duda */
    boolean doubtful() {
      return outcomes.stream().anyMatch(TeamDimensionOutcome::doubtful);
    }
  }

  /** Resuelve el caso con el equipo.
   * @param slot posición del caso
   * @param run ejecución de la corrida
   * @param team B y árbitro de la corrida
   * @param request caso, claves, prompt y reglas
   * @return el caso resuelto */
  Resolved resolve(CaseSlot slot, EvaluationRun run, CalibrationTeam team, Request request) {
    List<String> lowered = request.keys().stream().map(key -> key.toLowerCase(Locale.ROOT)).toList();
    int turns = EvaluationTeamPrompt.turnCount(request.item().transcript());
    // B corre en otro hilo y lleva la organización de la llamada, como A:
    // sin ella el gateway rechaza su key y todo caso queda en duda.
    java.util.Set<String> citable = new java.util.LinkedHashSet<>(CitableRuleIds.of(request.rules()));
    citable.addAll(request.citableIds());
    List<String> ruleIds = List.copyOf(citable);
    CompletableFuture<TeamEvaluation> evaluationB = CompletableFuture.supplyAsync(
        AiCallScope.propagate(() -> readB(run, team.evaluatorB(), request.prompt(), lowered, turns,
            request.bands(), ruleIds)),
        memberThreads);
    CalibrationCaseEvaluator.TeamRepeated readingsA = evaluator.repeatTeamCase(slot, run, request.prompt(),
        text -> parse(text, lowered, turns, request.bands(), ruleIds, "A"));
    TeamEvaluation b = await(evaluationB);
    AtomicReference<String> arbiterSha = new AtomicReference<>();
    if (readingsA.scores().failed()) {
      return new Resolved(readingsA.scores(), List.of(), promptsOf(request.prompt(), null));
    }
    TeamEvaluation a = aggregate(readingsA, lowered);
    List<TeamDimensionOutcome> outcomes = b == null ? unavailableB(a)
        : CaseTeamResolver.resolve(a, b, arbitrate(run, team, request, new TeamEvaluation[] {a, b}, arbiterSha));
    Map<String, String> original = originalKeys(request.keys());
    List<TeamDimensionOutcome> restored = outcomes.stream().map(outcome -> restore(outcome, original)).toList();
    return new Resolved(withTeamScores(readingsA.scores(), restored), restored,
        promptsOf(request.prompt(), arbiterSha.get()));
  }

  private TeamEvaluation readB(EvaluationRun run, CalibrationTeam.Member member, String prompt,
      List<String> keys, int turns, Map<String, ScoreBands> bands, List<String> ruleIds) {
    for (int attempt = 0; attempt < B_ATTEMPTS; attempt++) {
      try {
        CalibrationProviderReply reply = evaluator.invokeMember(run, member, prompt, attempt,
            CalibrationInferencePolicy.TeamMember.EVALUATOR_B);
        return parse(reply.text(), keys, turns, bands, ruleIds, "B");
      } catch (ProviderException failure) {
        LOG.warn("El evaluador B no respondió en la calibración {} (intento {} de {}) [código={}]",
            run.execution().run().identity().id(), attempt + 1, B_ATTEMPTS, failure.code());
      } catch (IllegalArgumentException invalid) {
        LOG.warn("El evaluador B devolvió un formato inválido en la calibración {} (intento {} de {})",
            run.execution().run().identity().id(), attempt + 1, B_ATTEMPTS);
      }
    }
    return null;
  }

  private static TeamEvaluation parse(String text, List<String> keys, int turns, Map<String, ScoreBands> bands,
      List<String> ruleIds, String member) {
    try {
      TeamEvaluation parsed = EvaluationTeamParser.parse(JsonObjectExtractor.extract(text), keys, turns, bands,
          ruleIds);
      EvaluationTeamPrompt.logDiscardedRules(LOG, member, parsed);
      return parsed;
    } catch (InvalidModelResponseException invalid) {
      throw new IllegalArgumentException(invalid.getMessage(), invalid);
    }
  }

  private static TeamEvaluation await(CompletableFuture<TeamEvaluation> future) {
    try {
      return future.get();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Se interrumpió la calibración mientras respondía el evaluador B",
          interrupted);
    } catch (ExecutionException failure) {
      throw new IllegalStateException("Falló el evaluador B de la calibración", failure);
    }
  }

  // A como una sola evaluación: la nota es la que fijó la regla de repeticiones
  // y el nivel y la cita son los de la repetición cuya nota más se le acerca.
  private static TeamEvaluation aggregate(CalibrationCaseEvaluator.TeamRepeated repeated, List<String> keys) {
    List<DimensionVerdict> verdicts = new ArrayList<>();
    for (String key : keys) {
      int median = repeated.scores().median().get(key);
      DimensionVerdict nearest = repeated.readings().stream().map(reading -> reading.verdicts().get(key))
          .min(Comparator.comparingInt(verdict -> Math.abs(verdict.score() - median))).orElseThrow();
      verdicts.add(new DimensionVerdict(key, nearest.level(), median, nearest.citation(), nearest.rules(),
          nearest.discardedRules(), nearest.justification()));
    }
    return TeamEvaluation.of(verdicts);
  }

  private static TeamPrompts promptsOf(String prompt, String arbiterSha256) {
    return new TeamPrompts(sha256(prompt), prompt, arbiterSha256);
  }

  static String sha256(String text) {
    try {
      return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
          .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private ArbitrationResult arbitrate(EvaluationRun run, CalibrationTeam team, Request request,
      TeamEvaluation[] readings, AtomicReference<String> arbiterSha) {
    TeamEvaluation a = readings[0];
    TeamEvaluation b = readings[1];
    List<ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement> disagreements =
        EvaluationArbiter.disagreements(a, b, request.rules());
    Map<String, ArbiterDecision> proposals = Map.of();
    if (EvaluationArbiter.needsModel(disagreements)) {
      proposals = askArbiter(run, team, disagreements, request.guide(), arbiterSha);
    }
    return EvaluationArbiter.decide(disagreements, proposals);
  }

  // Una falla se reintenta una vez, como al corregir un intento. Un árbitro que
  // no responde no decide: las dimensiones quedan en duda.
  private Map<String, ArbiterDecision> askArbiter(EvaluationRun run, CalibrationTeam team,
      List<ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement> disagreements, BaseGuideContext guide,
      AtomicReference<String> arbiterSha) {
    String prompt = ArbiterPrompt.systemPrompt(guide.section()) + "\n\n" + ArbiterPrompt.userPrompt(disagreements);
    arbiterSha.set(sha256(prompt));
    for (int attempt = 0; attempt < TeamCallSettings.ARBITER_ATTEMPTS; attempt++) {
      try {
        CalibrationProviderReply reply = evaluator.invokeMember(run, team.arbiter(), prompt,
            TeamCallSettings.ARBITER_FIRST_CALL + attempt, CalibrationInferencePolicy.TeamMember.ARBITER);
        return ArbiterPrompt.parse(reply.text());
      } catch (ProviderException | InvalidModelResponseException failure) {
        LOG.warn("El árbitro no resolvió los desacuerdos de la calibración {} (intento {} de {}) [tipo={}]",
            run.execution().run().identity().id(), attempt + 1, TeamCallSettings.ARBITER_ATTEMPTS,
            failure.getClass().getSimpleName());
      }
    }
    return Map.of();
  }

  private static List<TeamDimensionOutcome> unavailableB(TeamEvaluation a) {
    ArbiterReading doubt = new ArbiterReading(ArbiterReading.DOUBT, null, null, B_UNAVAILABLE);
    return a.verdicts().values().stream()
        .map(verdict -> new TeamDimensionOutcome(verdict.dimension(), TeamResolution.DOUBT, null, null,
            MemberReading.of(verdict), null, doubt, null))
        .toList();
  }

  private static Map<String, String> originalKeys(List<String> keys) {
    Map<String, String> original = new LinkedHashMap<>();
    keys.forEach(key -> original.put(key.toLowerCase(Locale.ROOT), key));
    return original;
  }

  private static TeamDimensionOutcome restore(TeamDimensionOutcome outcome, Map<String, String> original) {
    return outcome.with(original.get(outcome.dimension()), outcome.referenceLevel());
  }

  // Las notas del caso son las que resolvió el equipo; en una dimensión en duda
  // queda la de A para que el caso conserve sus cinco notas, y el caso se marca.
  private static RepeatedScores<String> withTeamScores(RepeatedScores<String> repeated,
      List<TeamDimensionOutcome> outcomes) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    for (TeamDimensionOutcome outcome : outcomes) {
      scores.put(outcome.dimension(), outcome.score() == null ? outcome.a().score() : outcome.score());
    }
    return new RepeatedScores<>(scores, repeated.fingerprint(), null, renamed(repeated.repetitions(), outcomes));
  }

  // Las repeticiones guardadas usan la grafía original de las claves.
  private static List<Map<String, Integer>> renamed(List<Map<String, Integer>> repetitions,
      List<TeamDimensionOutcome> outcomes) {
    Map<String, String> original = new LinkedHashMap<>();
    outcomes.forEach(outcome -> original.put(outcome.dimension().toLowerCase(Locale.ROOT), outcome.dimension()));
    return repetitions.stream().map(repetition -> {
      Map<String, Integer> named = new LinkedHashMap<>();
      repetition.forEach((key, score) -> named.put(original.getOrDefault(key, key), score));
      return named;
    }).toList();
  }

  /** Libera los hilos de B al apagar la aplicación. */
  @Override
  public void close() {
    memberThreads.close();
  }
}
