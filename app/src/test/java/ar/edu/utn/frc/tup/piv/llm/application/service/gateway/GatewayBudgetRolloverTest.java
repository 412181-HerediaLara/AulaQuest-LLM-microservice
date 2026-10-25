package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** El presupuesto es diario: al cambiar el día UTC los contadores vuelven a
 * cero, sin reiniciar el servicio. */
class GatewayBudgetRolloverTest {

  private static final class MutableClock extends Clock {
    private Instant now;

    private MutableClock(Instant start) {
      this.now = start;
    }

    private void advance(Duration amount) {
      now = now.plus(amount);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  @Test
  void countersResetWhenTheUtcDayChanges() {
    var clock = new MutableClock(Instant.parse("2026-10-23T23:00:00Z"));
    var budget = new GatewayBudget(clock);
    budget.setLimit(ModelFunction.EMBEDDING, new GatewayBudget.Limit(10, BigDecimal.TEN));
    budget.record(ModelFunction.EMBEDDING, BigDecimal.ONE);

    clock.advance(Duration.ofHours(2));

    var snapshot = budget.snapshot(ModelFunction.EMBEDDING);
    assertThat(snapshot.calls()).isZero();
    assertThat(snapshot.costUsd()).isEqualByComparingTo("0");
    assertThat(snapshot.period()).isEqualTo(LocalDate.of(2026, 10, 24));
  }
}
