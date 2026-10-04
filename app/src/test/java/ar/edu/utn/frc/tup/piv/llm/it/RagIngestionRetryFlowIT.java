package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagIngestionJobWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Flujo completo de la US #4446 contra Postgres real: la cola de ingesta reintenta un fallo
 * transitorio hasta cuatro ejecuciones, agota los reintentos y deja el trabajo en DEAD_LETTER con
 * el evento de fallo en la outbox, particionado por {@code courseCohortId}.
 *
 * <p>El extractor es un mock porque lo que se prueba es la máquina de estados de la cola y la
 * outbox, no el HTTP de salida. El broker ya lo cubre {@code EventOutboxKafkaFlowIT}.
 */
@SpringBootTest(
    properties = {
      // El worker se dispara a mano: el scheduler no debe robarle el job al test.
      "llm.rag.worker-delay-ms=3600000"
    })
class RagIngestionRetryFlowIT extends AbstractIntegrationIT {

  @Autowired private RagIngestionJobRepository jobs;
  @Autowired private RagIngestionJobWorker worker;

  @MockitoBean private UrlExtractionPort urlExtraction;

  private UUID cohortId;
  private String contentId;

  @BeforeEach
  void seedMaterial() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
    cohortId = UUID.randomUUID();
    contentId = UUID.randomUUID().toString();
    when(urlExtraction.extractMainText(any())).thenThrow(transientTimeout());
  }

  @Test
  void aTransientFailureIsRetriedThreeTimesAndTheFourthAttemptEndsInTheDeadLetterQueue() {
    RagIngestionJob job = enqueued();

    tick();
    assertQueuedForRetry(job, 1, Duration.ofSeconds(30));
    skipBackoff();

    tick();
    assertQueuedForRetry(job, 2, Duration.ofMinutes(2));
    skipBackoff();

    tick();
    assertQueuedForRetry(job, 3, Duration.ofMinutes(5));
    skipBackoff();

    tick();

    RagIngestionJob finished = jobs.findById(job.id()).orElseThrow();
    assertThat(finished.state()).isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(finished.attempts()).isEqualTo(4);
    assertThat(finished.documentId()).isNull();
    // Agotados los reintentos no queda nada pendiente en la cola.
    assertThat(jobs.claimNextQueued()).isEmpty();
  }

  @Test
  void theDeadLetterEnqueuesOneFailureEventKeyedByCourseCohortId() {
    RagIngestionJob job = enqueued();

    for (int attempt = 0; attempt < 4; attempt++) {
      tick();
      skipBackoff();
    }

    Map<String, Object> outbox = outboxRow();
    assertThat(outbox).containsEntry("topic", "llm.events");
    // La clave de partición es la cohorte, no el material (AGENTS.md §2).
    assertThat(outbox).containsEntry("message_key", cohortId.toString());
    assertThat(outbox).containsEntry("event_type", "COURSE_MATERIAL_INGESTION_FAILED");

    String payload = String.valueOf(outbox.get("payload"));
    assertThat(payload)
        .contains(cohortId.toString())
        .contains(contentId)
        .contains("PERMANENT_ERROR")
        .contains("RETRIES_EXHAUSTED")
        .doesNotContain("https://x");
    assertThat(outbox.get("event_id")).isNotNull();
    // El detalle crudo sí queda en la columna interna, para soporte.
    assertThat(jobs.findById(job.id()).orElseThrow().lastError()).contains("timeout");
    // Un solo evento por trabajo: el agotamiento no publica en cada reintento.
    assertThat(outboxCount()).isEqualTo(1);
  }

  @Test
  void aPermanentFailureIsNotRetriedAtAll() {
    RagIngestionJob job = enqueued();
    doThrow(new TranscriptNotFoundException("https://x"))
        .when(urlExtraction)
        .extractMainText(any());

    tick();

    RagIngestionJob finished = jobs.findById(job.id()).orElseThrow();
    assertThat(finished.state()).isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(finished.attempts()).isEqualTo(1);
    assertThat(String.valueOf(outboxRow().get("payload"))).contains("TRANSCRIPT_UNAVAILABLE");
    assertThat(outboxCount()).isEqualTo(1);
  }

  @Test
  void theSameMaterialIsNotQueuedTwiceWhileItWaits() {
    enqueued();

    assertThat(enqueue()).isEmpty();
    assertThat(countJobs()).isEqualTo(1);
  }

  @Test
  void theSameMaterialCanBeQueuedAgainAfterItFinished() {
    RagIngestionJob job = enqueued();
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'SUCCEEDED', updated_at = now() where id = ?",
        job.id());

    assertThat(enqueue()).isPresent();
  }

  private static RuntimeException transientTimeout() {
    return new UncheckedIOException(new SocketTimeoutException("timeout"));
  }

  private Optional<RagIngestionJob> enqueue() {
    return jobs.enqueue(
        cohortId,
        new RagIngestionJob.Source(
            contentId,
            SourceType.LINK,
            "https://x",
            null,
            1,
            new RagIngestionJob.Correlation("tp", "req")));
  }

  private RagIngestionJob enqueued() {
    return enqueue().orElseThrow();
  }

  /** Una corrida del worker, sin comprimir el tiempo. */
  private void tick() {
    worker.processNext();
  }

  /** Comprime el backoff: las esperas reales son de 30 s, 2 min y 5 min y un test no puede
   * esperar eso, así que se adelanta el reloj de la cola y nada más. */
  private void skipBackoff() {
    jdbc.update(
        "update llm.rag_ingestion_jobs set next_attempt_at = now() - interval '1 second' where state"
            + " = 'QUEUED'");
  }

  private void assertQueuedForRetry(
      RagIngestionJob job, int expectedAttempts, Duration backoff) {
    RagIngestionJob found = jobs.findById(job.id()).orElseThrow();
    assertThat(found.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(found.attempts()).isEqualTo(expectedAttempts);
    // next_attempt_at no es parte del dominio: se lee de la fila, que es lo que el
    // worker realmente persistió.
    OffsetDateTime nextAttemptAt =
        jdbc.queryForObject(
            "select next_attempt_at from llm.rag_ingestion_jobs where id = ?",
            OffsetDateTime.class,
            job.id());
    long waitSeconds = Duration.between(OffsetDateTime.now(), nextAttemptAt).toSeconds();
    assertThat(waitSeconds)
        .as("espera antes del reintento %s", expectedAttempts)
        .isBetween(backoff.toSeconds() - 5, backoff.toSeconds());
  }

  private Map<String, Object> outboxRow() {
    return jdbc.queryForMap(
        "select event_id, topic, message_key, event_type, payload from llm.event_outbox where"
            + " event_type = 'COURSE_MATERIAL_INGESTION_FAILED' and message_key = ?",
        cohortId.toString());
  }

  private int outboxCount() {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from llm.event_outbox where event_type ="
                + " 'COURSE_MATERIAL_INGESTION_FAILED' and message_key = ?",
            Integer.class,
            cohortId.toString());
    return count == null ? 0 : count;
  }

  private int countJobs() {
    Integer count =
        jdbc.queryForObject("select count(*) from llm.rag_ingestion_jobs", Integer.class);
    return count == null ? 0 : count;
  }
}