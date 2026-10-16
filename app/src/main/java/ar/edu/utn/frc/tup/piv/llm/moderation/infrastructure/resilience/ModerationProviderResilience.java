package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationBreakerStatePort;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Resiliencia por proveedor de moderación (EP-08, H04-04): un circuit breaker
 * y un timeout de 300 ms por proveedor, y la métrica de estado del breaker. Es
 * la disponibilidad que usa el Round Robin para saltar los caídos (D5). Es el
 * camino anterior a MOD-H08: con {@code llm.moderation.via-gateway=true} no se
 * registra y el breaker es el del AI Gateway. */
@Component
@ConditionalOnProperty(
    prefix = "llm.moderation", name = "via-gateway", havingValue = "false", matchIfMissing = true)
public class ModerationProviderResilience
    implements ModerationAvailabilityPort, ModerationBreakerStatePort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationProviderResilience.class);
  /** Tamaño mínimo de la ventana del breaker. */
  private static final int MIN_SLIDING_WINDOW = 10;
  /** Llamadas de prueba en HALF_OPEN. */
  private static final int HALF_OPEN_CALLS = 3;
  /** Valor de la métrica para un estado de breaker no previsto. */
  private static final int UNKNOWN_STATE_RANK = 3;

  /** Breaker por proveedor, creado al primer uso. */
  private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();
  /** Un hilo virtual por llamada: el pool común de Java tiene tantos hilos como
   * núcleos menos uno, y con llamadas HTTP bloqueantes encolaría los
   * candidatos hasta vencer el timeout. */
  private final ExecutorService calls = Executors.newVirtualThreadPerTaskExecutor();
  /** Timeout de cada llamada. */
  private final Duration callTimeout;
  /** Llamadas mínimas antes de evaluar la tasa de fallas. */
  private final int minimumCalls;
  /** Porcentaje de fallas que abre el breaker. */
  private final float failureRateThreshold;
  /** Tiempo abierto antes de probar (HALF_OPEN). */
  private final Duration openWait;
  /** Registro de métricas (puede ser null en tests). */
  private final MeterRegistry meterRegistry;

  /** @param callTimeoutMs timeout de cada llamada, en ms
   * @param minimumCallsParam llamadas mínimas antes de evaluar
   * @param failureRateParam porcentaje de fallas que abre el breaker
   * @param openWaitMs tiempo abierto antes de probar, en ms
   * @param meterRegistryParam registro de métricas */
  public ModerationProviderResilience(
      @Value("${llm.moderation.resilience.call-timeout-ms:300}") long callTimeoutMs,
      @Value("${llm.moderation.resilience.minimum-calls:5}") int minimumCallsParam,
      @Value("${llm.moderation.resilience.failure-rate-threshold:50.0}") float failureRateParam,
      @Value("${llm.moderation.resilience.open-wait-ms:30000}") long openWaitMs,
      MeterRegistry meterRegistryParam) {
    this.callTimeout = Duration.ofMillis(Math.max(1, callTimeoutMs));
    this.minimumCalls = Math.max(1, minimumCallsParam);
    this.failureRateThreshold = failureRateParam;
    this.openWait = Duration.ofMillis(Math.max(1, openWaitMs));
    this.meterRegistry = meterRegistryParam;
  }

  /** Mira el estado sin consumir permiso; el permiso real lo pide execute.
   * No pensado para extensión.
   * @param provider id del proveedor
   * @return true si el breaker está CLOSED o HALF_OPEN */
  @Override
  public boolean isAvailable(String provider) {
    CircuitBreaker.State state = breaker(provider).getState();
    return state == CircuitBreaker.State.CLOSED || state == CircuitBreaker.State.HALF_OPEN;
  }

  /** No pensado para extensión.
   * @param provider id del proveedor
   * @return nombre del estado actual del breaker */
  @Override
  public String breakerState(String provider) {
    return stateOf(provider).name();
  }

  /** Ejecuta la llamada con breaker y el timeout general.
   * No pensado para extensión.
   * @param provider id del proveedor
   * @param invocation llamada síncrona
   * @param <T> tipo del resultado
   * @return el resultado, o null si el breaker está abierto o falló */
  public <T> T execute(String provider, Supplier<T> invocation) {
    return execute(provider, callTimeout, invocation);
  }

  /** Igual, con un timeout propio del proveedor (H05-05: el safeguard).
   * @param provider id del proveedor
   * @param timeout timeout de esta llamada (null: el general)
   * @param invocation llamada síncrona
   * @param <T> tipo del resultado
   * @return el resultado, o null si el breaker está abierto o falló */
  public <T> T execute(String provider, Duration timeout, Supplier<T> invocation) {
    Duration limit = timeout != null ? timeout : callTimeout;
    CircuitBreaker breaker = breaker(provider);
    if (!breaker.tryAcquirePermission()) {
      LOG.warn("Proveedor '{}' no disponible: breaker abierto. No se llama a la red.", provider);
      return null;
    }

    TimeLimiter timeLimiter =
        TimeLimiter.of(
            "llm-moderation-" + provider,
            TimeLimiterConfig.custom().timeoutDuration(limit).build());

    long started = System.nanoTime();
    try {
      T result =
          timeLimiter
              .decorateFutureSupplier(() -> CompletableFuture.supplyAsync(invocation, calls))
              .call();
      breaker.onSuccess(elapsedMillis(started), TimeUnit.MILLISECONDS);
      return result;
    } catch (Exception e) {
      breaker.onError(elapsedMillis(started), TimeUnit.MILLISECONDS, e);
      LOG.warn(
          "Proveedor '{}' falló (timeout {} ms o error). Se degrada.",
          provider, limit.toMillis());
      return null;
    }
  }

  /** Estado del breaker para el panel del Round Robin (H07-03). No pensado
   * para extensión.
   * @param provider id del proveedor
   * @return estado actual del breaker */
  public CircuitBreaker.State stateOf(String provider) {
    return breaker(provider).getState();
  }

  /** Corta las llamadas en curso al bajar el contexto: no espera a que
   * terminen, porque ninguna se usa después del cierre. No pensado para
   * extensión. */
  @PreDestroy
  public void shutdown() {
    calls.shutdownNow();
  }

  /** @param provider id del proveedor
   * @return su breaker, creado y con métrica al primer uso */
  private CircuitBreaker breaker(String provider) {
    return breakers.computeIfAbsent(provider, this::newBreaker);
  }

  /** @param provider id del proveedor
   * @return breaker nuevo con log de transiciones y métrica de estado */
  private CircuitBreaker newBreaker(String provider) {
    CircuitBreaker cb =
        CircuitBreaker.of(
            "llm-moderation-" + provider,
            CircuitBreakerConfig.custom()
                .minimumNumberOfCalls(minimumCalls)
                .slidingWindowSize(Math.max(minimumCalls, MIN_SLIDING_WINDOW))
                .failureRateThreshold(failureRateThreshold)
                .waitDurationInOpenState(openWait)
                .permittedNumberOfCallsInHalfOpenState(HALF_OPEN_CALLS)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build());
    cb.getEventPublisher()
        .onStateTransition(
            e ->
                LOG.warn(
                    "MODERACIÓN proveedor {} breaker: {} -> {}",
                    provider,
                    e.getStateTransition().getFromState(),
                    e.getStateTransition().getToState()));
    if (meterRegistry != null) {
      meterRegistry.gauge(
          "llm.moderation.breaker.state",
          Tags.of("provider", provider),
          cb,
          b -> stateRank(b.getState()));
    }
    return cb;
  }

  /** @param started inicio, en ns
   * @return ms transcurridos */
  private static long elapsedMillis(long started) {
    return Duration.ofNanos(System.nanoTime() - started).toMillis();
  }

  /** @param state estado del breaker
   * @return 0 CLOSED, 1 HALF_OPEN, 2 OPEN, 3 otro */
  private static int stateRank(CircuitBreaker.State state) {
    return switch (state) {
      case CLOSED -> 0;
      case HALF_OPEN -> 1;
      case OPEN -> 2;
      default -> UNKNOWN_STATE_RANK;
    };
  }
}
