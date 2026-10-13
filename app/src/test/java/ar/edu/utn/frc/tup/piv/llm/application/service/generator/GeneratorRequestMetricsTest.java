package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** Métrica de pedidos rechazados: un contador por motivo, nunca por texto. */
class GeneratorRequestMetricsTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final GeneratorRequestMetrics metrics = new GeneratorRequestMetrics(registry);

  @Test
  void eachReasonCountsOnItsOwnCounter() {
    metrics.recordRejection(GeneratorRequestMetrics.UNTRUSTED_TEXT);
    metrics.recordRejection(GeneratorRequestMetrics.VALIDATION);
    metrics.recordRejection(GeneratorRequestMetrics.VALIDATION);

    assertThat(rejections(GeneratorRequestMetrics.UNTRUSTED_TEXT)).isEqualTo(1.0);
    assertThat(rejections(GeneratorRequestMetrics.VALIDATION)).isEqualTo(2.0);
  }

  @Test
  void withoutARegistryNothingIsRecordedAndNothingFails() {
    var withoutMeters = new GeneratorRequestMetrics();

    withoutMeters.recordRejection(GeneratorRequestMetrics.UNTRUSTED_TEXT);

    assertThat(registry.getMeters()).isEmpty();
  }

  private double rejections(String reason) {
    Counter counter =
        registry
            .find(GeneratorRequestMetrics.REJECTIONS)
            .tag("reason", reason)
            .counter();
    return counter == null ? 0 : counter.count();
  }
}
