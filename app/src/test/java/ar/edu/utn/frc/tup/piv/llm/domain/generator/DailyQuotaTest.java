package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class DailyQuotaTest {

  private final DailyQuota quota = new DailyQuota(3);

  @Test
  void itIsExhaustedOnceTheLimitIsReached() {
    assertThat(quota.isExhausted(0)).isFalse();
    assertThat(quota.isExhausted(2)).isFalse();
    assertThat(quota.isExhausted(3)).isTrue();
    assertThat(quota.isExhausted(4)).isTrue();
  }

  @Test
  void theDayStartsAtMidnightUtc() {
    assertThat(quota.windowStart(Instant.parse("2026-10-02T15:30:00Z")))
        .isEqualTo(Instant.parse("2026-10-02T00:00:00Z"));
    assertThat(quota.windowStart(Instant.parse("2026-10-02T00:00:00Z")))
        .isEqualTo(Instant.parse("2026-10-02T00:00:00Z"));
  }

  @Test
  void theQuotaRenewsAtTheNextMidnightUtc() {
    assertThat(quota.secondsUntilReset(Instant.parse("2026-10-02T15:30:00Z")))
        .isEqualTo(8 * 3600 + 30 * 60);
    assertThat(quota.secondsUntilReset(Instant.parse("2026-10-02T00:00:00Z"))).isEqualTo(24 * 3600);
    assertThat(quota.secondsUntilReset(Instant.parse("2026-10-02T23:59:59.500Z"))).isEqualTo(1);
  }

  @Test
  void aLimitBelowOneIsRejected() {
    assertThatThrownBy(() -> new DailyQuota(0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DailyQuota(-1)).isInstanceOf(IllegalArgumentException.class);
  }
}
