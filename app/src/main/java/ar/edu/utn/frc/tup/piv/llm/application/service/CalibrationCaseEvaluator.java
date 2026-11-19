package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibrationScope;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ScoreMedian;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Evalúa un caso de calibración contra el proveedor, con sus repeticiones, a
 * través del único gateway interno de IA. */
final class CalibrationCaseEvaluator {
  /** Código de la falla sintética que cierra los casos que no se pudieron
   * invocar por el tope de tiempo de la corrida. */
  static final String FAILURE_TIME_BUDGET_EXCEEDED = "CALIBRATION_TIME_BUDGET_EXCEEDED";
  /** Logger para fallas de ejecución de una corrida. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationCaseEvaluator.class);
  /** Puerto cohesivo de invocación y capacidades para calibración. */
  private final CalibrationProviderPort provider;
  /** Registro de uso y consumo del deployment. */
  private final CalibrationCredentialPort usage;
  /** Mapper Jackson, para describir la forma de una respuesta inválida. */
  private final ObjectMapper json;
  /** Política de settings de inferencia, capability-driven. */
  private final CalibrationInferencePolicy policy;
  /** Regla de puntuación de cada caso: escalonada o fija. */
  private final StagedScoringRule rule;
  /** Timeout de cada llamada al proveedor. */
  private final Duration callTimeout;
  /** Ejecuta la regla: hilos virtuales, tope de simultaneidad y corte. */
  private final StagedRepetitionRunner runner;
  /** Casos de la corrida que corren a la vez. */
  private final ParallelCases cases;

  CalibrationCaseEvaluator(CalibrationProviderPort providerParam, CalibrationCredentialPort usageParam,
      ObjectMapper jsonParam, CalibrationInferencePolicy policyParam,
      CalibrationRepetitionProperties repetitionsParam, Duration callTimeoutParam) {
    this.provider = providerParam;
    this.usage = usageParam;
    this.json = jsonParam;
    this.policy = policyParam;
    this.rule = policyParam.isStaged() ? policyParam.scoringRule()
        : StagedScoringRule.fixed(repetitionsParam.repetitions(), repetitionsParam.unstableSpread());
    this.callTimeout = callTimeoutParam;
    this.runner = new StagedRepetitionRunner(repetitionsParam.parallelRepetitions(),
        failure -> !(failure instanceof ProviderException));
    this.cases = new ParallelCases(repetitionsParam.parallelCases());
  }

  /** Arranca la evaluación de los casos de la corrida (ver {@link ParallelCases}).
   * @param count cantidad de casos
   * @param evaluate evalúa el caso de esa posición
   * @param <T> resultado de un caso
   * @return resultados por posición */
  <T> ParallelCases.Results<T> startCases(int count, java.util.function.IntFunction<T> evaluate) {
    return cases.start(count, evaluate);
  }

  /** @return llamadas de A en el peor caso de la regla de repeticiones */
  int maxCalls() {
    return rule.maxCalls();
  }

  /** Una llamada de B o del árbitro, con su modelo y el mismo perfil.
   * @param run ejecución y uso medido de la corrida
   * @param member miembro que responde
   * @param prompt prompt completo
   * @param call número de llamada del caso, que se suma a la semilla
   * @param role B o el árbitro: define el razonamiento y el tope con que se lo llama
   * @return respuesta del proveedor */
  CalibrationProviderReply invokeMember(EvaluationRun run, CalibrationTeam.Member member, String prompt,
      int call, CalibrationInferencePolicy.TeamMember role) {
    CalibrationUsage measuredUsage = run.usage();
    if (measuredUsage.budgetSpent()) {
      throw new ProviderException(FAILURE_TIME_BUDGET_EXCEEDED,
          "La corrida superó el tope de tiempo y no se invocó más al proveedor", null,
          ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    }
    measuredUsage.startInvocation();
    var settings = policy.resolveMember(member.capabilities(), seedOf(run.execution()) + call, role);
    Supplier<CalibrationProviderReply> invoke = () -> AiCallScope.with(
        new AiCallAttribution(AiCallDomain.PLATFORM, run.execution().courseId(), null), () -> provider.invoke(
        member.deploymentId(), member.credential(),
        new CalibrationProviderInvocation(member.modelId(), prompt, settings.settings(), callTimeout,
            measuredUsage.deadline())));
    CalibrationProviderReply reply = run.teacherRun() == null ? invoke.get()
        : TeacherKeyCalibrationScope.with(run.teacherRun(), invoke);
    measuredUsage.record(reply);
    measuredUsage.memberFingerprint(member.deploymentId(), reply.providerFingerprint());
    usage.recordUsage(member.deploymentId(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
    return reply;
  }

  /** Corta los casos y repeticiones que sigan en vuelo y libera los hilos. */
  void close() {
    cases.close();
    runner.close();
  }

  /** Respuesta de una repetición ya interpretada.
   * @param reply respuesta del proveedor
   * @param scores notas que salen de ella, o nulo si no se pudieron interpretar
   * @param invalid por qué no se pudieron interpretar, o nulo si se pudo
   * @param detail lo demás que trae la respuesta (la evaluación del equipo), o nulo
   * @param <K> tipo de la clave de dimensión */
  private record Parsed<K>(CalibrationProviderReply reply, Map<K, Integer> scores, IllegalArgumentException invalid,
      Object detail) { }

  /** Lo que se lee de una respuesta: las notas y, si la respuesta trae más
   * (nivel y cita del equipo), ese detalle.
   * @param scores notas por clave
   * @param detail lo demás que trae la respuesta, o nulo
   * @param <K> tipo de la clave de dimensión */
  private record Reading<K>(Map<K, Integer> scores, Object detail) { }

  /** Caso evaluado por A con el formato del equipo: las notas finales de la
   * regla y la lectura completa de cada repetición válida.
   * @param scores notas finales del caso, o el caso fallido
   * @param readings evaluación completa de cada repetición válida, en orden */
  record TeamRepeated(RepeatedScores<String> scores, List<TeamEvaluation> readings) { }

  /** Lo que comparten todos los casos de una corrida al evaluarse.
   * @param execution datos de la corrida
   * @param credential credencial activa del deployment
   * @param settings settings resueltos con la semilla base de la corrida
   * @param usage acumulador del uso medido y del tope de tiempo
   * @param teacherRun corrida pagada con la key de un docente, o nulo */
  record EvaluationRun(CalibrationRunExecution execution, CalibrationCredential credential,
      CalibrationInferencePolicy.EffectiveSettings settings, CalibrationUsage usage,
      TeacherKeyCalibrationScope.Run teacherRun) {

    /** Corrida pagada por la organización.
     * @param runData datos de la corrida
     * @param activeCredential credencial activa del deployment
     * @param baseSettings settings resueltos con la semilla base
     * @param measured acumulador del uso medido */
    EvaluationRun(CalibrationRunExecution runData, CalibrationCredential activeCredential,
        CalibrationInferencePolicy.EffectiveSettings baseSettings, CalibrationUsage measured) {
      this(runData, activeCredential, baseSettings, measured, null);
    }
  }

  /** Caso que no tiene ninguna repetición válida.
   * @param caseNumber número del caso, desde 1
   * @param failure última excepción del caso */
  record CaseFailure(int caseNumber, RuntimeException failure) { }

  /** Posición de un caso dentro de su corrida.
   * @param runId corrida a la que pertenece el caso
   * @param caseNumber número del caso dentro de la corrida, desde 1
   * @param total cantidad de casos de la corrida */
  record CaseSlot(UUID runId, int caseNumber, int total) { }

  /** @param median nota final del caso por clave, o nulo si falló
   * @param fingerprint fingerprint de la última respuesta que lo trae, o nulo
   * @param failure última excepción si ninguna repetición fue válida, o nulo
   * @param repetitions repeticiones válidas por nombre, o nulo si no hay
   * @param <K> tipo de la clave de dimensión */
  record RepeatedScores<K>(Map<K, Integer> median, String fingerprint, RuntimeException failure,
      List<Map<String, Integer>> repetitions) {

    /** @param failure última excepción del caso
     * @param <K> tipo de la clave de dimensión
     * @return caso sin repeticiones válidas */
    static <K> RepeatedScores<K> failed(RuntimeException failure) {
      return new RepeatedScores<>(null, null, failure, List.of());
    }

    /** Caso reutilizado de la corrida original: no hubo llamadas al proveedor.
     * @param median notas finales del modelo
     * @param repetitions repeticiones guardadas, o nulo si no las tiene
     * @param <K> tipo de la clave de dimensión
     * @return caso con sus notas ya guardadas */
    static <K> RepeatedScores<K> reused(Map<K, Integer> median, List<Map<String, Integer>> repetitions) {
      return new RepeatedScores<>(median, null, null, repetitions);
    }

    /** @return true si el caso no tiene ninguna repetición válida */
    boolean failed() {
      return failure != null;
    }
  }

  /** @param execution corrida
   * @return semilla base de la corrida, o 0 si no tiene */
  static long seedOf(CalibrationRunExecution execution) {
    return execution.inference().seed() == null ? 0L : execution.inference().seed();
  }

  // Evalúa un caso varias veces con semillas distintas (mediana de las
  // válidas); si todas fallan devuelve la última excepción, sin lanzarla.
  /** @param slot corrida, número del caso desde 1 y cantidad de casos
   * @param run ejecución, credencial, settings y uso medido de la corrida
   * @param prompt prompt de evaluación del caso
   * @param parser convierte la respuesta cruda en notas por clave
   * @param <K> tipo de la clave de dimensión
   * @return mediana de las repeticiones válidas, o el caso fallido */
  <K> RepeatedScores<K> repeatCase(
      CaseSlot slot,
      EvaluationRun run,
      String prompt,
      Function<String, Map<K, Integer>> parser) {
    return repeat(slot, run, prompt, text -> new Reading<>(parser.apply(text), null)).scores();
  }

  /** Como {@link #repeatCase} pero con el formato del equipo (con cita).
   * @param slot corrida, número del caso desde 1 y cantidad de casos
   * @param run ejecución, credencial, settings y uso medido de la corrida
   * @param prompt prompt del equipo del caso
   * @param parser convierte la respuesta cruda en la evaluación del equipo
   * @return las notas finales y las evaluaciones de cada repetición válida */
  TeamRepeated repeatTeamCase(
      CaseSlot slot, EvaluationRun run, String prompt, Function<String, TeamEvaluation> parser) {
    var result = repeat(slot, run, prompt, text -> {
      TeamEvaluation evaluation = parser.apply(text);
      Map<String, Integer> scores = new java.util.LinkedHashMap<>();
      evaluation.verdicts().forEach((key, verdict) -> scores.put(key, verdict.score()));
      return new Reading<>(scores, evaluation);
    });
    return new TeamRepeated(result.scores(),
        result.details().stream().map(TeamEvaluation.class::cast).toList());
  }

  private record Repeated<K>(RepeatedScores<K> scores, List<Object> details) { }

  private <K> Repeated<K> repeat(
      CaseSlot slot,
      EvaluationRun run,
      String prompt,
      Function<String, Reading<K>> parser) {
    CalibrationRunExecution execution = run.execution();
    CalibrationUsage measuredUsage = run.usage();
    UUID runId = slot.runId();
    int caseNumber = slot.caseNumber();
    int total = slot.total();
    List<Map<K, Integer>> valid = new ArrayList<>(rule.maxCalls());
    List<Object> details = new ArrayList<>(rule.maxCalls());
    String fingerprint = null;
    CalibrationProviderReply lastReply = null;
    IllegalArgumentException lastInvalid = null;
    ProviderException lastProviderFailure = null;
    boolean lastAttemptInvalid = false;
    StagedRepetitionRunner.Execution<Parsed<K>> staged =
        runner.run(rule, number -> attemptOf(run, prompt, number, parser));
    List<StagedRepetitionRunner.Call<Parsed<K>>> attempts = staged.calls();
    for (int repetition = 0; repetition < attempts.size(); repetition++) {
      StagedRepetitionRunner.Call<Parsed<K>> attempt = attempts.get(repetition);
      if (attempt.failure() != null) {
        if (attempt.failure() instanceof ProviderException failure) {
          lastProviderFailure = failure;
          lastAttemptInvalid = false;
          LOG.warn(
              "Repetición descartada por falla del proveedor en la corrida {}, caso {} de {}, repetición {} de {}: {}",
              runId, caseNumber, total, repetition + 1, rule.maxCalls(), describeFailure(failure));
        }
        continue;
      }
      Parsed<K> parsed = attempt.value();
      CalibrationProviderReply reply = parsed.reply();
      measuredUsage.record(reply);
      usage.recordUsage(
          execution.run().deployment().id(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
      fingerprint = latest(fingerprint, reply.providerFingerprint());
      lastReply = reply;
      if (parsed.invalid() == null) {
        valid.add(parsed.scores());
        details.add(parsed.detail());
      } else {
        lastInvalid = parsed.invalid();
        lastAttemptInvalid = true;
        LOG.warn(
            "Repetición descartada por formato inválido en la corrida {}, caso {} de {}, repetición {} de {}: {}; {}",
            runId,
            caseNumber,
            total,
            repetition + 1,
            rule.maxCalls(),
            ResponseShape.describe(json, reply.text()),
            reply.diagnostic());
      }
    }
    if (staged.fatalFailure() != null) {
      // Una falla que no es del proveedor corta la corrida; se relanza
      // después de contabilizar las respuestas que sí llegaron.
      throw staged.fatalFailure();
    }
    // Insufficient: con escalón, menos de 2 válidas no alcanzan y el caso
    // queda fallido como si no hubiera ninguna.
    if (!valid.isEmpty() && !(staged.decision() instanceof StagedScoringDecision.Insufficient)) {
      return new Repeated<>(new RepeatedScores<>(ScoreMedian.of(valid), fingerprint, null, keyNames(valid)),
          details);
    }
    // Ninguna repetición sirve: el caso queda fallido con su última excepción.
    if (lastAttemptInvalid) {
      return new Repeated<>(
          RepeatedScores.failed(malformed(runId, caseNumber, total, lastReply.text(), lastInvalid)), List.of());
    }
    return new Repeated<>(RepeatedScores.failed(lastProviderFailure), List.of());
  }

  private static String latest(String current, String candidate) {
    return candidate == null ? current : candidate;
  }

  // Una llamada del caso: invoca e interpreta la respuesta, para que la regla
  // sepa si la repetición es válida (el uso se acumula después, en el hilo de
  // la corrida). `repetition` es el número de llamada, desde 0.
  private <K> StagedRepetitionRunner.Call<Parsed<K>> attemptOf(EvaluationRun run, String prompt, int repetition,
      Function<String, Reading<K>> parser) {
    CalibrationProviderReply reply;
    try {
      reply = invokeWithinBudget(run, prompt, settingsForRepetition(run, repetition));
    } catch (RuntimeException failure) {
      return StagedRepetitionRunner.Call.failed(failure);
    }
    try {
      Reading<K> reading = reply.parsed(() -> parser.apply(reply.text()));
      return StagedRepetitionRunner.Call.valid(new Parsed<>(reply, reading.scores(), null, reading.detail()),
          new StagedScoringRule.Repetition(namedScores(reading.scores()), null));
    } catch (IllegalArgumentException invalid) {
      return StagedRepetitionRunner.Call.invalid(new Parsed<>(reply, null, invalid, null));
    }
  }

  /** Registra un caso fallido con su número y su última excepción, sin prompts
   * ni respuestas.
   * @param slot posición del caso en la corrida
   * @param failure última excepción del caso
   * @return el caso fallido */
  static CaseFailure caseFailed(CaseSlot slot, RuntimeException failure) {
    LOG.warn("Caso {} de {} sin respuesta válida en la corrida {}: {}", slot.caseNumber(), slot.total(),
        slot.runId(), describeFailure(failure));
    return new CaseFailure(slot.caseNumber(), failure);
  }

  /** Cierra la corrida si quedó algún caso sin respuesta válida: no se calcula
   * ni publica veredicto, y la corrida falla con la excepción del primer caso
   * fallido, para que se le asigne el código de siempre.
   * @param total cantidad de casos de la corrida
   * @param failed casos sin respuesta válida, en orden
   * @throws RuntimeException la excepción del primer caso fallido, si lo hay */
  static void failIfCasesUnresolved(int total, List<CaseFailure> failed) {
    if (failed.isEmpty()) {
      return;
    }
    LOG.warn("{} de {} casos sin respuesta válida: {}", failed.size(), total,
        failed.stream().map(CaseFailure::caseNumber).toList());
    throw failed.get(0).failure();
  }

  /** Invoca al proveedor; si el tope de tiempo ya se superó falla por timeout.
   * @param run ejecución, credencial y uso medido de la corrida
   * @param prompt prompt de evaluación del caso
   * @param settings settings de la repetición
   * @return respuesta del proveedor */
  private CalibrationProviderReply invokeWithinBudget(
      EvaluationRun run,
      String prompt,
      CalibrationInferencePolicy.EffectiveSettings settings) {
    CalibrationUsage measuredUsage = run.usage();
    if (measuredUsage.budgetSpent()) {
      throw new ProviderException(FAILURE_TIME_BUDGET_EXCEEDED,
          "La corrida superó el tope de tiempo y no se invocó más al proveedor", null,
          ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    }
    measuredUsage.startInvocation();
    return invokeCase(run, prompt, settings);
  }

  private CalibrationProviderReply invokeCase(
      EvaluationRun run,
      String prompt,
      CalibrationInferencePolicy.EffectiveSettings settings) {
    CalibrationRunExecution execution = run.execution();
    CalibrationCredential credential = run.credential();
    Supplier<CalibrationProviderReply> call = () -> AiCallScope.with(
        new AiCallAttribution(AiCallDomain.PLATFORM, execution.courseId(), null), () -> provider.invoke(
        execution.run().deployment().id(),
        credential,
        new CalibrationProviderInvocation(execution.run().deployment().modelId(), prompt,
            settings.settings(), callTimeout, run.usage().deadline())));
    // C13: la key del docente se admite solo para las llamadas de esta corrida,
    // también desde los hilos de las repeticiones en paralelo.
    return run.teacherRun() == null ? call.get() : TeacherKeyCalibrationScope.with(run.teacherRun(), call);
  }

  /** Describe una falla con datos seguros: código y categoría del proveedor, o
   * el tipo de la excepción. Nunca el mensaje ni el prompt.
   * @param failure falla a describir
   * @return descripción segura para el log */
  private static String describeFailure(RuntimeException failure) {
    if (failure instanceof ProviderException providerFailure) {
      return "código=" + providerFailure.code() + ", categoría=" + providerFailure.metadata().category()
          + (providerFailure.metadata().httpStatus() == null ? ""
              : ", HTTP=" + providerFailure.metadata().httpStatus());
    }
    return failure.getClass().getSimpleName();
  }

  /** Settings de una repetición: misma política y capacidades que la corrida,
   * con la semilla base más el número de repetición.
   * @param run corrida, de la que salen la semilla base y los settings
   * @param repetition número de repetición, desde 0
   * @return settings con la semilla de esa repetición */
  private CalibrationInferencePolicy.EffectiveSettings settingsForRepetition(EvaluationRun run, int repetition) {
    return policy.resolve(run.settings().capabilities(), seedOf(run.execution()) + repetition);
  }

  /** Pasa las repeticiones a claves de texto, tal como se guardan.
   * @param repetitions repeticiones válidas por clave
   * @param <K> tipo de la clave de dimensión
   * @return repeticiones con la clave como texto */
  private static <K> List<Map<String, Integer>> keyNames(List<Map<K, Integer>> repetitions) {
    List<Map<String, Integer>> named = new ArrayList<>(repetitions.size());
    for (Map<K, Integer> repetition : repetitions) {
      named.add(namedScores(repetition));
    }
    return named;
  }

  private static <K> Map<String, Integer> namedScores(Map<K, Integer> repetition) {
    Map<String, Integer> byName = new java.util.LinkedHashMap<>();
    repetition.forEach((key, score) ->
        byName.put(key instanceof Dimension dimension ? dimension.name() : String.valueOf(key), score));
    return byName;
  }

  // Registra la forma (no el contenido) de una respuesta inválida y arma la
  // excepción con el caso que falló. La respuesta cruda nunca se registra.
  private MalformedCaseResponseException malformed(
      UUID runId, int caseNumber, int total, String raw, IllegalArgumentException cause) {
    LOG.warn(
        "Respuesta con formato inválido en la corrida {}, caso {} de {}: {}",
        runId,
        caseNumber,
        total,
        ResponseShape.describe(json, raw));
    return new MalformedCaseResponseException(caseNumber, total, cause);
  }
}
