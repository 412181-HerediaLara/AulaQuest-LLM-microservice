package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.util.Map;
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
  /** Un circuit breaker de resilience4j por nombre de proveedor, creado
   * on-demand. */
  private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();

  /** @param policyParam política de la que se toman los umbrales de cada */
  public ProviderBreakers(GatewayPolicy policyParam) {
    this.policy = policyParam;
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
                  e -> LOG.warn("ALERTA proveedor {} breaker {}", p, e.getStateTransition()));
          return cb;
        });
  }
}
