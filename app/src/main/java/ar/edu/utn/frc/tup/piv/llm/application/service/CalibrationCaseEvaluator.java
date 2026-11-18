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
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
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
  /** Repeticiones por caso: se usa la mediana de las válidas. */
  private final int repetitions;
  /** Timeout de cada llamada al proveedor. */
  private final Duration callTimeout;
  /** Repeticiones de un caso que corren a la vez; 1 las evalúa en serie. */
  private final int parallel;
  /** Casos de la corrida que corren a la vez. */
  private final ParallelCases cases;
  /** Hilos virtuales de las repeticiones: no mantienen un pool ocioso y se
   * cierran con {@link #close()}. */
  private final ExecutorService workers = Executors.newThreadPerTaskExecutor(
      Thread.ofVirtual().name("calibration-repetition-", 0).factory());

  CalibrationCaseEvaluator(CalibrationProviderPort providerParam, CalibrationCredentialPort usageParam,
      ObjectMapper jsonParam, CalibrationInferencePolicy policyParam,
      CalibrationRepetitionProperties repetitionsParam, Duration callTimeoutParam) {
    this.provider = providerParam;
    this.usage = usageParam;
    this.json = jsonParam;
    this.policy = policyParam;
    this.repetitions = repetitionsParam.repetitions();
    this.callTimeout = callTimeoutParam;
    this.parallel = repetitionsParam.parallelRepetitions();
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

  /** Corta los casos y repeticiones que sigan en vuelo y libera los hilos. */
  void close() {
    cases.close();
    workers.shutdownNow();
  }

  /** Resultado de una repetición: la respuesta o la excepción que la cortó.
   * @param reply respuesta del proveedor, o nulo si falló
   * @param failure excepción de la llamada, o nulo si respondió */
  private record Attempt(CalibrationProviderReply reply, RuntimeException failure) { }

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
    CalibrationRunExecution execution = run.execution();
    CalibrationUsage measuredUsage = run.usage();
    UUID runId = slot.runId();
    int caseNumber = slot.caseNumber();
    int total = slot.total();
    List<Map<K, Integer>> valid = new ArrayList<>(repetitions);
    String fingerprint = null;
    CalibrationProviderReply lastReply = null;
    IllegalArgumentException lastInvalid = null;
    ProviderException lastProviderFailure = null;
    boolean lastAttemptInvalid = false;
    List<Attempt> attempts = attemptAll(run, prompt);
    for (int repetition = 0; repetition < attempts.size(); repetition++) {
      Attempt attempt = attempts.get(repetition);
      if (attempt.failure() != null) {
        if (attempt.failure() instanceof ProviderException failure) {
          lastProviderFailure = failure;
          lastAttemptInvalid = false;
          LOG.warn(
              "Repetición descartada por falla del proveedor en la corrida {}, caso {} de {}, repetición {} de {}: {}",
              runId, caseNumber, total, repetition + 1, repetitions, describeFailure(failure));
        }
        continue;
      }
      CalibrationProviderReply reply = attempt.reply();
      measuredUsage.record(reply);
      usage.recordUsage(
          execution.run().deployment().id(), "EVALUATION", reply.inputTokens(), reply.outputTokens());
      if (reply.providerFingerprint() != null) {
        fingerprint = reply.providerFingerprint();
      }
      lastReply = reply;
      try {
        valid.add(reply.parsed(() -> parser.apply(reply.text())));
      } catch (IllegalArgumentException invalid) {
        lastInvalid = invalid;
        lastAttemptInvalid = true;
        LOG.warn(
            "Repetición descartada por formato inválido en la corrida {}, caso {} de {}, repetición {} de {}: {}; {}",
            runId,
            caseNumber,
            total,
            repetition + 1,
            repetitions,
            ResponseShape.describe(json, reply.text()),
            reply.diagnostic());
      }
    }
    rethrowUnexpected(attempts);
    if (!valid.isEmpty()) {
      return new RepeatedScores<>(ScoreMedian.of(valid), fingerprint, null, keyNames(valid));
    }
    // Ninguna repetición sirve: el caso queda fallido con su última excepción.
    if (lastAttemptInvalid) {
      return RepeatedScores.failed(malformed(runId, caseNumber, total, lastReply.text(), lastInvalid));
    }
    return RepeatedScores.failed(lastProviderFailure);
  }

  /** Invoca las repeticiones de un caso, en serie o en paralelo según
   * `parallel-repetitions`. Los resultados quedan en orden de repetición y el
   * uso medido se acumula después, en el hilo de la corrida.
   * @param run ejecución, credencial y uso medido de la corrida
   * @param prompt prompt de evaluación del caso
   * @return un resultado por repetición hecha, en orden */
  private List<Attempt> attemptAll(EvaluationRun run, String prompt) {
    List<Attempt> attempts = new ArrayList<>(repetitions);
    if (parallel <= 1 || repetitions <= 1) {
      for (int repetition = 0; repetition < repetitions; repetition++) {
        Attempt attempt = attemptOf(run, prompt, repetition);
        attempts.add(attempt);
        if (attempt.failure() != null && !(attempt.failure() instanceof ProviderException)) {
          break;
        }
      }
      return attempts;
    }
    Semaphore permits = new Semaphore(parallel);
    List<Future<Attempt>> futures = new ArrayList<>(repetitions);
    for (int repetition = 0; repetition < repetitions; repetition++) {
      int number = repetition;
      // El contexto del hilo de la corrida (atribución, organización, trazas,
      // correlación física) se copia acá y se limpia al terminar la tarea.
      Supplier<Attempt> task = AiCallScope.propagate(() -> attemptOf(run, prompt, number));
      futures.add(workers.submit(() -> {
        permits.acquire();
        try {
          return task.get();
        } finally {
          permits.release();
        }
      }));
    }
    for (Future<Attempt> future : futures) {
      attempts.add(await(future, futures));
    }
    return attempts;
  }

  // Una falla que no es del proveedor corta la corrida, como en serie; se
  // relanza después de contabilizar las respuestas que sí llegaron.
  private static void rethrowUnexpected(List<Attempt> attempts) {
    for (Attempt attempt : attempts) {
      if (attempt.failure() != null && !(attempt.failure() instanceof ProviderException)) {
        throw attempt.failure();
      }
    }
  }

  private static Attempt await(Future<Attempt> future, List<Future<Attempt>> all) {
    try {
      return future.get();
    } catch (InterruptedException interrupted) {
      all.forEach(pending -> pending.cancel(true));
      Thread.currentThread().interrupt();
      throw new IllegalStateException("La corrida se interrumpió mientras evaluaba las repeticiones", interrupted);
    } catch (ExecutionException failed) {
      return new Attempt(null, new IllegalStateException("Falló una repetición de calibración", failed.getCause()));
    }
  }

  private Attempt attemptOf(EvaluationRun run, String prompt, int repetition) {
    try {
      return new Attempt(invokeWithinBudget(run, prompt, settingsForRepetition(run, repetition)), null);
    } catch (RuntimeException failure) {
      return new Attempt(null, failure);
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
