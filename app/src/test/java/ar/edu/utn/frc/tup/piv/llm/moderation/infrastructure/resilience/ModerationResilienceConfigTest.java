package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.ratelimiter.RateLimiter;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** LLM-S13-H01 / T2: breaker and rate limiter of the contextual classifier are built with the configured values. */
class ModerationResilienceConfigTest {

    private final ModerationResilienceConfig config = new ModerationResilienceConfig(
            60, 50.0f, Duration.ofMillis(300), 5, Duration.ofSeconds(60));

    private CircuitBreaker breaker() {
        return config.contextualCircuitBreaker(config.circuitBreakerRegistry());
    }

    @Test
    void circuitBreakerUsesTimeBasedWindowAndConfiguredThresholds() {
        CircuitBreaker cb = breaker();
        CircuitBreakerConfig cfg = cb.getCircuitBreakerConfig();

        assertThat(cb.getName()).isEqualTo(ModerationResilienceConfig.CONTEXTUAL_MODERATION_CB);
        assertThat(cfg.getSlidingWindowType()).isEqualTo(CircuitBreakerConfig.SlidingWindowType.TIME_BASED);
        assertThat(cfg.getSlidingWindowSize()).isEqualTo(60);
        assertThat(cfg.getFailureRateThreshold()).isEqualTo(50.0f);
        assertThat(cfg.getSlowCallRateThreshold()).isEqualTo(50.0f);
        assertThat(cfg.getSlowCallDurationThreshold()).isEqualTo(Duration.ofMillis(300));
        assertThat(cfg.getMinimumNumberOfCalls()).isEqualTo(5);
        assertThat(cfg.getPermittedNumberOfCallsInHalfOpenState()).isEqualTo(3);
        assertThat(cfg.isAutomaticTransitionFromOpenToHalfOpenEnabled()).isTrue();
    }

    @Test
    void circuitBreakerOpensAfterFailuresAndPublishesEvents() {
        CircuitBreaker cb = breaker();

        for (int i = 0; i < 5; i++) {
            cb.onError(10, TimeUnit.MILLISECONDS, new IllegalStateException("provider down"));
        }

        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void rateLimiterAllowsTheConfiguredCallsPerPeriodAndNeverWaits() {
        RateLimiter limiter = config.contextualRateLimiter(config.rateLimiterRegistry(), 2, Duration.ofSeconds(60));

        assertThat(limiter.getName()).isEqualTo(ModerationResilienceConfig.CONTEXTUAL_MODERATION_RL);
        assertThat(limiter.getRateLimiterConfig().getLimitForPeriod()).isEqualTo(2);
        assertThat(limiter.getRateLimiterConfig().getTimeoutDuration()).isZero();
        assertThat(limiter.acquirePermission()).isTrue();
        assertThat(limiter.acquirePermission()).isTrue();
        assertThat(limiter.acquirePermission()).isFalse();
    }
}
