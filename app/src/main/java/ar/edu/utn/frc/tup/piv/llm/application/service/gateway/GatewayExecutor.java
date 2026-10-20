package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Decision;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Decorador único de toda llamada a un proveedor (EP-02·H03): presupuesto,
 * circuit breaker por proveedor, timeout, reintentos y registro de uso. {@code
 * ModelInvocationService}, {@code EmbeddingInvocationService} y el chat de
 * prueba del admin pasan por acá, así que la política es una sola y no hay
 * caminos que la esquiven. */
@Component
public class GatewayExecutor {
  /** Factor de conversión de nanosegundos a milisegundos para medir. */
  private static final long NANOS_PER_MILLI = 1_000_000;
  /** Política de reintentos/backoff/circuit breaker vigente. */
  private final GatewayPolicy policy;
  /** Presupuesto diario por función, consultado antes de cada llamada. */
  private final GatewayBudget budget;
  /** Registro de uso/costo/latencia de cada llamada al gateway. */
  private final GatewayUsageLog usageLog;
  /** Circuit breakers, uno por proveedor. */
  private final ProviderBreakers breakers;
  /** Límites de la operación TUTOR, independientes de los retries legacy. */
  private final GatewayProperties.Tutor tutorLimits;
  /** Observación física opt-in; nula en constructores de compatibilidad. */
  private GatewayPhysicalAccounting physicalAccounting;
  /** Reloj monotónico para operaciones TUTOR. */
  private final LongSupplier ticker;
  /** Guarda de IA por curso; nula en compatibilidad. */
  private CourseAiGuard guard;
  /** Si la guarda por curso está activa. */
  private boolean enforce = true;

  /** @param properties configuración del gateway (`llm.gateway.*`)
   * @param budgetParam presupuesto diario por función
   * @param usageLogParam registro de uso/costo/latencia */
  public GatewayExecutor(
      GatewayProperties properties, GatewayBudget budgetParam, GatewayUsageLog usageLogParam) {
    this(properties.policy(), budgetParam, usageLogParam,
        new ProviderBreakers(properties.policy()), properties.getTutor(), System::nanoTime);
  }

  /** @param properties configuración vigente
   * @param budgetParam autoridad presupuestaria existente
   * @param usageLogParam métricas compatibles
   * @param accountingParam observación física propia */
  public GatewayExecutor(GatewayProperties properties, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, GatewayPhysicalAccounting accountingParam) {
    this(properties, budgetParam, usageLogParam, accountingParam, null);
  }

  /** @param properties configuración vigente
   * @param budgetParam autoridad presupuestaria existente
   * @param usageLogParam métricas compatibles
   * @param accountingParam observación física propia
   * @param guardParam guarda de acceso a IA por curso
   * @param enforceParam si se activa la verificación por curso */
  @Autowired
  public GatewayExecutor(GatewayProperties properties, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, GatewayPhysicalAccounting accountingParam,
      CourseAiGuard guardParam,
      @Value("${llm.course-ai.enforce:true}") boolean enforceParam) {
    this(properties, budgetParam, usageLogParam, accountingParam, guardParam);
    this.enforce = enforceParam;
  }

  /** @param properties configuración vigente
   * @param budgetParam autoridad presupuestaria existente
   * @param usageLogParam métricas compatibles
   * @param accountingParam observación física propia
   * @param guardParam guarda de acceso a IA por curso */
  public GatewayExecutor(GatewayProperties properties, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, GatewayPhysicalAccounting accountingParam,
      CourseAiGuard guardParam) {
    this(properties, budgetParam, usageLogParam);
    this.physicalAccounting = accountingParam;
    this.guard = guardParam;
  }

  /** @param policyParam política de reintentos/backoff/circuit breaker
   * @param budgetParam presupuesto diario por función
   * @param usageLogParam registro de uso/costo/latencia */
  public GatewayExecutor(GatewayPolicy policyParam, GatewayBudget budgetParam, GatewayUsageLog usageLogParam) {
    this(policyParam, budgetParam, usageLogParam, new ProviderBreakers(policyParam));
  }

  /** @param policyParam política vigente
   * @param budgetParam presupuesto de función
   * @param usageLogParam registro de uso
   * @param breakersParam breakers compartidos por este executor */
  GatewayExecutor(GatewayPolicy policyParam, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, ProviderBreakers breakersParam) {
    this(policyParam, budgetParam, usageLogParam, breakersParam,
        new GatewayProperties.Tutor(), System::nanoTime);
  }

  /** @param policyParam política vigente
   * @param budgetParam presupuesto de función
   * @param usageLogParam registro de uso
   * @param guardParam guarda de acceso a IA por curso */
  public GatewayExecutor(GatewayPolicy policyParam, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, CourseAiGuard guardParam) {
    this(policyParam, budgetParam, usageLogParam, new ProviderBreakers(policyParam), guardParam, true);
  }

  /** @param policyParam política vigente
   * @param budgetParam presupuesto de función
   * @param usageLogParam registro de uso
   * @param guardParam guarda de acceso a IA por curso
   * @param enforceParam si se activa la verificación por curso */
  public GatewayExecutor(GatewayPolicy policyParam, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, CourseAiGuard guardParam, boolean enforceParam) {
    this(policyParam, budgetParam, usageLogParam, new ProviderBreakers(policyParam), guardParam, enforceParam);
  }

  /** @param policyParam política vigente
   * @param budgetParam presupuesto de función
   * @param usageLogParam registro de uso
   * @param breakersParam breakers compartidos por este executor
   * @param guardParam guarda de acceso a IA por curso */
  public GatewayExecutor(GatewayPolicy policyParam, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, ProviderBreakers breakersParam,
      CourseAiGuard guardParam) {
    this(policyParam, budgetParam, usageLogParam, breakersParam, guardParam, true);
  }

  /** @param policyParam política vigente
   * @param budgetParam presupuesto de función
   * @param usageLogParam registro de uso
   * @param breakersParam breakers compartidos por este executor
   * @param guardParam guarda de acceso a IA por curso
   * @param enforceParam si se activa la verificación por curso */
  public GatewayExecutor(GatewayPolicy policyParam, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, ProviderBreakers breakersParam,
      CourseAiGuard guardParam, boolean enforceParam) {
    this(policyParam, budgetParam, usageLogParam, breakersParam);
    this.guard = guardParam;
    this.enforce = enforceParam;
  }

  GatewayExecutor(GatewayPolicy policyParam, GatewayBudget budgetParam,
      GatewayUsageLog usageLogParam, ProviderBreakers breakersParam,
      GatewayProperties.Tutor tutorLimitsParam, LongSupplier tickerParam) {
    this.policy = policyParam;
    this.budget = budgetParam;
    this.usageLog = usageLogParam;
    this.breakers = breakersParam;
    this.tutorLimits = tutorLimitsParam;
    this.ticker = tickerParam;
  }

  /** Abre el plazo antes de resolver la configuración de la función.
   * @param total límite temporal ya configurado por el llamador
   * @return contexto reutilizable por todos los candidatos */
  public TutorOperation startTutorOperation(Duration total) {
    return new TutorOperation(total, tutorLimits.getMaxCandidates(), tutorLimits.getMaxAttempts(), ticker);
  }

  /** Sin reintentos, breaker ni presupuesto efectivo: comportamiento previo a
   * H03.
   * @return instancia con política, presupuesto y usage log */
  public static GatewayExecutor disabled() {
    return new GatewayExecutor(
        GatewayPolicy.disabled(), new GatewayBudget(), new GatewayUsageLog());
  }

  /** Estado del breaker de un proveedor, sin crearlo ni pedir permiso.
   * @param provider proveedor, tal como se pasa en el {@link Target}
   * @return el estado, o vacío si no hay breaker (deshabilitado o sin uso) */
  public Optional<CircuitBreaker.State> breakerState(String provider) {
    return breakers.stateOf(provider);
  }

  /** Destino lógico y proveedor de una llamada.
   * @param function función solicitada
   * @param provider proveedor destino
   * @param model modelo destino
   * @param credentialId key con la que se llama, o {@code null} si no se conoce */
  public record Target(ModelFunction function, String provider, String model, UUID credentialId) {
    /** Sin key conocida: el breaker y el registro quedan por proveedor, como antes.
     * @param functionParam función solicitada
     * @param providerParam proveedor destino
     * @param modelParam modelo destino */
    public Target(ModelFunction functionParam, String providerParam, String modelParam) {
      this(functionParam, providerParam, modelParam, null);
    }

    /** HU 10086: un fusible por key, no por tipo de proveedor. Antes todas las
     * keys OpenAI compatibles compartían uno, y un curso con una key rota
     * dejaba sin tutor a los demás. Sin key conocida se mantiene el fusible por
     * proveedor.
     * @return la clave del breaker de esta llamada */
    public String breakerKey() {
      String normalized = provider == null ? "" : provider.toLowerCase(java.util.Locale.ROOT);
      return credentialId == null ? normalized : normalized + ":" + credentialId;
    }
  }

  /** Callbacks de invocación, uso y validación.
   * @param <T> tipo del resultado
   * @param call invocación al proveedor
   * @param usage extracción del uso reportado
   * @param validator validación de respuesta */
  public record Callbacks<T>(
      Supplier<T> call, Function<T, int[]> usage, Consumer<T> validator) { }

  /** Parámetros de ejecución y validación.
   * @param <T> tipo del resultado
   * @param inputTokens tokens de entrada
   * @param timeout límite de tiempo
   * @param callbacks callbacks de invocación y validación
   * @param timedCall invocación con timeout efectivo */
  public record Execution<T>(int inputTokens, Duration timeout, Callbacks<T> callbacks,
      Function<Duration, T> timedCall) {
    /** Constructor compatible para consumidores sin deadline agregado.
     * @param inputTokensParam tokens de entrada
     * @param timeoutParam timeout configurado
     * @param callbacksParam callbacks de invocación */
    public Execution(int inputTokensParam, Duration timeoutParam, Callbacks<T> callbacksParam) {
      this(inputTokensParam, timeoutParam, callbacksParam, null);
    }
  }

  /** Política de errores y reintentos.
   * @param timeoutMessage mensaje de timeout
   * @param failureMessage mensaje de fallo
   * @param timeoutFactory excepción de timeout
   * @param retry si admite reintento */
  public record FailurePolicy(
      String timeoutMessage,
      String failureMessage,
      Function<String, RuntimeException> timeoutFactory,
      boolean retry) { }

  /** Especificación inmutable de una llamada al proveedor.
   * @param <T> tipo del resultado
   * @param target destino lógico
   * @param execution parámetros de ejecución
   * @param failure política de errores
   * @param attribution dominio, curso y usuario; {@code NONE} si no se informa */
  public record Spec<T>(
      Target target,
      Execution<T> execution,
      FailurePolicy failure,
      AiCallAttribution attribution) {
    /** Constructor para quien todavía no informa dominio, curso ni usuario.
     * @param targetParam destino lógico
     * @param executionParam parámetros de ejecución
     * @param failureParam política de errores */
    public Spec(
        Target targetParam, Execution<T> executionParam, FailurePolicy failureParam) {
      this(targetParam, executionParam, failureParam, AiCallAttribution.NONE);
    }

    /** Normaliza la atribución ausente. */
    public Spec {
      if (attribution == null) {
        attribution = AiCallAttribution.NONE;
      }
    }

    /** @param timeoutParam espera de este intento
     * @return la misma llamada con otra espera */
    Spec<T> withTimeout(Duration timeoutParam) {
      return new Spec<>(target, new Execution<>(execution.inputTokens(), timeoutParam,
          execution.callbacks(), execution.timedCall()), failure, attribution);
    }

    /** @return función solicitada */
    public ModelFunction function() {
      return target.function();
    }
    /** @return proveedor destino */
    public String provider() {
      return target.provider();
    }
    /** @return modelo destino */
    public String model() {
      return target.model();
    }
    /** @return key con la que se llama, o {@code null} */
    public UUID credentialId() {
      return target.credentialId();
    }
    /** @return tokens de entrada */
    public int inputTokens() {
      return execution.inputTokens();
    }
    /** @return límite de tiempo */
    public Duration timeout() {
      return execution.timeout();
    }
    /** @return invocación al proveedor */
    public Supplier<T> call() {
      return execution.callbacks().call();
    }
    /** @return invocación que recibe el timeout restante, si corresponde */
    public Function<Duration, T> timedCall() {
      return execution.timedCall();
    }
    /** @return extracción del uso reportado */
    public Function<T, int[]> usage() {
      return execution.callbacks().usage();
    }
    /** @return validación de respuesta */
    public Consumer<T> validator() {
      return execution.callbacks().validator();
    }
    /** @return mensaje de timeout */
    public String timeoutMessage() {
      return failure.timeoutMessage();
    }
    /** @return mensaje de fallo */
    public String failureMessage() {
      return failure.failureMessage();
    }
    /** @return fábrica de excepción de timeout */
    public Function<String, RuntimeException> timeoutFactory() {
      return failure.timeoutFactory();
    }
    /** @return si admite reintento */
    public boolean retry() {
      return failure.retry();
    }
  }

  /** Corta la llamada si el curso/cohorte no tiene permitido el uso de IA.
   * @param spec especificación de la llamada a ejecutar */
  private void checkCourseAiGuard(Spec<?> spec) {
    if (!enforce || guard == null) {
      return;
    }
    AiCallAttribution attribution = spec != null ? spec.attribution() : null;
    UUID course = attribution != null ? attribution.courseCohortId() : null;
    AiCallDomain domain = attribution != null ? attribution.domain() : null;
    if (course == null) {
      AiCallAttribution scope = AiCallScope.current();
      course = scope.courseCohortId();
      domain = scope.domain();
    }
    if (course != null && !guard.allows(course)) {
      throw new CourseAiDisabledException(course, domain);
    }
  }

  /** Ejecuta una llamada al proveedor aplicando presupuesto, circuit breaker,
   * timeout, reintentos y registro de uso, en ese orden. Punto único de paso
   * para toda invocación a un modelo.
   * @param <T> tipo del resultado de la llamada
   * @param spec especificación de la llamada a ejecutar
   * @return resultado de la llamada, ya validado */
  public <T> T run(Spec<T> spec) {
    checkCourseAiGuard(spec);
    return GatewayPhysicalScope.operation(() -> new LegacyGatewayExecution(this, policy, breakers).run(spec));
  }

  // Como run(spec), dentro del plazo de una operación que encadena varias
  // llamadas: cada intento espera a lo sumo lo que queda y no se reintenta si
  // el plazo no alcanza para el backoff. Sin tiempo al empezar, no se llama al
  // proveedor.
  /** @param <T> tipo del resultado de la llamada
   * @param spec especificación de la llamada a ejecutar
   * @param deadline tiempo restante de la operación, o {@code null} si no hay
   * @return resultado de la llamada, ya validado */
  public <T> T run(Spec<T> spec, OperationDeadline deadline) {
    checkCourseAiGuard(spec);
    return GatewayPhysicalScope.operation(
        () -> new LegacyGatewayExecution(this, policy, breakers).run(spec, deadline));
  }

  /** Observación segura del fallo original y su intención, sin causa técnica.
   * @param facts señal y metadata comprobadas
   * @param decision decisión conceptual para el futuro selector
   * @param attempts intentos Gateway consumidos, no requests internos del SDK */
  public record FailureObservation(GatewayFailureSignal facts, Decision decision, int attempts) { }

  /** Perfil nuevo de TUTOR: un solo candidato e intento, sin routing ni retries.
   * @param <T> tipo del resultado
   * @param spec especificación de un deployment TUTOR
   * @param observer receptor de hechos seguros, en el hilo llamador
   * @return resultado validado, o el error controlado compatible */
  public <T> T runTutor(Spec<T> spec, Consumer<FailureObservation> observer) {
    checkCourseAiGuard(spec);
    return GatewayPhysicalScope.operation(() -> new TutorGatewayExecution(this, policy, breakers).run(spec, observer));
  }

  /** Ejecuta TUTOR sujeto al contexto global compartido.
   * @param <T> tipo del resultado
   * @param spec especificación del candidato
   * @param operation plazo y contadores de toda la operación
   * @param observer receptor de observaciones seguras
   * @return respuesta validada */
  public <T> T runTutor(Spec<T> spec, TutorOperation operation,
      Consumer<FailureObservation> observer) {
    checkCourseAiGuard(spec);
    return GatewayPhysicalScope.operation(() -> new TutorGatewayExecution(this, policy, breakers).run(spec, observer, operation));
  }

  /** HU 10086 y tarea 10139: a qué proveedor y con qué key se llama.
   * @param provider proveedor normalizado (minúsculas)
   * @param credentialId key con la que se llama, o {@code null}
   * @param dispatch estado aislado de preparación del intento */
  record Endpoint(String provider, UUID credentialId,
      ProviderDispatchScope.Attempt dispatch) {
    Endpoint(String providerParam, UUID credentialParam) {
      this(providerParam, credentialParam,
          new ProviderDispatchScope.Attempt());
    }
  }

  // Datos de una ejecución en curso, para registrar el resultado.
  /** @param breaker breaker del proveedor, o {@code null} si no hay
   * @param endpoint proveedor normalizado (minúsculas) y key de la llamada
   * @param function función de IA solicitada
   * @param started inicio, en nanos de {@link System#nanoTime()}
   * @param finished permiso ya finalizado; evita doble cierre en TUTOR
   * @param attribution dominio, curso y usuario */
  record CallContext(
      CircuitBreaker breaker,
      Endpoint endpoint,
      ModelFunction function,
      long started,
      AtomicBoolean finished,
      AiCallAttribution attribution) {
    CallContext(
        CircuitBreaker breakerParam,
        String providerParam,
        ModelFunction functionParam,
        long startedParam,
        AtomicBoolean finishedParam,
        AiCallAttribution attributionParam) {
      this(breakerParam, new Endpoint(providerParam, null), functionParam, startedParam, finishedParam,
          attributionParam);
    }

    /** @return proveedor normalizado (minúsculas) */
    String provider() {
      return endpoint.provider();
    }

    /** @return key con la que se llama, o {@code null} */
    UUID credentialId() {
      return endpoint.credentialId();
    }

    CallContext(
        CircuitBreaker breakerParam,
        String providerParam,
        ModelFunction functionParam,
        long startedParam,
        AtomicBoolean finishedParam) {
      this(
          breakerParam,
          providerParam,
          functionParam,
          startedParam,
          finishedParam,
          AiCallAttribution.NONE);
    }
  }

  /** Realiza un único intento, valida la respuesta y registra el resultado.
   * @param <T> tipo del resultado
   * @param spec especificación de la llamada
   * @param ctx datos de la ejecución en curso
   * @param attempt número de este intento (1-based)
   * @return el resultado ya validado */
  final <T> T attemptOnce(Spec<T> spec, CallContext ctx, int attempt) {
    return attemptOnce(spec, ctx, attempt, null);
  }

  final <T> T attemptOnce(Spec<T> spec, CallContext ctx, int attempt, Duration effectiveTimeout) {
    return attemptOnce(spec, ctx, attempt, effectiveTimeout, null);
  }

  final <T> T attemptOnce(Spec<T> spec, CallContext ctx, int attempt, Duration effectiveTimeout,
      TutorOperation operation) {
    return ProviderDispatchScope.with(ctx.endpoint().dispatch().start(),
        () -> attemptScoped(spec, ctx, attempt, effectiveTimeout, operation));
  }

  private <T> T attemptScoped(Spec<T> spec, CallContext ctx, int attempt, Duration effectiveTimeout,
      TutorOperation operation) {
    if (physicalAccounting == null) {
      return attemptObserved(spec, ctx, attempt, effectiveTimeout, operation, null);
    }
    try {
      return physicalAccounting.execute(spec.function(), spec.attribution(),
          effectiveTimeout == null ? spec.timeout() : effectiveTimeout,
          session -> attemptObserved(spec, ctx, attempt, effectiveTimeout, operation, session));
    } catch (EconomicFailure rejected) {
      throw new NonTransient(rejected);
    }
  }

  private <T> T attemptObserved(Spec<T> spec, CallContext ctx, int attempt, Duration effectiveTimeout,
      TutorOperation operation, GatewayPhysicalAccounting.Session session) {
    T result = effectiveTimeout == null ? LegacyTimedCall.call(spec) : TutorTimedCall.call(spec, effectiveTimeout);
    var tokens = GatewayAttemptUsage.from(spec, result);
    int in = tokens.input();
    int out = tokens.output();
    if (operation != null && operation.remaining().isZero()) {
      onCallFinished(ctx);
      recordChargedTimeout(ctx, spec.model(), elapsed(ctx.started()), in, out, attempt);
      budget.record(ctx.function(), usageLog.costOf(ctx.provider(), spec.model(), in, out));
      throw new Timeout(new java.util.concurrent.TimeoutException());
    }
    try {
      spec.validator().accept(result);
    } catch (RuntimeException invalid) {
      GatewayPhysicalAccounting.finish(session, PhysicalEvidence.Outcome.INVALID);
      // El proveedor respondió: no es una falla de disponibilidad, no se reintenta.
      onCallFinished(ctx);
      recordOutcome(ctx, spec.model(), elapsed(ctx.started()), Outcome.INVALID_RESPONSE, in, out, attempt);
      throw invalid;
    }
    GatewayPhysicalAccounting.finish(session, PhysicalEvidence.Outcome.VALID);
    onCallFinished(ctx);
    recordOutcome(ctx, spec.model(), elapsed(ctx.started()), Outcome.OK, in, out, attempt);
    budget.record(ctx.function(), usageLog.costOf(ctx.provider(), spec.model(), in, out));
    return result;
  }

  /** Notifica éxito al circuit breaker del proveedor, si hay uno habilitado.
   * @param ctx datos de la ejecución en curso */
  private void onCallFinished(CallContext ctx) {
    ctx.finished().set(true);
    if (ctx.breaker() != null) {
      ctx.breaker().onSuccess(elapsed(ctx.started()), TimeUnit.MILLISECONDS);
    }
  }

  /** Verifica el presupuesto diario, registrando y relanzando si se excedió.
   * @param spec especificación de la llamada
   * @param ctx datos de la ejecución en curso */
  final void checkBudget(Spec<?> spec, CallContext ctx) {
    try {
      budget.check(ctx.function());
    } catch (RuntimeException exception) {
      recordOutcome(ctx, spec.model(), 0, Outcome.BUDGET_EXCEEDED, spec.inputTokens(), 0, 0);
      throw exception;
    }
  }

  /** Verifica que el circuit breaker del proveedor admita la llamada.
   * @param spec especificación de la llamada
   * @param ctx datos de la ejecución en curso */
  final void checkBreaker(Spec<?> spec, CallContext ctx) {
    if (ctx.breaker() != null && !ctx.breaker().tryAcquirePermission()) {
      recordOutcome(ctx, spec.model(), 0, Outcome.BREAKER_OPEN, spec.inputTokens(), 0, 0);
      throw new ProviderUnavailableException(
          "El proveedor '" + ctx.provider() + "' no está disponible (circuit breaker abierto)");
    }
  }

  final void recordOutcome(
      CallContext ctx, String model, long latencyMs, Outcome outcome, int in, int out, int attempt) {
    record(ctx, model, new GatewayUsageLog.CallMetrics(latencyMs, outcome, in, out, attempt));
  }

  // Registra el vencimiento de la operación que igual descontó del presupuesto.
  /** @param ctx datos de la ejecución en curso
   * @param model modelo usado
   * @param latencyMs latencia observada
   * @param in tokens de entrada
   * @param out tokens de salida
   * @param attempt número de intento */
  final void recordChargedTimeout(
      CallContext ctx, String model, long latencyMs, int in, int out, int attempt) {
    record(
        ctx, model, new GatewayUsageLog.CallMetrics(latencyMs, Outcome.TIMEOUT, in, out, attempt, true));
  }

  private void record(CallContext ctx, String model, GatewayUsageLog.CallMetrics metrics) {
    usageLog.record(
        new GatewayUsageLog.CallOutcome(
            new GatewayUsageLog.CallIdentity(ctx.function(), ctx.provider(), model, ctx.credentialId()), metrics),
        ctx.attribution());
  }

  /** Registra el vencimiento de TUTOR antes de adquirir permiso o iniciar inferencia.
   * @param provider proveedor del candidato resuelto
   * @param model modelo del candidato resuelto */
  public void recordTutorDeadlineBeforeCandidate(String provider, String model) {
    usageLog.record(new GatewayUsageLog.CallOutcome(
        new GatewayUsageLog.CallIdentity(ModelFunction.TUTOR, provider, model),
        new GatewayUsageLog.CallMetrics(0, Outcome.TIMEOUT, 0, 0, 0)));
  }

  final long elapsed(long startedNanos) {
    return (System.nanoTime() - startedNanos) / NANOS_PER_MILLI;
  }

  /** Señal interna de timeout de un intento; no lleva stacktrace. */
  static final class Timeout extends RuntimeException {
    private static final long serialVersionUID = 1L;
    Timeout(Throwable cause) {
      super(null, cause, false, false);
    }
  }

  /** Señal interna de falla transitoria de un intento, con su causa. */
  static final class Transient extends RuntimeException {
    private static final long serialVersionUID = 1L;
    Transient(Throwable cause) {
      super(cause == null ? null : cause.getMessage(), cause);
    }
  }

  /** Señal interna de falla no transitoria: se registra una vez y no reintenta. */
  static final class NonTransient extends RuntimeException {
    private static final long serialVersionUID = 1L;

    NonTransient(RuntimeException cause, ExecutionException wrapper) {
      super(cause);
      addSuppressed(wrapper);
    }

    NonTransient(RuntimeException cause) {
      super(cause);
    }

    @Override
    public synchronized RuntimeException getCause() {
      return (RuntimeException) super.getCause();
    }
  }
}
