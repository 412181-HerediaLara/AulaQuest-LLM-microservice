package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingReasonScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.Function;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayFailureSignal;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Conecta la frontera física real sin cargos
 * ni una autoridad presupuestaria nueva. */
@Component
public final class GatewayPhysicalAccounting {
  /** Cota compartida con el recuperador de pendientes físicos. */
  private static final Duration MAX_PENDING = Duration.ofMinutes(5);
  /** Puerto canónico compartido con el núcleo económico. */
  private final PhysicalAttemptPort physical;
  /** Solo precios explícitos con origen auditable. */
  private final AiModelPricePort prices;
  /** Fallos de durabilidad, separados del resultado del proveedor. */
  private final EconomicTelemetry telemetry;
  /** Opt-in técnico; no activa liquidación de saldo. */
  private final boolean observationActive;
  /** Consulta contextual, fuera de las transacciones de autorización. */
  private final CourseAiModePort courseModes;
  /** Precios/cotas del modo por costo; no se consulta fuera de ese modo. */
  private final ProviderCostQuotes costQuotes;
  /** Organización del llamador, o {@code null} si no hay fuente. */
  private final OrganizationScopeContext organizations;

  /** @param physicalParam registro canónico
   * @param pricesParam snapshots vigentes
   * @param telemetryParam diagnóstico económico
   * @param enabledParam observación opt-in */
  public GatewayPhysicalAccounting(PhysicalAttemptPort physicalParam, AiModelPricePort pricesParam,
      EconomicTelemetry telemetryParam, boolean enabledParam) {
    this(physicalParam, pricesParam, telemetryParam, enabledParam, null);
  }

  /** @param physicalParam registro canónico
   * @param pricesParam precios
   * @param telemetryParam diagnóstico
   * @param enabledParam observación opt-in
   * @param modesParam modo de la cohorte */
  public GatewayPhysicalAccounting(PhysicalAttemptPort physicalParam, AiModelPricePort pricesParam,
      EconomicTelemetry telemetryParam,
      @Value("${llm.gateway.economy.observation-enabled:false}") boolean enabledParam, CourseAiModePort modesParam) {
    this(physicalParam, pricesParam, telemetryParam, enabledParam, modesParam, null);
  }

  /** @param physicalParam registro único
   * @param pricesParam catálogo
   * @param telemetryParam observación
   * @param enabledParam observación durable
   * @param modesParam modo de cohorte
   * @param quotesParam cotización de admisión */
  public GatewayPhysicalAccounting(PhysicalAttemptPort physicalParam, AiModelPricePort pricesParam,
      EconomicTelemetry telemetryParam, boolean enabledParam, CourseAiModePort modesParam,
      ProviderCostQuotes quotesParam) {
    this(physicalParam, pricesParam, telemetryParam, enabledParam, modesParam, quotesParam, null);
  }

  // Constructor que usa Spring: suma la organización del llamador. Es de paquete
  // para no exceder los parámetros públicos.
  @Autowired
  GatewayPhysicalAccounting(PhysicalAttemptPort physicalParam, AiModelPricePort pricesParam,
      EconomicTelemetry telemetryParam,
      @Value("${llm.gateway.economy.observation-enabled:false}") boolean enabledParam,
      CourseAiModePort modesParam, ProviderCostQuotes quotesParam, OrganizationScopeContext organizationsParam) {
    physical = physicalParam;
    prices = pricesParam;
    telemetry = telemetryParam;
    observationActive = enabledParam;
    courseModes = modesParam;
    costQuotes = quotesParam;
    organizations = organizationsParam;
  }

  /** @return habilitación técnica, independiente de charging-enabled */
  public boolean enabled() {
    return observationActive;
  }

  /** @param <T> respuesta, conservando el perfil de resiliencia
   * @param function función
   * @param attribution contexto del llamador
   * @param timeout timeout efectivo
   * @param body ejecución y validación existentes
   * @return resultado */
  public <T> T execute(ModelFunction function, AiCallAttribution attribution, Duration timeout, Function<Session, T> body) {
    if (!observationActive) {
      return body.apply(null);
    }
    var effective = attribution.equals(AiCallAttribution.NONE) ? AiCallScope.current() : attribution;
    var current = session(function, effective, timeout);
    return GatewayPhysicalScope.attempt(current, () -> {
      try {
        return AiCallScope.with(effective, () -> body.apply(current));
      } catch (RuntimeException failure) {
        finishFailure(current, failure);
        throw failure;
      }
    });
  }

  private static void finishFailure(Session session, RuntimeException failure) {
    var signal = GatewayFailureSignal.from(failure).signal();
    var outcome = signal == Signal.ATTEMPT_TIMEOUT || signal == Signal.DEADLINE_EXHAUSTED
        ? PhysicalEvidence.Outcome.TIMEOUT
        : signal == Signal.INVALID_RESPONSE ? PhysicalEvidence.Outcome.INVALID : PhysicalEvidence.Outcome.UNKNOWN;
    session.notDispatched(signal);
    session.finish(outcome);
  }

  /** Cierra evidencia solo cuando existe una sesión durable.
   * @param session sesión opcional del recorrido
   * @param outcome resultado del Gateway */
  public static void finish(Session session, PhysicalEvidence.Outcome outcome) {
    if (session != null) {
      session.finish(outcome);
    }
  }

  /** Crea una sesión por intento explícito; no escribe antes de resolver secretos.
   * @param function función real
   * @param attribution atribución del llamador
   * @param timeout plazo existente
   * @return sesión nueva */
  public Session session(ModelFunction function, AiCallAttribution attribution, Duration timeout) {
    var operation = GatewayPhysicalScope.currentOperation();
    if (!observationActive || operation == null) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
    var trace = trace();
    var root = new PhysicalAttemptPort.Operation(operation.id(), function, attribution, trace);
    if (operation.logical() != null && (operation.logical().command().function() != function
        || !operation.logical().command().attribution().equals(attribution))) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    return new Session(root, operation.sequence().incrementAndGet(), timeout, operation.logical());
  }

  private static LogicalOperation.Trace trace() {
    try {
      return new LogicalOperation.Trace(MDC.get(TraceContext.REQUEST_ID_MDC_KEY), MDC.get(TraceContext.TRACEPARENT_MDC_KEY));
    } catch (IllegalArgumentException missing) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION, missing);
    }
  }

  /** Estado compartido entre llamador y worker, sin guardar prompts o secretos. */
  public final class Session {
    /** Operación de todos los candidatos. */
    private final PhysicalAttemptPort.Operation operation;
    /** Identidad fijada antes de cualquier intento de escritura. */
    private final UUID id = UUID.randomUUID();
    /** Secuencia técnica, no cantidad de requests internos de un SDK. */
    private final int sequence;
    /** Inicio monotónico de este intento del Gateway. */
    private final long started = System.nanoTime();
    /** Deadline monotónico para impedir un despacho tardío después del timeout. */
    private final Duration timeout;
    /** Snapshot fijado al preparar el despacho. */
    private EconomicLedgerPort.Attempt prepared;
    /** Uso más confiable recibido. */
    private TokenUsage usage = TokenUsage.unknown();
    /** El llamador cerró su espera, aunque el proveedor pueda continuar. */
    private boolean callerFinished;
    /** Una observación métrica por despacho; refinamientos viven en SQL. */
    private boolean metricRecorded;
    /** Una estimación no liquida un intento cotizado por contexto. */
    private boolean requireReportedUsage;
    /** Capacidad lógica explícita o null en observación. */
    private final GatewayLogicalSession logical;
    /** Capacidad capturada antes de cruzar hilos, independiente de la función. */
    private final ProviderCostSession providerCost = ProviderCostScope.current();
    /** Capturada acá: el contexto no cruza al worker que prepara el despacho. */
    private final UUID organization = organizations == null ? null : organizations.organizationId().orElse(null);
    /** Por dónde sale la llamada; se lee en el hilo del llamador. */
    private final String routingReason = RoutingReasonScope.current().map(Enum::name).orElse(null);

    private Session(PhysicalAttemptPort.Operation operationParam, int sequenceParam, Duration timeoutParam,
        GatewayLogicalSession logicalParam) {
      operation = operationParam;
      sequence = sequenceParam;
      timeout = timeoutParam;
      logical = logicalParam;
    }

    /** Autoriza una entrada al adapter tras resolver y validar la credencial.
     * @param target destino realmente resuelto */
    public synchronized void prepare(EconomicLedgerPort.Target target) {
      prepare(target, null);
    }

    /** @param target destino realmente validado
     * @param bounds cotas del payload; requeridas solo en PROVIDER_COST */
    public synchronized void prepare(EconomicLedgerPort.Target target, ProviderCostQuotes.DispatchBounds bounds) {
      if (callerFinished || prepared != null || elapsed().compareTo(timeout) >= 0) {
        throw new EconomicFailure(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT);
      }
      Instant now = Instant.now();
      var price = durable(() -> prices.findSnapshot(target.provider(), target.model(), now)).orElse(null);
      var attempt = new EconomicLedgerPort.Attempt(id, sequence, target, price, courseMode(), routingReason);
      Duration left = timeout.minus(elapsed());
      if (left.isNegative() || left.isZero()) {
        throw new EconomicFailure(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT);
      }
      Duration pending = left.compareTo(MAX_PENDING) < 0 ? left : MAX_PENDING;
      boolean fresh = authorize(attempt, now.plus(pending), bounds);
      telemetry.authorization(fresh);
      if (!fresh) {
        throw new EconomicFailure(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT);
      }
      prepared = attempt;
      if (elapsed().compareTo(timeout) >= 0) {
        write(PhysicalEvidence.Outcome.UNKNOWN);
        throw new EconomicFailure(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT);
      }
    }

    private static boolean personalKey(EconomicLedgerPort.Target target) {
      return target.credential() != null && "STUDENT".equals(target.credential().scope());
    }

    private boolean authorize(EconomicLedgerPort.Attempt attempt, Instant deadline, ProviderCostQuotes.DispatchBounds bounds) {
      var request = new PhysicalAttemptPort.Request(operation, attempt, deadline, organization, routingReason);
      if (providerCost == null) {
        return durable(() -> logical == null ? physical.prepare(request) : logical.authorize(attempt));
      }
      try {
        if (costQuotes == null || logical != null) {
          throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
        }
        if (personalKey(attempt.target())) {
          // Solo la key propia del alumno (scope STUDENT) la paga su dueño: no hay
          // cotización ni reserva de créditos, solo el hecho físico del intento. La
          // key personal de un docente (scope USER) se cotiza y debita como el
          // sistema (5cdf75c25); en V2 puede respaldar un aporte a la bolsa.
          return durable(() -> providerCost.observeNonBillable(physical, request));
        }
        if (costQuotes.nonBillableLocal(attempt.target())) {
          // Hecho físico canónico, pero no una retención financiera con tarifa
          // ficticia.
          return durable(() -> providerCost.observeNonBillable(physical, request));
        }
        var quote = costQuotes.quote(attempt.target(), attempt.price(), bounds);
        requireReportedUsage = quote.requiresReportedUsage();
        return durable(() -> providerCost.authorize(request, quote.maximumUsd()));
      } catch (EconomicFailure failure) {
        providerCost.reject(failure);
        throw failure;
      }
    }

    /** Persiste uso antes de normalizar o validar la respuesta funcional.
     * @param reply respuesta del proveedor
     * @param estimatedInput estimación local explícita */
    public synchronized void reply(ProviderReply reply, int estimatedInput) {
      var reported = reply.reportedUsage();
      usage = reported.inputTokens() == null && reported.outputTokens() == null
          ? requireReportedUsage ? TokenUsage.unknown()
              : new TokenUsage(estimatedInput, GatewayUsageLog.estimateTokens(reply.text()), TokenUsage.Quality.ESTIMATED)
          : new TokenUsage(reported.inputTokens(), reported.outputTokens(), TokenUsage.Quality.REPORTED);
      var outcome = callerFinished ? PhysicalEvidence.Outcome.TIMEOUT : PhysicalEvidence.Outcome.UNKNOWN;
      write(outcome);
      observe(outcome);
    }

    /** Uso de embeddings: cero legado significa ausente y nunca cero reportado.
     * @param tokens tokens informados
     * @param estimatedInput estimación del lote */
    public synchronized void embeddings(int tokens, int estimatedInput) {
      usage = tokens > 0 ? new TokenUsage(tokens, 0, TokenUsage.Quality.REPORTED)
          : new TokenUsage(estimatedInput, 0, TokenUsage.Quality.ESTIMATED);
      var outcome = callerFinished ? PhysicalEvidence.Outcome.TIMEOUT : PhysicalEvidence.Outcome.UNKNOWN;
      write(outcome);
      observe(outcome);
    }

    /** Uso explícito de adapters sin ProviderReply; null no significa cero.
     * @param input tokens de entrada conocidos
     * @param output tokens de salida conocidos */
    public synchronized void reported(Integer input, Integer output) {
      usage = usage.refine(input == null && output == null ? TokenUsage.unknown()
          : new TokenUsage(input, output, TokenUsage.Quality.REPORTED));
      var outcome = callerFinished ? PhysicalEvidence.Outcome.TIMEOUT : PhysicalEvidence.Outcome.UNKNOWN;
      write(outcome);
      observe(outcome);
    }

    /** Conserva incertidumbre ante fallos posteriores al despacho.
     * @param outcome hecho técnico comprobado */
    public synchronized void failure(PhysicalEvidence.Outcome outcome) {
      if (prepared != null) {
        write(outcome);
        observe(outcome);
      }
    }

    private Boolean courseMode() {
      // Snapshot por intento: no congelar toda la cadena si el modo cambia en
      // failover.
      UUID course = operation.attribution().courseCohortId();
      if (course == null || courseModes == null) {
        return null;
      }
      CourseAiMode mode = courseModes.modeOf(course);
      return mode == CourseAiMode.AI_ENABLED ? Boolean.TRUE : mode == CourseAiMode.NO_AI ? Boolean.FALSE : null;
    }

    private void observe(PhysicalEvidence.Outcome outcome) {
      if (!metricRecorded && prepared != null) {
        metricRecorded = true;
        telemetry.physical(new PhysicalEvidence(outcome, usage, elapsed().toMillis()), prepared.price());
      }
    }

    /** Cierra el resultado que observa el Gateway, sin liberar ni cobrar saldo.
     * @param outcome respuesta validada, inválida o incierta */
    public synchronized void finish(PhysicalEvidence.Outcome outcome) {
      callerFinished = true;
      if (prepared != null) {
        write(outcome);
        observe(outcome);
        if (logical != null && outcome == PhysicalEvidence.Outcome.VALID) {
          logical.valid(id);
        }
      }
    }

    private void write(PhysicalEvidence.Outcome outcome) {
      var evidence = new PhysicalEvidence(outcome, usage, elapsed().toMillis());
      durableEvidence(() -> {
        physical.record(id, evidence);
        return null;
      });
    }

    private synchronized void notDispatched(Signal signal) {
      if (prepared == null) {
        org.slf4j.LoggerFactory.getLogger(GatewayPhysicalAccounting.class).info(
            "AI_GATEWAY_NOT_DISPATCHED operation={} attempt={} reason={}", operation.id(), id, signal);
      }
    }

    private Duration elapsed() {
      return Duration.ofNanos(Math.max(0, System.nanoTime() - started));
    }
  }

  private static RuntimeException persistenceFailure(RuntimeException failure) {
    return failure instanceof EconomicFailure ? failure
        : new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, failure);
  }

  private <T> T durable(Supplier<T> action) {
    try {
      T result = action.get();
      telemetry.persistence(false);
      return result;
    } catch (RuntimeException failure) {
      telemetry.persistence(true);
      throw persistenceFailure(failure);
    }
  }

  // Con el hilo interrumpido el driver corta el socket y se perdía la
  // evidencia ya despachada; también la de un éxito, que deja EXPOSED.
  // Toda escritura de evidencia corre sin el flag y lo restaura: demora
  // a lo sumo el timeout de la transacción del ledger (2 s). Las previas
  // al despacho siguen fallando y nunca autorizan un despacho cancelado.
  private <T> T durableEvidence(Supplier<T> action) {
    boolean interrupted = Thread.interrupted();
    try {
      return durable(action);
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }
}
