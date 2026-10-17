package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ConnectionTestRateLimitedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** HU 10087: ventana deslizante de un minuto por usuario. */
class ConnectionTestRateLimiterTest {
  private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-16T12:00:00Z"));
  private final Clock clock = new Clock() {
    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now.get();
    }
  };

  private void advance(Duration step) {
    now.set(now.get().plus(step));
  }

  @Test
  void theThirdTestInTheSameMinuteWaitsUntilTheFirstLeavesTheWindow() {
    var limiter = new ConnectionTestRateLimiter(2, clock);
    limiter.acquire("ana");
    advance(Duration.ofSeconds(20));
    limiter.acquire("ana");

    assertThatThrownBy(() -> limiter.acquire("ana"))
        .isInstanceOfSatisfying(ConnectionTestRateLimitedException.class,
            limited -> assertThat(limited.retryAfterSeconds()).isEqualTo(41));
    assertThatCode(() -> limiter.acquire("beto")).doesNotThrowAnyException();

    advance(Duration.ofSeconds(41));
    assertThatCode(() -> limiter.acquire("ana")).doesNotThrowAnyException();
  }

  @Test
  void zeroOrLessTurnsTheLimitOff() {
    var limiter = new ConnectionTestRateLimiter(0, clock);
    for (int i = 0; i < 50; i++) {
      limiter.acquire("ana");
    }
    assertThat(new ConnectionTestRateLimitedException(0).retryAfterSeconds()).isEqualTo(1);
  }
}
