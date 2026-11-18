package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRateLimitProperties;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CalibrationCallRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Adapts the internal provider gateway and registry for calibration.
 *
 * <p>Sin observación física, cada llamada lógica (con reintentos) queda en
 * {@code ai_call_log} como {@code CALIBRATION}, sin alumno y fuera de topes y
 * cuotas. Con observación física cada intento ya deja su fila
 * {@code EVALUATOR}: no se registra la lógica para no contar dos veces. */
@Component
public final class CalibrationProviderAdapter implements CalibrationProviderPort {
  /** Longest single wait between retries. */
  private static final Duration MAX_WAIT = Duration.ofSeconds(10);
  /** Default rate limit retries per case. */
  private static final int DEFAULT_RETRIES = 3;
  /** Default first wait. */
  private static final Duration DEFAULT_FIRST_WAIT = Duration.ofSeconds(2);
  /** Default first wait after a provider timeout. */
  private static final Duration DEFAULT_TIMEOUT_FIRST_WAIT = Duration.ofSeconds(5);
  /** Doublings after which the wait is already capped (keeps the shift small).
   */
  private static final int MAX_DOUBLINGS = 10;
  /** Retries and waits, without secrets or prompts. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationProviderAdapter.class);
  /** Gateway for provider invocations. */
  private final ProviderInvocationGateway gateway;
  /** Registry for provider model capabilities. */
  private final ProviderRegistry registry;
  /** Stored credentials, with where their secret lives (Vault or local). */
  private final ProviderCredentialPort credentials;
  /** Rate limit retries per case. */
  private final int maxRetries;
  /** First wait; it doubles on each retry up to ten seconds. */
  private final Duration firstWait;
  /** Longer wait after a provider timeout. */
  private final TimeoutWaitPolicy timeoutWait;
  /** How the adapter waits; replaced in tests. */
  private final Pause pause;
  /** Physical observation only; never reserves calibration quota or logical
   * funds. */
  private final GatewayPhysicalAccounting physical;
  /** Guarda de IA por curso; nula en compatibilidad. */
  private final CourseAiGuard guard;
  /** Registro de la llamada lógica en ai_call_log; nulo en pruebas y
   * compatibilidad. */
  private final CalibrationCallRecorder recorder;
  /** Si la guarda por curso está activa. */
  private boolean enforce = true;

  /** Creates the provider adapter with three retries starting at 2 s.
   * @param gatewayParam provider invocation gateway
   * @param registryParam provider registry
   * @param credentialsParam stored credentials
   */
  public CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam,
      ProviderRegistry registryParam, ProviderCredentialPort credentialsParam) {
    this(gatewayParam, registryParam, credentialsParam, new Retries(DEFAULT_RETRIES, DEFAULT_FIRST_WAIT), Thread::sleep);
  }

  /** @param gatewayParam provider invocation gateway
   * @param registryParam provider registry
   * @param credentialsParam stored credentials
   * @param maxRetriesParam rate limit retries per case; 0 turns them off
   * @param firstWaitMsParam first wait in milliseconds */
  public CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam,
      ProviderRegistry registryParam, ProviderCredentialPort credentialsParam,
      int maxRetriesParam, long firstWaitMsParam) {
    this(gatewayParam, registryParam, credentialsParam,
        new Retries(maxRetriesParam, Duration.ofMillis(firstWaitMsParam)), Thread::sleep);
  }

  /** @param gatewayParam provider boundary
   * @param registryParam capabilities
   * @param credentialsParam stored key
   * @param maxRetriesParam existing retry policy
   * @param firstWaitMsParam existing initial wait
   * @param physicalParam observation without another reservation */
  public CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam, ProviderRegistry registryParam,
      ProviderCredentialPort credentialsParam,
      int maxRetriesParam, long firstWaitMsParam,
      GatewayPhysicalAccounting physicalParam) {
    this(gatewayParam, registryParam, credentialsParam,
        new Retries(maxRetriesParam, Duration.ofMillis(firstWaitMsParam)), Thread::sleep,
        new Collaborators(physicalParam, null, null));
  }

  @Autowired
  CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam, ProviderRegistry registryParam,
      ProviderCredentialPort credentialsParam, CalibrationRateLimitProperties rateLimitParam,
      GatewayPhysicalAccounting physicalParam, CourseAiGuard guardParam, CalibrationCallRecorder recorderParam) {
    this(gatewayParam, registryParam, credentialsParam,
        new Retries(rateLimitParam.maxRetries(), Duration.ofMillis(rateLimitParam.firstWaitMs()),
            Duration.ofMillis(rateLimitParam.timeoutFirstWaitMs())), Thread::sleep,
        new Collaborators(physicalParam, guardParam, recorderParam));
  }

  /** @param gatewayParam provider boundary
   * @param registryParam capabilities
   * @param credentialsParam stored key
   * @param guardParam guarda de acceso por curso */
  public CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam,
      ProviderRegistry registryParam, ProviderCredentialPort credentialsParam,
      CourseAiGuard guardParam) {
    this(gatewayParam, registryParam, credentialsParam,
        new Retries(DEFAULT_RETRIES, DEFAULT_FIRST_WAIT), Thread::sleep,
        new Collaborators(null, guardParam, null));
  }

  /** @param gatewayParam provider boundary
   * @param registryParam capabilities
   * @param credentialsParam stored key
   * @param guardParam guarda de acceso por curso
   * @param enforceParam si se activa la verificación por curso */
  public CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam,
      ProviderRegistry registryParam, ProviderCredentialPort credentialsParam,
      CourseAiGuard guardParam, boolean enforceParam) {
    this(gatewayParam, registryParam, credentialsParam,
        new Retries(DEFAULT_RETRIES, DEFAULT_FIRST_WAIT), Thread::sleep,
        new Collaborators(null, guardParam, null));
    this.enforce = enforceParam;
  }

  /** @param gatewayParam provider invocation gateway
   * @param registryParam provider registry
   * @param credentialsParam stored credentials
   * @param retries rate limit retries and first wait
   * @param pauseParam how to wait */
  CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam, ProviderRegistry registryParam,
      ProviderCredentialPort credentialsParam, Retries retries, Pause pauseParam) {
    this(gatewayParam, registryParam, credentialsParam, retries, pauseParam, new Collaborators(null, null, null));
  }

  CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam, ProviderRegistry registryParam,
      ProviderCredentialPort credentialsParam, Retries retries, Pause pauseParam, GatewayPhysicalAccounting physicalParam) {
    this(gatewayParam, registryParam, credentialsParam, retries, pauseParam, new Collaborators(physicalParam, null, null));
  }

  CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam, ProviderRegistry registryParam,
      ProviderCredentialPort credentialsParam, Retries retries, Pause pauseParam, Collaborators collaborators) {
    this.gateway = gatewayParam;
    this.registry = registryParam;
    this.credentials = credentialsParam;
    this.maxRetries = Math.max(0, retries.max());
    this.firstWait = retries.firstWait();
    this.timeoutWait = new TimeoutWaitPolicy(retries.timeoutFirstWait());
    this.pause = pauseParam;
    this.physical = collaborators.physical();
    this.guard = collaborators.guard();
    this.recorder = collaborators.recorder();
  }

  @Override
  public CalibrationProviderReply invoke(UUID deploymentId,
      CalibrationCredential credential,
      CalibrationProviderInvocation invocation) {
    checkCourseAiGuard();
    // The stored credential knows where its secret lives. Rebuilding it from
    // the calibration copy lost the Vault reference, and since every key moved
    // to the Vault (ADR-027) each run failed with INVALID_CREDENTIAL before
    // reaching the provider.
    var persistenceCredential = credentials.get(credential.identity().id())
        .orElseGet(() -> rebuilt(credential));
    var request = new ProviderInvocation(invocation.modelId(), invocation.prompt(), invocation.settings(),
        invocation.timeout());
    Tally tally = new Tally(invocation.deadline());
    boolean observed = physical != null && physical.enabled();
    // Sin observación física la llamada lógica se registra como CALIBRATION.
    // Con observación, cada intento ya deja su fila física EVALUATOR.
    if (!observed && recorder != null) {
      return invokeLogged(deploymentId, credential.identity().providerKey(), persistenceCredential, request, tally);
    }
    return observed
        ? GatewayPhysicalScope.operation(
            () -> invokeWithRetries(deploymentId, persistenceCredential, request, tally))
        : invokeWithRetries(deploymentId, persistenceCredential, request, tally);
  }

  // Registra la llamada lógica completa, con reintentos, también si falla.
  private CalibrationProviderReply invokeLogged(UUID deploymentId, String providerKey,
      ProviderCredentialPort.Credential credential, ProviderInvocation request, Tally tally) {
    long started = System.nanoTime();
    try {
      var reply = invokeWithRetries(deploymentId, credential, request, tally);
      recordCall(providerKey, request.modelId(), reply.inputTokens(), reply.outputTokens(), started,
          "OK", tally.attempts);
      return reply;
    } catch (RuntimeException failure) {
      recordCall(providerKey, request.modelId(), 0, 0, started, outcomeOf(failure), tally.attempts);
      throw failure;
    }
  }

  private void recordCall(String providerKey, String modelId, int inputTokens, int outputTokens,
      long started, String outcome, int attempts) {
    recorder.record(providerKey, modelId, new CalibrationCallRecorder.Result(inputTokens, outputTokens,
        Duration.ofNanos(System.nanoTime() - started).toMillis(), outcome, attempts));
  }

  // Solo la categoría de la falla: nunca su mensaje, cuerpo ni prompt.
  private static String outcomeOf(RuntimeException failure) {
    if (failure instanceof ProviderException provider && provider.category() != null) {
      return provider.category().name();
    }
    return "FAILED";
  }

  /** Corta la invocación si Cursos retiró el permiso de calibración durante la
   * corrida. El permiso completo (incluida la dependencia disponible) ya lo
   * exigió {@code RealCalibrationExecutor} al empezar. */
  private void checkCourseAiGuard() {
    if (!enforce || guard == null) {
      return;
    }
    AiCallAttribution scope = AiCallScope.current();
    UUID courseCohortId = scope.courseCohortId();
    if (courseCohortId != null) {
      guard.requireCalibrationNotRevoked(courseCohortId, scope.domain());
    }
  }

  // Transient provider failures (429, 5xx, timeouts, transport errors, capacity)
  // and empty replies are retried after a short doubling wait, so one blip does
  // not sink the whole run. Deterministic failures go up at once. An empty reply
  // that is still empty after the last retry is returned as is, so the executor
  // treats it as malformed. Each attempt goes through invokeAttempt and keeps its
  // own physical record.
  private CalibrationProviderReply invokeWithRetries(UUID deploymentId, ProviderCredentialPort.Credential credential,
      ProviderInvocation request, Tally tally) {
    for (int attempt = 0; ; attempt++) {
      tally.attempts = attempt + 1;
      try {
        var reply = invokeAttempt(deploymentId, credential, request);
        if (!blank(reply.text()) || attempt >= maxRetries
            || !waited(tally, request, attempt, "respuesta vacía", false)) {
          return reply;
        }
      } catch (ProviderException failure) {
        if (!ProviderRateLimits.isTransient(failure) || attempt >= maxRetries
            || !waited(tally, request, attempt, reasonOf(failure), TimeoutWaitPolicy.isTimeout(failure))) {
          throw failure;
        }
      }
    }
  }

  /** Intentos hechos por una llamada lógica, incluido el primero. */
  private static final class Tally {
    /** Vencimiento del tope de tiempo de la corrida, o nulo. */
    private final Instant deadline;
    /** Intentos hechos hasta ahora. */
    private int attempts;

    Tally(Instant deadlineParam) {
      this.deadline = deadlineParam;
    }
  }

  private static boolean blank(String text) {
    return text == null || text.isBlank();
  }

  // Only the HTTP status or the category is logged: never the message, the body
  // or any prompt or secret.
  private static String reasonOf(ProviderException failure) {
    var metadata = failure.metadata();
    return metadata.httpStatus() != null
        ? "HTTP " + metadata.httpStatus()
        : "categoría " + metadata.category();
  }

  private CalibrationProviderReply invokeAttempt(UUID deploymentId, ProviderCredentialPort.Credential credential,
      ProviderInvocation request) {
    if (physical == null || !physical.enabled()) {
      return reply(gateway.invoke(deploymentId, credential, request), null);
    }
    return physical.execute(ModelFunction.EVALUATOR, AiCallScope.current(), request.timeout(), session -> {
      var reply = gateway.invoke(deploymentId, credential, request);
      // Rubric parsing happens later in RealCalibrationExecutor, not at this
      // boundary.
      GatewayPhysicalAccounting.finish(session, PhysicalEvidence.Outcome.UNKNOWN);
      return reply(reply, session);
    });
  }

  // El motivo de fin lo informa el proveedor; si no lo trae llega UNKNOWN.
  private static CalibrationProviderReply reply(ProviderReply reply, GatewayPhysicalAccounting.Session session) {
    return new CalibrationProviderReply(reply.text(), reply.inputTokens(), reply.outputTokens(), reply.providerFingerprint(),
        session == null ? null : valid -> session.finish(valid ? PhysicalEvidence.Outcome.VALID : PhysicalEvidence.Outcome.INVALID),
        reply.finishReason() == null ? null : reply.finishReason().name());
  }

  // False when the run was stopped while waiting: the original failure goes up.
  private boolean waited(Tally tally, ProviderInvocation request, int attempt, String reason,
      boolean timeout) {
    Duration wait = timeout ? timeoutWait.waitOr(waitFor(attempt), attempt, tally.deadline) : waitFor(attempt);
    LOG.warn("Falla pasajera de la calibración de {} ({}): reintento {} de {} en {} ms",
        request.modelId(), reason, attempt + 1, maxRetries, wait.toMillis());
    try {
      pause.sleep(wait.toMillis());
      return true;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private Duration waitFor(int attempt) {
    Duration wait = firstWait.multipliedBy(1L << Math.min(attempt, MAX_DOUBLINGS));
    return wait.compareTo(MAX_WAIT) > 0 ? MAX_WAIT : wait;
  }

  private static ProviderCredentialPort.Credential rebuilt(
      CalibrationCredential credential) {
    return new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(
            credential.identity().id(), credential.identity().providerKey(), credential.identity().displayName()),
        new ProviderCredentialPort.CredentialSecrets(
            credential.secrets().encryptedSecrets(), credential.secrets().nonce(), credential.secrets().mask()),
        new ProviderCredentialPort.CredentialStatus(
            credential.status().configuration(), credential.status().state(), credential.status().createdAt()));
  }

  @Override
  public CalibrationModelCapabilities capabilitiesFor(String providerKey, String modelId) {
    var capabilities = registry.required(providerKey).capabilitiesFor(modelId);
    return new CalibrationModelCapabilities(
        new CalibrationModelCapabilities.Inference(capabilities.seed(), capabilities.temperature(),
            capabilities.topP(), capabilities.topK()),
        new CalibrationModelCapabilities.Features(capabilities.modelDiscovery(), capabilities.streaming(),
            capabilities.structuredJson(), capabilities.providerFingerprint()));
  }

  /** @param max rate limit retries per case
   * @param firstWait first wait
   * @param timeoutFirstWait first wait after a provider timeout */
  record Retries(int max, Duration firstWait, Duration timeoutFirstWait) {
    Retries(int maxParam, Duration firstWaitParam) {
      this(maxParam, firstWaitParam, DEFAULT_TIMEOUT_FIRST_WAIT);
    }
  }

  /** Colaboradores opcionales de cada llamada; nulos en pruebas y en
   * compatibilidad.
   * @param physical observación física del gateway
   * @param guard guarda de IA por curso
   * @param recorder registro de la llamada lógica en ai_call_log */
  record Collaborators(GatewayPhysicalAccounting physical, CourseAiGuard guard, CalibrationCallRecorder recorder) { }

  /** Waits between retries. */
  @FunctionalInterface
  interface Pause {
    /** @param millis how long to wait
     * @throws InterruptedException if the run is stopped */
    void sleep(long millis) throws InterruptedException;
  }
}
