package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EvaluationMetricsTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final EvaluationMetrics metrics = new EvaluationMetrics(registry);

  @Test
  void recordScoredIncrementsAttemptsCounter() {
    metrics.recordScored(Instant.now().minusSeconds(1));
    assertThat(
            registry.counter(EvaluationMetrics.ATTEMPTS_COUNTER, "result", "scored").count())
        .isEqualTo(1.0);
  }

  @Test
  void recordScoredRecordsOneTimerSample() {
    metrics.recordScored(Instant.now().minusSeconds(1));
    assertThat(registry.timer(EvaluationMetrics.SCORE_LATENCY).count()).isEqualTo(1);
  }

  @Test
  void recordDeferredIncrementsCounterForTheGivenReason() {
    metrics.recordDeferred("MODEL_UNAVAILABLE");
    assertThat(
            registry
                .counter(EvaluationMetrics.DEFERRED_COUNTER, "reason", "MODEL_UNAVAILABLE")
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void differentReasonsAreCountedSeparately() {
    metrics.recordDeferred("MODEL_UNAVAILABLE");
    metrics.recordDeferred("INVALID_MODEL_RESPONSE");
    assertThat(
            registry
                .counter(EvaluationMetrics.DEFERRED_COUNTER, "reason", "MODEL_UNAVAILABLE")
                .count())
        .isEqualTo(1.0);
    assertThat(
            registry
                .counter(EvaluationMetrics.DEFERRED_COUNTER, "reason", "INVALID_MODEL_RESPONSE")
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void updateQueueCountsSetsGaugeValues() {
    metrics.updateQueueCounts(Map.of("DEFERRED", 3L, "RUNNING", 1L, "RETRY_EXHAUSTED", 2L));
    assertThat(
            registry.get(EvaluationMetrics.QUEUE_GAUGE).tag("state", "DEFERRED").gauge().value())
        .isEqualTo(3.0);
    assertThat(
            registry.get(EvaluationMetrics.QUEUE_GAUGE).tag("state", "RUNNING").gauge().value())
        .isEqualTo(1.0);
    assertThat(
            registry
                .get(EvaluationMetrics.QUEUE_GAUGE)
                .tag("state", "RETRY_EXHAUSTED")
                .gauge()
                .value())
        .isEqualTo(2.0);
  }

  @Test
  void latencyTimerPublishesHistogramBuckets() {
    io.micrometer.prometheusmetrics.PrometheusMeterRegistry promRegistry =
        new io.micrometer.prometheusmetrics.PrometheusMeterRegistry(
            io.micrometer.prometheusmetrics.PrometheusConfig.DEFAULT);
    EvaluationMetrics m = new EvaluationMetrics(promRegistry);
    m.recordScored(Instant.now().minusSeconds(1));
    assertThat(promRegistry.scrape()).contains("llm_evaluator_score_latency_seconds_bucket");
  }

  @Test
  void updateQueueCountsDefaultsMissingStatesToZero() {
    metrics.updateQueueCounts(Map.of("DEFERRED", 5L));
    assertThat(
            registry.get(EvaluationMetrics.QUEUE_GAUGE).tag("state", "RUNNING").gauge().value())
        .isZero();
    assertThat(
            registry
                .get(EvaluationMetrics.QUEUE_GAUGE)
                .tag("state", "RETRY_EXHAUSTED")
                .gauge()
                .value())
        .isZero();
  }

  @Test
  void releaseFailuresAreCountedAndTheOverdueAndAlarmedGaugesFollowTheLastPass() {
    metrics.recordReleaseFailure();
    metrics.recordReleaseFailure();
    metrics.updateReleaseCounts(4, 1);

    assertThat(registry.get(EvaluationMetrics.RELEASE_FAILURES_COUNTER).counter().count()).isEqualTo(2d);
    assertThat(registry.get(EvaluationMetrics.RELEASE_OVERDUE_GAUGE).gauge().value()).isEqualTo(4d);
    assertThat(registry.get(EvaluationMetrics.RELEASE_ALARMED_GAUGE).gauge().value()).isEqualTo(1d);

    metrics.updateReleaseCounts(0, 0);

    assertThat(registry.get(EvaluationMetrics.RELEASE_OVERDUE_GAUGE).gauge().value()).isZero();
  }
}
