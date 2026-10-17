package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Un circuit breaker por proveedor (EP-02·H03): un proveedor caído no arrastra
 * a los demás. */
public final class ProviderBreakers {
  /** Logger para las transiciones de estado de cada breaker (alertas de
   * proveedor caído). */
  private static final Logger LOG = LoggerFactory.getLogger(ProviderBreakers.class);
  /** Piso de la ventana deslizante del breaker, para que sea representativa aun
   * con poco tráfico. */
  private static final int MIN_SLIDING_WINDOW_SIZE = 10;
  /** Política de la que se toman los umbrales del breaker (min calls, failure
   * rate, open wait). */
  private final GatewayPolicy policy;
  /** Reloj con el que se mide cuánto lleva abierto un breaker. */
  private final Clock clock;
  /** Un circuit breaker de resilience4j por nombre de proveedor, creado
   * on-demand. */
  private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();
  /** Instante en que cada breaker pasó a OPEN; sin entrada si no está abierto. */
  private final Map<String, Instant> openedAt = new ConcurrentHashMap<>();

  /** @param policyParam política de la que se toman los umbrales de cada */
  public ProviderBreakers(GatewayPolicy policyParam) {
    this(policyParam, Clock.systemUTC());
  }

  ProviderBreakers(GatewayPolicy policyParam, Clock clockParam) {
    this.policy = policyParam;
    this.clock = clockParam;
  }

  /** Devuelve el circuit breaker del proveedor, creándolo la primera vez que se
   * pide.
   * @param provider nombre del proveedor (en minúsculas)
   * @return circuit breaker asociado a ese proveedor */
  public CircuitBreaker of(String provider) {
    return breakers.computeIfAbsent(
        provider,
        p -> {
          var cb =
              CircuitBreaker.of(
                  "llm-provider-" + p,
                  CircuitBreakerConfig.custom()
                      .minimumNumberOfCalls(policy.breakerMinCalls())
                      .slidingWindowSize(Math.max(policy.breakerMinCalls(), MIN_SLIDING_WINDOW_SIZE))
                      .failureRateThreshold(policy.breakerFailureRate())
                      .waitDurationInOpenState(policy.breakerOpenWait())
                      .permittedNumberOfCallsInHalfOpenState(1)
                      .maxWaitDurationInHalfOpenState(policy.breakerOpenWait())
                      .build());
          cb.getEventPublisher()
              .onStateTransition(
                  e -> {
                    LOG.warn("ALERTA proveedor {} breaker {}", p, e.getStateTransition());
                    trackOpening(p, e.getStateTransition().getToState());
                  });
          return cb;
        });
  }

  /** Estado de solo lectura: no crea el breaker ni pide permiso. Un OPEN con la
   * espera vencida se informa HALF_OPEN: resilience4j recién pasa a HALF_OPEN
   * al pedir permiso, y sin esto nadie volvería a probar al proveedor.
   * @param provider nombre del proveedor (en minúsculas)
   * @return el estado, o vacío si el proveedor todavía no tiene breaker */
  public Optional<CircuitBreaker.State> stateOf(String provider) {
    String key = provider == null ? "" : provider.toLowerCase(Locale.ROOT);
    CircuitBreaker breaker = breakers.get(key);
    if (breaker == null) {
      return Optional.empty();
    }
    CircuitBreaker.State state = breaker.getState();
    Instant since = openedAt.get(key);
    boolean waitElapsed =
        since != null && !clock.instant().isBefore(since.plus(policy.breakerOpenWait()));
    return Optional.of(state == CircuitBreaker.State.OPEN && waitElapsed
        ? CircuitBreaker.State.HALF_OPEN
        : state);
  }

  private void trackOpening(String provider, CircuitBreaker.State toState) {
    if (toState == CircuitBreaker.State.OPEN) {
      openedAt.put(provider, clock.instant());
    } else {
      openedAt.remove(provider);
    }
  }
}
