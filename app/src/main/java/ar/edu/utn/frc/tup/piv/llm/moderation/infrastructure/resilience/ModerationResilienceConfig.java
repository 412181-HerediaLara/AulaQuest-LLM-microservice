package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Resiliencia Resilience4j para el clasificador contextual externo (T2 de
 * LLM-S13-H01): ventana de 60s por tiempo, abre con &gt;50% de fallas o
 * timeout de 300ms, rate limiter de 200 RPM. */
@Configuration
public class ModerationResilienceConfig {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationResilienceConfig.class);
  /** Llamadas permitidas en estado semi-abierto antes de decidir cerrar o
   * reabrir el circuito. */
  private static final int HALF_OPEN_PERMITTED_CALLS = 3;

  /** Nombre de instancia del circuit breaker del clasificador contextual. */
  public static final String CONTEXTUAL_MODERATION_CB = "contextualModeration";
  /** Nombre de instancia del rate limiter del clasificador contextual. */
  public static final String CONTEXTUAL_MODERATION_RL = "contextualModeration";

  /** Tamaño de la ventana deslizante del circuito. */
  private final int slidingWindowSize;
  /** Porcentaje de fallas que abre el circuito. */
  private final float failureRateThreshold;
  /** Duración que determina una llamada lenta. */
  private final Duration slowCallDurationThreshold;
  /** Cantidad mínima de llamadas para calcular la tasa. */
  private final int minimumNumberOfCalls;
  /** Tiempo de espera mientras el circuito está abierto. */
  private final Duration waitDurationInOpenState;

  ModerationResilienceConfig(
      @Value("${resilience4j.circuitbreaker.instances.contextualModeration.sliding-window-size:60}")
          int slidingWindowSizeParam,
      @Value(
              "${resilience4j.circuitbreaker.instances.contextualModeration.failure-rate-threshold:50.0}")
          float failureRateThresholdParam,
      @Value(
              "${resilience4j.circuitbreaker.instances.contextualModeration.slow-call-duration-threshold:300ms}")
          Duration slowCallDurationThresholdParam,
      @Value(
              "${resilience4j.circuitbreaker.instances.contextualModeration.minimum-number-of-calls:5}")
          int minimumNumberOfCallsParam,
      @Value(
              "${resilience4j.circuitbreaker.instances.contextualModeration.wait-duration-in-open-state:60s}")
          Duration waitDurationInOpenStateParam) {
    this.slidingWindowSize = slidingWindowSizeParam;
    this.failureRateThreshold = failureRateThresholdParam;
    this.slowCallDurationThreshold = slowCallDurationThresholdParam;
    this.minimumNumberOfCalls = minimumNumberOfCallsParam;
    this.waitDurationInOpenState = waitDurationInOpenStateParam;
  }

  /** No pensado para extensión.
   * @return registro de circuit breakers por defecto (si no hay otro) */
  @Bean
  @ConditionalOnMissingBean
  public CircuitBreakerRegistry circuitBreakerRegistry() {
    return CircuitBreakerRegistry.ofDefaults();
  }

  /** No pensado para extensión.
   * @return registro de rate limiters por defecto (si no hay otro) */
  @Bean
  @ConditionalOnMissingBean
  public RateLimiterRegistry rateLimiterRegistry() {
    return RateLimiterRegistry.ofDefaults();
  }

  /** @param circuitBreakerRegistry registro donde se registra el breaker
   * @return el circuit breaker configurado y registrado */
  @Bean
  public CircuitBreaker contextualCircuitBreaker(
      CircuitBreakerRegistry circuitBreakerRegistry) {

    CircuitBreakerConfig config =
        CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.TIME_BASED)
            .slidingWindowSize(slidingWindowSize)
            .failureRateThreshold(failureRateThreshold)
            .slowCallRateThreshold(failureRateThreshold)
            .slowCallDurationThreshold(slowCallDurationThreshold)
            .minimumNumberOfCalls(minimumNumberOfCalls)
            .waitDurationInOpenState(waitDurationInOpenState)
            .permittedNumberOfCallsInHalfOpenState(HALF_OPEN_PERMITTED_CALLS)
            .automaticTransitionFromOpenToHalfOpenEnabled(true)
            .build();

    CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(CONTEXTUAL_MODERATION_CB, config);

    cb.getEventPublisher()
        .onStateTransition(
            event ->
                LOG.info(
                    "CIRCUIT BREAKER [{}] cambio de estado: {} -> {}",
                    CONTEXTUAL_MODERATION_CB,
                    event.getStateTransition().getFromState(),
                    event.getStateTransition().getToState()))
        .onError(
            event ->
                LOG.warn(
                    "CIRCUIT BREAKER [{}] registro error (duracion: {} ms): {}",
                    CONTEXTUAL_MODERATION_CB,
                    event.getElapsedDuration().toMillis(),
                    event.getThrowable().getMessage()));

    return cb;
  }

  /** Configura el rate limiter del clasificador contextual para salvaguardar la
   * cuota de la API externa. No pensado para extensión.
   * @param rateLimiterRegistry registro donde se registra el rate limiter
   * @param limitForPeriod cantidad de llamadas permitidas por período
   * @param limitRefreshPeriod duración del período de refresco del límite
   * @return el rate limiter configurado y registrado */
  @Bean
  public RateLimiter contextualRateLimiter(
      RateLimiterRegistry rateLimiterRegistry,
      @Value("${resilience4j.ratelimiter.instances.contextualModeration.limit-for-period:200}")
          int limitForPeriod,
      @Value("${resilience4j.ratelimiter.instances.contextualModeration.limit-refresh-period:60s}")
          Duration limitRefreshPeriod) {

    RateLimiterConfig config =
        RateLimiterConfig.custom()
            .limitForPeriod(limitForPeriod)
            .limitRefreshPeriod(limitRefreshPeriod)
            .timeoutDuration(Duration.ZERO)
            .build();

    return rateLimiterRegistry.rateLimiter(CONTEXTUAL_MODERATION_RL, config);
  }
}
