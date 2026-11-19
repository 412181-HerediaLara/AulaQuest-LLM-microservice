package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.CaseSlot;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationCaseEvaluator.EvaluationRun;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService.PreviewCommand;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService.PreviewSkill;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Ensayo de un caso con el equipo de la calibración del curso: el mismo A
 * (modelo y reglas de repetición), el mismo B y el mismo árbitro asignados, con
 * el mismo prompt y la misma regla de acuerdo, duda o árbitro. Sin equipo
 * completo ensaya con A solo, como la calibración. Nunca toca la referencia. */
@Component
public class ProposedCaseTeamScorer {
  /** Llamadas extra al peor caso con equipo completo: B y el árbitro. */
  public static final int TEAM_EXTRA_CALLS = 2;
  /** Tokens que se reservan por llamada, como en la calibración. */
  private static final long RESERVED_TOKENS_PER_CALL = 4_000;
  /** Espera máxima de una llamada, en segundos, para el lease de la reserva. */
  private static final int CALL_SECONDS = 90;
  /** Margen del lease para cerrar y conciliar, en segundos. */
  private static final int LEASE_BUFFER_SECONDS = 60;
  /** Etapa de la corrida sintética: no es la institucional. */
  private static final String STAGE = "REHEARSAL";

  /** Modelo de A y armado de la rúbrica, los mismos del ensayo suelto. */
  private final ProposedCaseScorer single;
  /** Resuelve B y el árbitro asignados al curso. */
  private final CalibrationTeamResolver resolver;
  /** Resuelve cada caso con el equipo, igual que la calibración. */
  private final CalibrationTeamCases teams;
  /** Evalúa los casos contra el proveedor, con sus repeticiones. */
  private final CalibrationCaseEvaluator evaluator;
  /** Política de inferencia de la calibración. */
  private final CalibrationInferencePolicy policy;
  /** Proveedor por el que llama la calibración. */
  private final CalibrationProviderPort provider;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Reloj del tope de tiempo de cada caso. */
  private final Clock clock;
  /** Tope de tiempo de un caso desde su primera llamada. */
  private final Duration timeBudget;
  /** Perfil del ensayo, compilado como el de la corrida pero sin guardarlo. */
  private final CalibrationSkillProfileSnapshotService profiles;
  /** Cuota agregada del evaluador, o nulo si no hay control de cuota. */
  private final GatewayBudgetPort budget;

  /** Resultado del ensayo de un caso.
   * @param scores notas por clave; en el equipo, las de A en las dudas
   * @param outcomes resultado del equipo por criterio, vacío sin equipo
   * @param usage llamadas y tokens que gastó el caso */
  public record Result(Map<String, Integer> scores, List<TeamDimensionOutcome> outcomes,
      GatewayBudgetPort.Usage usage) {

    /** Resultado sin uso medido.
     * @param scoresParam notas por clave
     * @param outcomesParam resultado del equipo por criterio */
    public Result(Map<String, Integer> scoresParam, List<TeamDimensionOutcome> outcomesParam) {
      this(scoresParam, outcomesParam, new GatewayBudgetPort.Usage(0, 0, 0));
    }
  }

  /** Lo que el equipo ve además de la rúbrica: las skills y las reglas del
   * docente, tal como las vería la calibración que sale de este borrador.
   * @param challengeId desafío de la sesión, o nulo si es de curso
   * @param skills skills en orden de ejecución
   * @param rules reglas vigentes del docente */
  public record Package(UUID challengeId, List<PreviewSkill> skills, List<FrozenRule> rules) {

    /** Sin skills ni reglas. */
    public static final Package NONE = new Package(null, List.of(), List.of());

    /** Copia defensiva de las listas. */
    public Package {
      skills = List.copyOf(skills);
      rules = List.copyOf(rules);
    }
  }

  /** Cuota reservada para un turno de ensayo.
   * @param id reserva en el gateway */
  public record Reservation(UUID id) { }

  /** @param singleParam ensayo con A solo y modelo del curso
   * @param resolverParam B y árbitro asignados
   * @param providerParam proveedor de la calibración
   * @param credentialsParam credenciales de los modelos
   * @param dependenciesParam política, repeticiones, tiempos, cuota y reloj
   * @param profilesParam compila el perfil sin guardarlo
   * @param mapperParam serializador JSON */
  @Autowired
  public ProposedCaseTeamScorer(ProposedCaseScorer singleParam, CalibrationTeamResolver resolverParam,
      CalibrationProviderPort providerParam, CalibrationCredentialPort credentialsParam,
      CalibrationExecutorDependencies dependenciesParam,
      CalibrationSkillProfileSnapshotService profilesParam, ObjectMapper mapperParam) {
    this.single = singleParam;
    this.resolver = resolverParam;
    this.provider = providerParam;
    this.policy = dependenciesParam.policy();
    this.mapper = mapperParam;
    this.clock = dependenciesParam.clock();
    this.timeBudget = dependenciesParam.timing().timeBudget();
    this.profiles = profilesParam;
    this.budget = dependenciesParam.budget();
    this.evaluator = new CalibrationCaseEvaluator(providerParam, credentialsParam, mapperParam,
        policy, dependenciesParam.repetitions(), dependenciesParam.timing().callTimeout());
    this.teams = new CalibrationTeamCases(evaluator,
        new CalibrationEvaluationPrompts(mapperParam, policy.transcriptMaxChars()), mapperParam, null);
  }

  /** @return llamadas al proveedor por caso en el peor caso, con equipo completo */
  public int maxCallsPerCase() {
    return evaluator.maxCalls() + TEAM_EXTRA_CALLS;
  }

  /** @param dimensions rúbrica del docente
   * @param challengeStatement enunciado del desafío
   * @param transcript conversación a puntuar
   * @param teacherPrompt instrucciones del docente
   * @param extras skills y reglas del docente del ensayo
   * @return el ensayo del equipo, o el de A solo si el equipo no está completo */
  public Result score(List<RubricDimensionSpec> dimensions, String challengeStatement,
      List<ProposedGoldenCase.Turn> transcript, String teacherPrompt, Package extras) {
    UUID courseId = AiCallScope.current().courseCohortId();
    CalibrationTeam team = resolver.resolve(courseId);
    if (!team.complete()) {
      return new Result(single.score(dimensions, challengeStatement, transcript, teacherPrompt), List.of(),
          new GatewayBudgetPort.Usage(1, 0, CalibrationQuotaReservation.costOf(1)));
    }
    ProposedCaseScorer.Target target = single.chosen();
    List<String> keys = dimensions.stream().map(RubricDimensionSpec::key).toList();
    String rubric = single.rubricText(dimensions);
    var item = new CalibrationCase(null, mapper.valueToTree(transcript),
        mapper.createObjectNode().put("statement", challengeStatement), Map.of(), Map.of());
    var execution = new CalibrationRunExecution(
        new CalibrationRunExecution.RunContext(new CalibrationRunExecution.CalibrationRun(UUID.randomUUID(),
            courseId, STAGE), new CalibrationRunExecution.CalibrationDeployment(target.deploymentId(),
            target.credential().identity().id(), target.deployment().provider(), target.deployment().modelId())),
        new CalibrationRunExecution.Content(rubric, null, teacherPrompt, keys, List.of(item)),
        new CalibrationRunExecution.Scoring(Map.of(), Map.of()), new CalibrationRunExecution.Inference(0L));
    var settings = policy.resolve(provider.capabilitiesFor(target.deployment().provider(),
        target.deployment().modelId()), 0L);
    var usage = new CalibrationUsage(clock, timeBudget);
    var run = new EvaluationRun(execution, target.credential(), settings, usage);
    var resolved = teams.resolve(new CaseSlot(execution.run().identity().id(), 1, 1), run, item,
        new CalibrationTeamCases.ProfileInputs(List.of(), effectiveOf(courseId, target, extras), keys), team,
        Map.of(), CalibrationEvaluationPrompts.PromptPackage.FULL, extras.rules());
    if (resolved.repeated().failed()) {
      throw resolved.repeated().failure();
    }
    return new Result(resolved.repeated().median(), resolved.outcomes(), usage.total());
  }

  // El perfil compilado con el mismo compilador que la corrida, sin guardarlo:
  // lo que la calibración leería de este borrador.
  private String effectiveOf(UUID courseId, ProposedCaseScorer.Target target, Package extras) {
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    return profiles.preview(new PreviewCommand(courseId, extras.challengeId(), target.deploymentId(),
        extras.skills(), requestId == null || requestId.isBlank() ? UUID.randomUUID().toString() : requestId,
        MDC.get(TraceContext.TRACEPARENT_MDC_KEY))).canonicalContent();
  }

  /** Reserva la cuota del evaluador para todo el turno de ensayo, en el peor
   * caso: {@link #maxCallsPerCase()} llamadas por caso.
   * @param turnId turno que ensaya
   * @param courseId curso del turno
   * @param caseCount casos que se van a ensayar
   * @return la reserva, o nulo si no hay control de cuota
   * @throws ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException si la
   *     cuota no alcanza */
  public Reservation reserve(UUID turnId, UUID courseId, int caseCount) {
    if (budget == null || courseId == null || caseCount <= 0) {
      return null;
    }
    int calls = caseCount * maxCallsPerCase();
    var reservation = budget.reserve(new GatewayBudgetPort.ReservationRequest(ModelFunction.EVALUATOR, null,
        turnId, courseId, calls, RESERVED_TOKENS_PER_CALL * calls, CalibrationQuotaReservation.costOf(calls),
        Instant.now().plusSeconds((long) CALL_SECONDS * calls + LEASE_BUFFER_SECONDS),
        MDC.get(TraceContext.REQUEST_ID_MDC_KEY), MDC.get(TraceContext.TRACEPARENT_MDC_KEY)));
    return new Reservation(reservation.reservationId());
  }

  /** Liquida la reserva con lo que el turno gastó de verdad.
   * @param reservation reserva del turno, o nulo
   * @param calls llamadas medidas
   * @param tokens tokens medidos */
  public void settle(Reservation reservation, int calls, long tokens) {
    if (reservation != null && budget != null) {
      budget.consume(reservation.id(),
          new GatewayBudgetPort.Usage(calls, tokens, CalibrationQuotaReservation.costOf(calls)));
    }
  }

  /** Libera los hilos al apagar la aplicación. */
  @jakarta.annotation.PreDestroy
  void shutdown() {
    teams.close();
    evaluator.close();
  }
}
