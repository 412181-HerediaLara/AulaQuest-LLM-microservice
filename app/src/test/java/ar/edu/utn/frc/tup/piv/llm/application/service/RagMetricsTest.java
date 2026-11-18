package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Prueba todas las métricas de {@link RagMetrics} sobre un registro en memoria
 * (SimpleMeterRegistry), verificando además que la etiqueta {@code reason} es de
 * cardinalidad cerrada (HU #4008, tarea #4009/#4017). */
class RagMetricsTest {

  private SimpleMeterRegistry registry;
  private RagMetrics metrics;

  @BeforeEach
  void setUp() {
    registry = new SimpleMeterRegistry();
    metrics = new RagMetrics(registry);
  }

  @Test
  void recordsIngestionPagesChunksAndDuration() {
    metrics.recordPagesExtracted(3, "file", "text");
    metrics.recordChunksCreated(12, "file");
    metrics.recordIngestionDuration(Duration.ofMillis(250), "file", "success");

    assertThat(registry.find("llm.rag.ingestion.pages").counter().count()).isEqualTo(3.0);
    assertThat(registry.find("llm.rag.ingestion.chunks").counter().count()).isEqualTo(12.0);
    assertThat(registry.find("llm.rag.ingestion.duration").timer().count()).isEqualTo(1);
  }

  @Test
  void recordsVideoTranscriptBlocked() {
    metrics.recordVideoTranscriptBlocked();

    assertThat(registry.find("llm.rag.video.transcript.blocked").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void countsPublishedMaterialsWhoseSectionWindowWasIgnored() {
    metrics.recordSectionWindowIgnored();
    metrics.recordSectionWindowIgnored();
    new RagMetrics().recordSectionWindowIgnored();

    assertThat(registry.find("llm.rag.section.availability.ignored").counter().count())
        .isEqualTo(2.0);
  }

  @Test
  void skipsVideoTranscriptBlockedWithoutARegistry() {
    new RagMetrics().recordVideoTranscriptBlocked();
    new RagMetrics().recordVideoTranscriptBlocked();
  }

  @Test
  void recordsModalityAndFallback() {
    metrics.recordModality(ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality.SIN_IA);
    metrics.recordModality(ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality.CON_IA);
    metrics.recordModality(null);
    metrics.recordFallback("embedding");
    metrics.recordFallback("model");

    assertThat(
            registry.find("llm.rag.modality").tag("mode", "sin_ia").counter().count())
        .isEqualTo(1.0);
    assertThat(
            registry.find("llm.rag.modality").tag("mode", "con_ia").counter().count())
        .isEqualTo(1.0);
    assertThat(
            registry.find("llm.rag.fallback").tag("cause", "embedding").counter().count())
        .isEqualTo(1.0);
    assertThat(registry.find("llm.rag.fallback").tag("cause", "model").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void recordsLocalRetrievalApartFromTheModality() {
    metrics.recordLocalRetrieval();

    assertThat(registry.find("llm.rag.retrieval.local").counter().count()).isEqualTo(1.0);
    assertThat(registry.find("llm.rag.modality").counter()).isNull();
  }

  @Test
  void recordsClassifiedFailuresWithClosedReasonTag() {
    metrics.recordIngestionFailure("file", RagFailureReason.fromDetails("INVALID_SOURCE"));
    metrics.recordIngestionFailure(
        "link", RagFailureReason.fromDetails("SOURCE_UNREACHABLE"));
    metrics.recordIngestionFailure("video", RagFailureReason.fromDetails("nada-conocido"));

    assertThat(
            registry
                .find("llm.rag.ingestion.failures")
                .tag("reason", "corrupted_document")
                .counter()
                .count())
        .isEqualTo(1.0);
    assertThat(
            registry
                .find("llm.rag.ingestion.failures")
                .tag("reason", "download_error")
                .counter()
                .count())
        .isEqualTo(1.0);
    assertThat(
            registry
                .find("llm.rag.ingestion.failures")
                .tag("reason", "unknown")
                .counter()
                .count())
        .isEqualTo(1.0);
    // La etiqueta no filtra identificadores: solo valores de la taxonomía cerrada.
    assertThat(RagFailureReason.fromDetails("DATABASE_ERROR").tag()).isEqualTo("storage_error");
    assertThat(RagFailureReason.fromDetails("QUALITY_BELOW_THRESHOLD").tag())
        .isEqualTo("quality_threshold");
  }

  @Test
  void exposesMaterialResultAndObservationGaugesWithoutMaterialLabels() {
    metrics.recordMaterialResult("failed", "QUALITY_CHECK_FAILED");
    metrics.recordIngestionObservation(8, 2, 1, 3, true);

    assertThat(registry.find("llm.rag.ingestion.material.results")
        .tag("outcome", "failed").tag("failure_reason", "QUALITY_CHECK_FAILED")
        .counter().count()).isEqualTo(1.0);
    assertThat(registry.find("llm.rag.ingestion.observation.results").gauge().value()).isEqualTo(8.0);
    assertThat(registry.find("llm.rag.ingestion.observation.failures").gauge().value()).isEqualTo(2.0);
    assertThat(registry.find("llm.rag.ingestion.observation.missing.results").gauge().value())
        .isEqualTo(1.0);
    assertThat(registry.find("llm.rag.ingestion.observation.outbox.delayed").gauge().value())
        .isEqualTo(3.0);
    assertThat(registry.find("llm.rag.ingestion.observation.health").gauge().value()).isEqualTo(1.0);
  }

  @Test
  void materialResultsAlwaysCarryTheFailureReasonTag() {
    // Un resultado exitoso y uno fallido comparten el mismo set de etiquetas:
    // Prometheus rechazaría la métrica si el éxito omitiera failure_reason.
    metrics.recordMaterialResult("indexed", null);
    metrics.recordMaterialResult("failed", "HASH_MISMATCH");

    assertThat(
            registry
                .find("llm.rag.ingestion.material.results")
                .tag("outcome", "indexed")
                .tag("failure_reason", "none")
                .counter()
                .count())
        .isEqualTo(1.0);
    assertThat(
            registry
                .find("llm.rag.ingestion.material.results")
                .tag("outcome", "failed")
                .tag("failure_reason", "HASH_MISMATCH")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void recordsOcrUnavailableWithAClosedReasonTag() {
    metrics.recordOcrUnavailable("data_path_missing");
    metrics.recordOcrUnavailable("language_missing");

    assertThat(
            registry
                .find("llm.rag.ocr.unavailable")
                .tag("reason", "data_path_missing")
                .counter()
                .count())
        .isEqualTo(1.0);
    assertThat(
            registry.find("llm.rag.ocr.unavailable").tag("reason", "language_missing").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void materialResultFailureSeriesCoverTheEightCanonicalCodes() {
    // El contrato con Cursos cierra failure_reason a ocho códigos canónicos; la
    // métrica que consume la alerta RagMaterialIndexingFailed debe exponerlos todos.
    assertThat(MaterialIndexingFailureReason.values()).hasSize(8);
    for (MaterialIndexingFailureReason code : MaterialIndexingFailureReason.values()) {
      metrics.recordMaterialResult("failed", code.name());
    }
    for (MaterialIndexingFailureReason code : MaterialIndexingFailureReason.values()) {
      assertThat(
              registry
                  .find("llm.rag.ingestion.material.results")
                  .tag("outcome", "failed")
                  .tag("failure_reason", code.name())
                  .counter()
                  .count())
          .as("serie para el código %s", code.name())
          .isEqualTo(1.0);
    }
  }

  @Test
  void recordsQueryAndRetrievalMetrics() {
    metrics.recordQueryDuration(Duration.ofMillis(80), "answered");
    metrics.recordRetrievalDuration(Duration.ofMillis(12), "success");
    metrics.recordSimilarityScore(0.84);
    metrics.recordChunksRetrieved(5);

    assertThat(registry.find("llm.rag.query.duration").timer().count()).isEqualTo(1);
    assertThat(registry.find("llm.rag.retrieval.duration").timer().count()).isEqualTo(1);
    assertThat(registry.find("llm.rag.retrieval.similarity").summary().count()).isEqualTo(1);
    assertThat(registry.find("llm.rag.retrieval.chunks").summary().totalAmount()).isEqualTo(5.0);
  }

  @Test
  void tracksRunningJobsWithGauge() {
    metrics.markJobRunning();
    metrics.markJobRunning();
    assertThat(registry.find("llm.rag.ingestion.running").gauge().value()).isEqualTo(2.0);

    metrics.markJobFinished();
    assertThat(registry.find("llm.rag.ingestion.running").gauge().value()).isEqualTo(1.0);
  }

  @Test
  void recordsAbstentionUnactivatedAndJobTransitions() {
    metrics.recordAbstention(RagMetrics.AbstentionReason.NO_SOURCE);
    metrics.recordUnactivatedIndexAlert();
    metrics.recordJobStateTransition(RagJobState.FAILED);
    metrics.recordJobStateTransition(RagJobState.DEAD_LETTER);

    assertThat(
            registry.find("llm.rag.abstentions").tag("reason", "blocked_no_source").counter().count())
        .isEqualTo(1.0);
    assertThat(registry.find("llm.rag.unactivated.indices").counter().count()).isEqualTo(1.0);
    assertThat(
            registry.find("llm.rag.ingestion.job.transitions").tag("state", "failed").counter().count())
        .isEqualTo(1.0);
    assertThat(
            registry.find("llm.rag.ingestion.job.transitions").tag("state", "dead_letter").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void recordsTheIngestionQueueStateAsAGaugeFromTheRealCounts() {
    metrics.recordIngestionQueueState(
        Map.of(RagJobState.QUEUED, 3L, RagJobState.RUNNING, 1L, RagJobState.FAILED, 2L));

    assertThat(registry.find("llm.rag.ingestion.jobs").tag("state", "queued").gauge().value())
        .isEqualTo(3.0);
    assertThat(registry.find("llm.rag.ingestion.jobs").tag("state", "running").gauge().value())
        .isEqualTo(1.0);
    assertThat(registry.find("llm.rag.ingestion.jobs").tag("state", "failed").gauge().value())
        .isEqualTo(2.0);

    // Al vaciarse la cola, el gauge vuelve a cero (a diferencia de un contador).
    metrics.recordIngestionQueueState(Map.of());

    assertThat(registry.find("llm.rag.ingestion.jobs").tag("state", "queued").gauge().value())
        .isZero();
    assertThat(registry.find("llm.rag.ingestion.jobs").tag("state", "running").gauge().value())
        .isZero();
    assertThat(registry.find("llm.rag.ingestion.jobs").tag("state", "failed").gauge().value())
        .isZero();
  }

  @Test
  void recordsOcrTruncation() {
    metrics.recordOcrTruncated();

    assertThat(registry.find("llm.rag.ingestion.ocr.truncated").counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void exposesTheIngestionMetricsInThePrometheusRegistry() {
    PrometheusMeterRegistry prometheus =
        new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    RagMetrics prometheusMetrics = new RagMetrics(prometheus);

    prometheusMetrics.recordPagesExtracted(2, "file", "text");
    prometheusMetrics.recordJobStateTransition(RagJobState.SUCCEEDED);
    prometheusMetrics.recordOcrTruncated();

    assertThat(prometheus.scrape())
        .contains("llm_rag_ingestion_pages_total")
        .contains("source_type=\"file\"")
        .contains("llm_rag_ingestion_job_transitions_total")
        .contains("state=\"succeeded\"")
        .contains("llm_rag_ingestion_ocr_truncated_total");
  }

  @Test
  void recordsDetailWithoutChangingTheAggregatedMetric() {
    RagMaterialMetricContext context = new RagMaterialMetricContext("material-17", 3);

    metrics.recordPagesExtracted(context, 4, "file", "text");

    assertThat(registry.find("llm.rag.ingestion.pages").counter().count()).isEqualTo(4.0);
    assertThat(registry.find("llm.rag.ingestion.material.pages")
        .tag("materialId", "material-17").tag("version", "3").counter().count())
        .isEqualTo(4.0);
  }

  @Test
  void forgetsMaterialVersionMetersWhenTheVersionLeaves() {
    RagMaterialMetricContext context = new RagMaterialMetricContext("material-9", 2);
    metrics.recordPagesExtracted(context, 3, "file", "text");

    assertThat(registry.find("llm.rag.ingestion.material.pages")
        .tag("materialId", "material-9").tag("version", "2").counter()).isNotNull();
    assertThat(registry.find("llm.rag.ingestion.material.detail.active").gauge().value())
        .isEqualTo(1.0);

    metrics.forgetMaterialVersion(context);

    assertThat(registry.find("llm.rag.ingestion.material.pages")
        .tag("materialId", "material-9").tag("version", "2").counter()).isNull();
    assertThat(registry.find("llm.rag.ingestion.material.detail.active").gauge().value())
        .isZero();

    // Olvidar algo inexistente o nulo no debe romper.
    metrics.forgetMaterialVersion(context);
    metrics.forgetMaterialVersion(null);
  }

  @Test
  void recordsEnvelopeRejectionsByClosedReason() {
    metrics.recordEventRejected("traceparent");
    metrics.recordEventRejected("traceparent");
    metrics.recordEventRejected(null);

    assertThat(registry.find("llm.rag.ingestion.events.rejected")
        .tag("reason", "traceparent").counter().count())
        .isEqualTo(2.0);
    assertThat(registry.find("llm.rag.ingestion.events.rejected").counters()).hasSize(1);
  }

  @Test
  void rejectsNewDetailPairsAtCapacityButKeepsAggregateMetrics() {
    MutableClock clock = new MutableClock(Instant.parse("2026-10-12T00:00:00Z"));
    RagMetrics limitedMetrics = new RagMetrics(registry, clock, 1, Duration.ofHours(24));

    limitedMetrics.recordPagesExtracted(new RagMaterialMetricContext("material-1", 1), 2, "file", "text");
    limitedMetrics.recordPagesExtracted(new RagMaterialMetricContext("material-2", 1), 3, "file", "text");

    assertThat(registry.find("llm.rag.ingestion.pages").counter().count()).isEqualTo(5.0);
    assertThat(registry.find("llm.rag.ingestion.material.pages").meters()).hasSize(1);
    assertThat(registry.find("llm.rag.ingestion.material.detail.omitted")
        .tag("reason", "capacity").counter().count()).isEqualTo(1.0);
    assertThat(registry.find("llm.rag.ingestion.material.detail.active").gauge().value()).isEqualTo(1.0);
  }

  @Test
  void removesOnlyInactiveDetailMetersAfterTheConfiguredTtl() {
    MutableClock clock = new MutableClock(Instant.parse("2026-10-12T00:00:00Z"));
    RagMetrics expiringMetrics = new RagMetrics(registry, clock, 2, Duration.ofHours(24));
    RagMaterialMetricContext stale = new RagMaterialMetricContext("material-stale", 1);
    RagMaterialMetricContext active = new RagMaterialMetricContext("material-active", 1);
    expiringMetrics.recordPagesExtracted(stale, 1, "file", "text");
    clock.advance(Duration.ofHours(23));
    expiringMetrics.recordPagesExtracted(active, 1, "file", "text");
    clock.advance(Duration.ofHours(2));

    expiringMetrics.removeExpiredMaterialMetrics();

    assertThat(registry.find("llm.rag.ingestion.material.pages")
        .tag("materialId", "material-stale").meters()).isEmpty();
    assertThat(registry.find("llm.rag.ingestion.material.pages")
        .tag("materialId", "material-active").meters()).hasSize(1);
    assertThat(registry.find("llm.rag.ingestion.material.detail.expired").counter().count())
        .isEqualTo(1.0);
  }

  private static final class MutableClock extends Clock {
    private Instant instant;

    MutableClock(Instant instantParam) {
      this.instant = instantParam;
    }

    void advance(Duration duration) {
      instant = instant.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
