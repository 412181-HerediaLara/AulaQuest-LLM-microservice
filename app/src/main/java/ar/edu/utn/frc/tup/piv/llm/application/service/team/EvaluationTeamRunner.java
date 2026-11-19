package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.Prompts;
import ar.edu.utn.frc.tup.piv.llm.application.service.StagedRepetitionRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.StagedRepetitionRunner.Call;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbitrationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationArbiter;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Doubtful;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Insufficient;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Scored;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Evalúa un intento con el equipo: A con la regla escalonada del perfil, B en
 * paralelo con una sola llamada y, donde difieren de nivel, el árbitro. Los
 * tres usan el mismo prompt (formato {@code team-1.0}), así se comparan niveles.
 * Si B o el árbitro no están asignados o fallan de forma técnica, la nota sale
 * de A sola y queda registrado: un miembro caído nunca bloquea la nota. */
@Service
public class EvaluationTeamRunner {
  /** Logger de las degradaciones. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationTeamRunner.class);
  /** Versión de política que viaja en los settings de las llamadas de A. */
  private static final String POLICY = "evaluator-profile-" + EvaluationProfile.VERSION;
  /** Política de los settings por defecto, para una llamada que no sale por el modelo certificado. */
  private static final String DEFAULT_POLICY = "evaluator-default-" + EvaluationProfile.VERSION;

  /** Invocación de A, B y el árbitro por el AI Gateway. */
  private final ModelInvocationService models;
  /** Cuenta las degradaciones. */
  private final EvaluationMetrics metrics;

  /** @param modelsParam invocación de los modelos por el AI Gateway
   * @param metricsParam métricas del evaluador */
  public EvaluationTeamRunner(ModelInvocationService modelsParam, EvaluationMetrics metricsParam) {
    this.models = modelsParam;
    this.metrics = metricsParam;
  }

  /** El pedido de evaluación de un intento.
   * @param rubric prompt de sistema del equipo y pesos por dimensión
   * @param userPrompt prompt de usuario con la transcripción
   * @param turnCount cantidad de turnos enviados, para validar las citas
   * @param profile perfil de evaluación de la calibración que rige
   * @param rules reglas de la rúbrica y de las skills que el árbitro puede citar
   * @param defaultProfile perfil por defecto de la configuración, que A usa si
   *     la llamada sale por un modelo que no es el certificado; nulo: ninguno */
  public record Request(EvaluatorPrompt.Rendered rubric, String userPrompt, int turnCount,
      EvaluationProfile profile, List<ArbiterRule> rules, EvaluationProfile defaultProfile) {
    /** Copia defensiva de las reglas. */
    public Request {
      rules = List.copyOf(rules);
    }

    /** Sin perfil por defecto: A usa siempre el certificado.
     * @param rubricParam prompt de sistema y pesos
     * @param userPromptParam prompt de usuario
     * @param turnCountParam turnos enviados
     * @param profileParam perfil certificado
     * @param rulesParam reglas que el árbitro puede citar */
    public Request(EvaluatorPrompt.Rendered rubricParam, String userPromptParam, int turnCountParam,
        EvaluationProfile profileParam, List<ArbiterRule> rulesParam) {
      this(rubricParam, userPromptParam, turnCountParam, profileParam, rulesParam, null);
    }
  }

  /** Respuesta válida de una llamada de A.
   * @param result respuesta del proveedor, con su procedencia
   * @param evaluation lo que evaluó: nivel, puntaje y cita por dimensión */
  private record ACall(ModelInvocationResult result, TeamEvaluation evaluation) { }

  /** Lo que respondió B: su evaluación o la falla técnica.
   * @param evaluation su evaluación, o nulo si falló
   * @param failure la falla técnica, o nulo si respondió */
  private record BOutcome(TeamEvaluation evaluation, RuntimeException failure) { }

  /** Evalúa el intento. Los hilos heredan la atribución del que llama, así todas
   * las llamadas quedan en {@code ai_call_log} con la misma atribución.
   * @param request rúbrica, transcripción, perfil y reglas
   * @return la nota que se publica y, si la hay, la duda
   * @throws TeamEvaluationException si A no dejó repeticiones válidas */
  public TeamResult evaluate(Request request) {
    EvaluationProfile profile = request.profile();
    try (ExecutorService members = Executors.newVirtualThreadPerTaskExecutor();
        StagedRepetitionRunner staged = new StagedRepetitionRunner(
            profile.rule().maxCalls(), EvaluationTeamRunner::isFatal)) {
      // B no ve a A: arranca antes y corre mientras A hace sus llamadas.
      var withScope = AiCallScope.propagate(() -> callB(request));
      Future<BOutcome> b = members.submit((Callable<BOutcome>) withScope::get);
      var invalids = new ConcurrentLinkedQueue<RuntimeException>();
      var execution = staged.<ACall>run(profile.rule(), number -> callA(request, number, invalids));
      StagedScoringDecision decision = execution.decision();
      if (decision instanceof Insufficient) {
        b.cancel(true);
        throw insufficient(execution, invalids);
      }
      return conclude(request, decision, validCalls(execution), awaitB(b));
    }
  }

  private static List<ACall> validCalls(StagedRepetitionRunner.Execution<ACall> execution) {
    return execution.calls().stream().filter(call -> call.repetition() != null).map(Call::value).toList();
  }

  // La falla que no se arregla repitiendo: el modelo o la función no están
  // (sin asignar, deshabilitada, presupuesto o breaker). Un timeout o una
  // respuesta mala se reemplaza con otra repetición.
  private static boolean isFatal(RuntimeException failure) {
    return !(failure instanceof ModelTimeoutException || failure instanceof InvalidModelResponseException);
  }

  private Call<ACall> callA(Request request, int number, Queue<RuntimeException> invalids) {
    EvaluationProfile profile = request.profile();
    var settings = settingsOf(profile, number, POLICY);
    var defaults = request.defaultProfile() == null ? null
        : settingsOf(request.defaultProfile(), number, DEFAULT_POLICY);
    try {
      ModelInvocationResult result = models.invokeWithSettings(ModelFunction.EVALUATOR,
          new Prompts(request.rubric().systemPrompt(), request.userPrompt()), settings, defaults,
          profile.callTimeout(), List.copyOf(request.rubric().keys()));
      TeamEvaluation evaluation = EvaluationTeamPrompt.parse(result.text(), request.rubric(), request.turnCount());
      return Call.valid(new ACall(result, evaluation), repetitionOf(request.rubric(), evaluation));
    } catch (InvalidModelResponseException invalid) {
      invalids.add(invalid);
      return Call.invalid(null);
    }
  }

  private static InferenceSettings settingsOf(EvaluationProfile profile, int number, String policy) {
    return new InferenceSettings(policy, profile.temperatureZero() ? 0d : null, null, null,
        profile.seedBase() + number, true, profile.maxOutputTokens(), profile.reasoningEffort());
  }

  private BOutcome callB(Request request) {
    try {
      var result = models.invoke(ModelFunction.EVALUATOR_B, request.rubric().systemPrompt(),
          request.userPrompt(), request.profile().callTimeout());
      return new BOutcome(EvaluationTeamPrompt.parse(result.text(), request.rubric(), request.turnCount()), null);
    } catch (RuntimeException failure) {
      return new BOutcome(null, failure);
    }
  }

  private static BOutcome awaitB(Future<BOutcome> b) {
    try {
      return b.get();
    } catch (InterruptedException interrupted) {
      b.cancel(true);
      Thread.currentThread().interrupt();
      return new BOutcome(null, new IllegalStateException("Se interrumpió la espera de B", interrupted));
    } catch (ExecutionException failed) {
      return new BOutcome(null, new IllegalStateException("Falló la llamada de B", failed.getCause()));
    }
  }

  private TeamEvaluationException insufficient(StagedRepetitionRunner.Execution<ACall> execution,
      Queue<RuntimeException> invalids) {
    RuntimeException failure = execution.calls().stream().map(Call::failure)
        .filter(java.util.Objects::nonNull).findFirst().orElse(null);
    if (failure != null) {
      return new TeamEvaluationException(TeamEvaluationException.Kind.UNAVAILABLE, failure.getMessage(), failure);
    }
    RuntimeException invalid = invalids.peek();
    return new TeamEvaluationException(TeamEvaluationException.Kind.INVALID_RESPONSE,
        invalid == null ? "A no dejó repeticiones válidas" : invalid.getMessage(), invalid);
  }

  private static Repetition repetitionOf(EvaluatorPrompt.Rendered rubric, TeamEvaluation evaluation) {
    Map<String, Integer> scores = TeamScores.byRubricKey(rubric, evaluation);
    return new Repetition(scores, AttemptScore.of(scores, rubric.weights()).overall());
  }

  private TeamResult conclude(Request request, StagedScoringDecision decision, List<ACall> valid, BOutcome b) {
    var rubric = request.rubric();
    boolean doubtfulA = decision instanceof Doubtful;
    Map<String, Integer> medians = decision instanceof Doubtful d ? d.dimensions() : ((Scored) decision).dimensions();
    Integer finalScore = decision instanceof Doubtful d ? d.score() : ((Scored) decision).score();
    List<Repetition> repetitions = valid.stream().map(call -> repetitionOf(rubric, call.evaluation())).toList();
    TeamEvaluation a = TeamScores.representative(rubric, medians, valid.stream().map(ACall::evaluation).toList());
    ModelInvocationResult model = valid.get(valid.size() - 1).result();
    List<String> degraded = new ArrayList<>();
    TeamEvaluation bEvaluation = b.evaluation();
    if (bEvaluation == null) {
      degrade(degraded, "EVALUATOR_B", b.failure());
    }
    ArbitrationResult arbitration = null;
    if (bEvaluation != null && !doubtfulA) {
      List<Disagreement> disagreements = EvaluationArbiter.disagreements(a, bEvaluation, request.rules());
      if (!disagreements.isEmpty()) {
        arbitration = arbitrate(request, disagreements, degraded);
      }
    }
    var scoring = new TeamAssembly.Scoring(medians, finalScore, repetitions,
        doubtfulA ? ((Doubtful) decision).disagreeingDimensions() : List.of(), doubtfulA);
    return TeamAssembly.assemble(new TeamAssembly.Input(rubric, scoring,
        new TeamAssembly.Members(a, bEvaluation, arbitration)), model, degraded);
  }

  private ArbitrationResult arbitrate(Request request, List<Disagreement> disagreements, List<String> degraded) {
    if (!EvaluationArbiter.needsModel(disagreements)) {
      return EvaluationArbiter.decide(disagreements, Map.of());
    }
    try {
      var result = models.invoke(ModelFunction.EVALUATOR_ARBITER, ArbiterPrompt.systemPrompt(),
          ArbiterPrompt.userPrompt(disagreements), request.profile().callTimeout());
      return EvaluationArbiter.decide(disagreements, ArbiterPrompt.parse(result.text()));
    } catch (RuntimeException failure) {
      degrade(degraded, "EVALUATOR_ARBITER", failure);
      return null;
    }
  }

  private void degrade(List<String> degraded, String member, RuntimeException failure) {
    String cause = failure == null ? "UNKNOWN" : failure.getClass().getSimpleName();
    degraded.add(member + ":" + cause);
    metrics.recordTeamDegraded(member.toLowerCase(Locale.ROOT) + "_" + cause);
    LOG.warn("La evaluación sigue sin {}: se publica la nota de A [error={}]", member, cause);
  }
}
