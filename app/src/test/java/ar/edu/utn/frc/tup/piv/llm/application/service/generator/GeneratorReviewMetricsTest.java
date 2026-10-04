package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** Métrica de decisiones de revisión: una por aprobado o descartado, ninguna por pendiente. */
class GeneratorReviewMetricsTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final GeneratorReviewMetrics metrics = new GeneratorReviewMetrics(registry);

  @Test
  void approvedAndDiscardedEachCountOnce() {
    metrics.recordDecision(ReviewStatus.APPROVED);
    metrics.recordDecision(ReviewStatus.DISCARDED);
    metrics.recordDecision(ReviewStatus.DISCARDED);

    assertThat(decisions("approved")).isEqualTo(1.0);
    assertThat(decisions("discarded")).isEqualTo(2.0);
  }

  @Test
  void pendingDoesNotCount() {
    metrics.recordDecision(ReviewStatus.PENDING);

    assertThat(registry.find(GeneratorReviewMetrics.DECISIONS).counters()).isEmpty();
  }

  @Test
  void withoutARegistryNothingIsRecordedAndNothingFails() {
    var withoutMeters = new GeneratorReviewMetrics();

    withoutMeters.recordDecision(ReviewStatus.APPROVED);

    assertThat(registry.getMeters()).isEmpty();
  }

  private double decisions(String status) {
    Counter counter =
        registry
            .find(GeneratorReviewMetrics.DECISIONS)
            .tag("review_status", status)
            .counter();
    return counter == null ? 0 : counter.count();
  }
}
