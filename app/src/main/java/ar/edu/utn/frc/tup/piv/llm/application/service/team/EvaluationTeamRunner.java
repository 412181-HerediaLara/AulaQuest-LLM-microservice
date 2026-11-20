package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy.TeamMember;
import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationTeamSettings;
import ar.edu.utn.frc.tup.piv.llm.application.TeamCallSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.Prompts;
import ar.edu.utn.frc.tup.piv.llm.application.service.StagedRepetitionRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.StagedRepetitionRunner.Call;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.AttemptScore;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.CitableRuleIds;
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
import java.time.Duration;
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
import java.util.function.IntFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

// A con la regla escalonada del perfil, B en paralelo y, donde difieren de
// nivel, el árbitro. Los tres usan el mismo prompt (team-1.0) y los mismos
// settings con que la calibración los certificó. Si B o el árbitro fallan se
// reintenta una vez; si siguen fallando la nota queda en duda y se retiene (como
// en la calibración): nunca se publica la nota de A sola. Si B o el árbitro no
// están asignados y la calibración no certificó equipo, la nota sale de A, como
// certificó la calibración; queda registrado. Con una calibración que certificó el
// equipo, cada miembro responde con SU despliegue certificado (nunca con la
// asignación vigente de la función) y si ese despliegue no responde la nota queda
// en duda: no se cae a otro modelo ni se publica A sola.
/** Evalúa un intento con el equipo (A, B y el árbitro). */
@Service
public class EvaluationTeamRunner {
  /** Logger de las degradaciones. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationTeamRunner.class);
  /** Versión de política que viaja en los settings de las llamadas de A. */
  private static final String POLICY = "evaluator-profile-" + EvaluationProfile.VERSION;
  /** Política de los settings por defecto (otro modelo que el certificado). */
  private static final String DEFAULT_POLICY = "evaluator-default-" + EvaluationProfile.VERSION;

  /** Invocación de A, B y el árbitro por el AI Gateway. */
  private final ModelInvocationService models;
  /** Cuenta las degradaciones. */
  private final EvaluationMetrics metrics;
  /** Razonamiento y tope de B y del árbitro; nulo: los del perfil. */
  private final EvaluationTeamSettings team;

  /** @param modelsParam invocación de los modelos por el AI Gateway
   * @param metricsParam métricas del evaluador
   * @param teamParam razonamiento y tope de B y del árbitro, los mismos con que los
   *     llama la calibración */
  @Autowired
  public EvaluationTeamRunner(ModelInvocationService modelsParam, EvaluationMetrics metricsParam,
      EvaluationTeamSettings teamParam) {
    this.models = modelsParam;
    this.metrics = metricsParam;
    this.team = teamParam;
  }

  /** Con los settings de B y del árbitro del perfil.
   * @param modelsParam invocación de los modelos por el AI Gateway
   * @param metricsParam métricas del evaluador */
  public EvaluationTeamRunner(ModelInvocationService modelsParam, EvaluationMetrics metricsParam) {
    this(modelsParam, metricsParam, null);
  }

  // El pedido de evaluación de un intento.
  // El pedido de evaluación de un intento: prompt de sistema y pesos,
  // prompt de usuario, turnos, perfil certificado, reglas citables, perfil
  // por defecto y guía base (parte del contexto que ve también el árbitro).
  public record Request(EvaluatorPrompt.Rendered rubric, String userPrompt, int turnCount,
      EvaluationProfile profile, List<ArbiterRule> rules, EvaluationProfile defaultProfile, BaseGuideContext guide,
      CertifiedDeployments certified) {
    /** Copia defensiva de las reglas. */
    public Request {
      rules = List.copyOf(rules);
      java.util.Objects.requireNonNull(guide, "guide");
      java.util.Objects.requireNonNull(certified, "certified");
      // Falla acá y no en la llamada al árbitro: sin el contexto que leyeron A y B
      // decidiría entre dos citas sueltas.
      new ArbiterBrief(rubric.baseContext(), userPrompt);
    }

    /** @return lo que lee el árbitro además de los veredictos: el contexto base de
     *     A y B y la conversación que ellos recibieron */
    ArbiterBrief brief() {
      return new ArbiterBrief(rubric.baseContext(), userPrompt);
    }

    /**
     * @param rubricParam prompt de sistema y pesos
     * @param userPromptParam prompt de usuario
     * @param turnCountParam turnos enviados
     * @param profileParam perfil certificado
     * @param rulesParam reglas que el árbitro puede citar
     * @param defaultProfileParam perfil por defecto para otro modelo, o nulo
     */
    public Request(EvaluatorPrompt.Rendered rubricParam, String userPromptParam, int turnCountParam,
        EvaluationProfile profileParam, List<ArbiterRule> rulesParam, EvaluationProfile defaultProfileParam) {
      this(rubricParam, userPromptParam, turnCountParam, profileParam, rulesParam, defaultProfileParam,
          BaseGuideContext.NONE, CertifiedDeployments.NONE);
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
    var settings = TeamCallSettings.ofA(profile, number, POLICY);
    var defaults = request.defaultProfile() == null ? null
        : TeamCallSettings.ofA(request.defaultProfile(), number, DEFAULT_POLICY);
    try {
      ModelInvocationResult result = models.invokeWithSettings(ModelFunction.EVALUATOR,
          new Prompts(request.rubric().systemPrompt(), request.userPrompt()),
          new ModelInvocationService.ProfileSettings(settings, defaults, request.certified().evaluator()),
          profile.callTimeout(), List.copyOf(request.rubric().keys()));
      TeamEvaluation evaluation = EvaluationTeamPrompt.parse(result.text(), request.rubric(), request.turnCount(),
          ruleIds(request));
      EvaluationTeamPrompt.logDiscardedRules(LOG, "A", evaluation);
      return Call.valid(new ACall(result, evaluation), repetitionOf(request.rubric(), evaluation));
    } catch (InvalidModelResponseException invalid) {
      invalids.add(invalid);
      return Call.invalid(null);
    }
  }

  // B, con los settings certificados. Una falla se reintenta una vez (con la
  // semilla siguiente, como la calibración); un B sin asignar no se reintenta.
  private BOutcome callB(Request request) {
    try {
      return new BOutcome(retrying(TeamCallSettings.B_ATTEMPTS, "El evaluador B", request.certified(),
          attempt -> askB(request, attempt)), null);
    } catch (RuntimeException failure) {
      return new BOutcome(null, failure);
    }
  }

  private TeamEvaluation askB(Request request, int attempt) {
    InferenceSettings settings = TeamCallSettings.ofMember(request.profile(), team, TeamMember.EVALUATOR_B, attempt,
        POLICY);
    var result = invokeMember(ModelFunction.EVALUATOR_B,
        new Prompts(request.rubric().systemPrompt(), request.userPrompt()),
        new ModelInvocationService.ProfileSettings(settings, null, request.certified().evaluatorB()), request);
    TeamEvaluation evaluation = EvaluationTeamPrompt.parse(result.text(), request.rubric(), request.turnCount(),
        ruleIds(request));
    EvaluationTeamPrompt.logDiscardedRules(LOG, "B", evaluation);
    return evaluation;
  }

  // Los ids que A y B pueden citar en rules: los de las reglas de la corrida.
  private static List<String> ruleIds(Request request) {
    return List.copyOf(CitableRuleIds.of(request.rules()));
  }

  // Con despliegue certificado la llamada sale por él; sin calibración que lo
  // certifique, por el asignado a la función como siempre.
  private ModelInvocationResult invokeMember(ModelFunction function, Prompts prompts,
      ModelInvocationService.ProfileSettings settings, Request request) {
    Duration timeout = request.profile().callTimeout();
    List<String> keys = List.copyOf(request.rubric().keys());
    if (settings.deploymentId() == null) {
      return models.invokeWithSettings(function, prompts, settings.certified(), timeout, keys);
    }
    return models.invokeWithSettings(function, prompts, settings, timeout, keys);
  }

  // Sin modelo asignado (o función apagada) no hay equipo: no es una caída. Pero
  // si la calibración certificó el equipo, que un miembro no responda sí es una
  // falla: la nota queda en duda y no se publica con A sola.
  private static boolean isNotAssigned(RuntimeException failure, CertifiedDeployments certified) {
    return !certified.teamCertified()
        && (failure instanceof FunctionModelNotAssignedException || failure instanceof ModelNotAssignedException);
  }

  // Hasta `attempts` llamadas; una función sin asignar corta de entrada (repetir
  // no la arregla) y, agotadas, se relanza la última falla.
  private static <T> T retrying(int attempts, String member, CertifiedDeployments certified, IntFunction<T> call) {
    RuntimeException last = null;
    for (int attempt = 0; attempt < attempts && !Thread.currentThread().isInterrupted(); attempt++) {
      try {
        return call.apply(attempt);
      } catch (RuntimeException failure) {
        last = failure;
        if (isNotAssigned(failure, certified)) {
          break;
        }
        LOG.warn("{} falló en la evaluación (intento {} de {}) [error={}]", member, attempt + 1, attempts,
            failure.getClass().getSimpleName());
      }
    }
    throw last == null ? new IllegalStateException(member + " no llegó a responder") : last;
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
    // Sin asignar no hay equipo; asignado y caído, la nota va a duda.
    boolean bFailed = bEvaluation == null && !isNotAssigned(b.failure(), request.certified());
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
        new TeamAssembly.Members(a, bEvaluation, arbitration, bFailed)), model, degraded);
  }

  private ArbitrationResult arbitrate(Request request, List<Disagreement> disagreements, List<String> degraded) {
    if (!EvaluationArbiter.needsModel(disagreements)) {
      return EvaluationArbiter.decide(disagreements, Map.of());
    }
    try {
      return EvaluationArbiter.decide(disagreements, retrying(TeamCallSettings.ARBITER_ATTEMPTS, "El árbitro",
          request.certified(), attempt -> askArbiter(request, disagreements, attempt)));
    } catch (RuntimeException failure) {
      degrade(degraded, "EVALUATOR_ARBITER", failure);
      if (isNotAssigned(failure, request.certified())) {
        return null;
      }
      // Un árbitro que no responde no decide: los desacuerdos quedan en duda.
      return EvaluationArbiter.decide(disagreements, Map.of());
    }
  }

  private Map<String, ArbiterDecision> askArbiter(Request request, List<Disagreement> disagreements, int attempt) {
    InferenceSettings settings = TeamCallSettings.ofMember(request.profile(), team, TeamMember.ARBITER,
        TeamCallSettings.ARBITER_FIRST_CALL + attempt, POLICY);
    ArbiterBrief brief = request.brief();
    var result = invokeMember(ModelFunction.EVALUATOR_ARBITER,
        new Prompts(ArbiterPrompt.systemPrompt(brief), ArbiterPrompt.userPrompt(brief, disagreements)),
        new ModelInvocationService.ProfileSettings(settings, null, request.certified().arbiter()), request);
    return ArbiterPrompt.parse(result.text());
  }

  private void degrade(List<String> degraded, String member, RuntimeException failure) {
    String cause = failure == null ? "UNKNOWN" : failure.getClass().getSimpleName();
    degraded.add(member + ":" + cause);
    metrics.recordTeamDegraded(member.toLowerCase(Locale.ROOT) + "_" + cause);
    LOG.warn("La evaluación quedó sin {} [error={}]", member, cause);
  }
}
