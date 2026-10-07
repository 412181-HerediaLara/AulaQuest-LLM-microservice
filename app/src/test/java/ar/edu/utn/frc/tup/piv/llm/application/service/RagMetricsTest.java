package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.time.Duration;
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
            registry.find("llm.rag.ingestion.jobs").tag("state", "failed").counter().count())
        .isEqualTo(1.0);
    assertThat(
            registry.find("llm.rag.ingestion.jobs").tag("state", "dead_letter").counter().count())
        .isEqualTo(1.0);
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
        .contains("llm_rag_ingestion_jobs_total")
        .contains("state=\"succeeded\"")
        .contains("llm_rag_ingestion_ocr_truncated_total");
  }
}
