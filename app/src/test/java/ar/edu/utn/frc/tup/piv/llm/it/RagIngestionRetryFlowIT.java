package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagIngestionJobWorker;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Flujo completo de la US #4446 contra Postgres real: la cola de ingesta reintenta un fallo
 * transitorio hasta cuatro ejecuciones, agota los reintentos y deja el trabajo en DEAD_LETTER con
 * el evento de fallo en la outbox, con key {@code materialId} (#7609).
 *
 * <p>El extractor es un mock porque lo que se prueba es la máquina de estados de la cola y la
 * outbox, no el HTTP de salida. El broker ya lo cubre {@code EventOutboxKafkaFlowIT}.
 */
class RagIngestionRetryFlowIT extends AbstractIntegrationIT {

  /** Traceparent W3C del material que encoló el trabajo (versión-traceid-parentid-flags).
   *  Con un valor no válido como {@code tp}, TraceContext cae en newRoot() y el
   *  test pasaría sin comprobar nunca el linaje real de la traza. */
  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

  private static final String PARENT_ID = "00f067aa0ba902b7";

  @Autowired private RagIngestionJobRepository jobs;
  @Autowired private RagIngestionJobWorker worker;

  @MockitoBean private UrlExtractionPort urlExtraction;
  /** Sin uso acá: iguala los beans simulados con {@link RagMaterialResultEventsIT}
   *  para que compartan el contexto de Spring. Otro contexto abre otro pool y la
   *  suite completa agota las conexiones de Postgres. */
  @MockitoBean private ObjectDownloadPort objectDownload;
  /** Espía, no mock: el outbox real escribe en la transacción del reporter y lo que
   *  se quiere probar es que un fallo suyo la revierte entera. */
  @MockitoSpyBean private KafkaEventProducer eventProducer;

  private UUID cohortId;
  private String contentId;

  @BeforeEach
  void seedMaterial() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
    cohortId = UUID.randomUUID();
    ownCourse(cohortId);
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
  void aMaterialThatEndedInDeadLetterCanBeQueuedAgainAndSucceed() {
    RagIngestionJob job = enqueued();
    for (int attempt = 0; attempt < 4; attempt++) {
      tick();
      skipBackoff();
    }
    assertThat(jobs.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.DEAD_LETTER);

    // Recuperabilidad: la URL vuelve a estar accesible y se reencola el material
    doReturn("Texto recuperado exitosamente con longitud suficiente para superar el mínimo de la ingesta y generar fragmentos.")
        .when(urlExtraction).extractMainText(any());

    RagIngestionJob reingested = jobs.enqueue(
        cohortId,
        new RagIngestionJob.Source(
            contentId,
            SourceType.LINK,
            "https://x",
            null,
            2,
            new RagIngestionJob.Correlation(TRACEPARENT, "req-2"))).orElseThrow();

    tick();

    RagIngestionJob completed = jobs.findById(reingested.id()).orElseThrow();
    assertThat(completed.state()).isEqualTo(RagJobState.SUCCEEDED);
    assertThat(completed.documentId()).isNotNull();
  }

  @Test
  void theDeadLetterEnqueuesOneFailureEventKeyedByMaterialId() {
    RagIngestionJob job = enqueued();

    for (int attempt = 0; attempt < 4; attempt++) {
      tick();
      skipBackoff();
    }

    Map<String, Object> outbox = outboxRow();
    assertThat(outbox).containsEntry("topic", "llm.events");
    // #7609: la key es el material, como en MATERIAL_INDEXED (contrato con Tema 02).
    assertThat(outbox).containsEntry("message_key", contentId);
    assertThat(outbox).containsEntry("event_type", "MATERIAL_INDEXING_FAILED");

    String payload = String.valueOf(outbox.get("payload"));
    assertThat(payload)
        .contains(cohortId.toString())
        .contains(contentId)
        .contains("EMBEDDING_UNAVAILABLE")
        .doesNotContain("https://x");
    assertThat(outbox.get("event_id")).isNotNull();
    // El worker corre en el scheduler, sin MDC: el evento sale como hijo de la
    // traza del trabajo que lo originó, no con una raíz nueva (AGENTS.md §2).
    String publishedTraceparent = String.valueOf(outbox.get("traceparent"));
    String[] published = publishedTraceparent.split("-");
    assertThat(published).as("version-traceid-parentid-flags").hasSize(4);
    assertThat(published[1]).as("mismo trace-id que el trabajo").isEqualTo(TRACE_ID);
    assertThat(published[2]).as("span propio, no el del trabajo").isNotEqualTo(PARENT_ID);
    assertThat(published[3]).as("flags heredados").isEqualTo("01");
    assertThat(TraceContext.isValidTraceparent(publishedTraceparent)).isTrue();
    assertThat(outbox).containsEntry("request_id", "req");
    // `last_error` guarda el código estable, sin mensajes crudos (finding #7).
    assertThat(jobs.findById(job.id()).orElseThrow().lastError()).contains("PROCESSING_ERROR");
    // Un solo evento por trabajo: el agotamiento no publica en cada reintento.
    assertThat(outboxCount()).isEqualTo(1);
  }

  @Test
  void theDiscardedJobIsAlsoTracedInTheDeadLetterTable() {
    RagIngestionJob job = enqueued();

    for (int attempt = 0; attempt < 4; attempt++) {
      tick();
      skipBackoff();
    }

    // CA2: el estado DEAD_LETTER solo no dice qué material se cayó ni por qué, y
    // `event_dead_letter` es de solo escritura: se consulta por SQL.
    assertThat(deadLetterRows()).hasSize(1);
    Map<String, Object> row = deadLetterRows().get(0);
    assertThat(row).containsEntry("source_topic", "courses.events");
    // El payload es JSONB: se consulta por campo, no parseando raw_value como texto.
    assertThat(row).containsEntry("job_id", job.id().toString());
    assertThat(row).containsEntry("content_id", contentId);
    assertThat(row).containsEntry("course_cohort_id", cohortId.toString());
    assertThat(row).containsEntry("attempts", "4");
    assertThat(String.valueOf(row.get("reason"))).contains("PROCESSING_ERROR");
  }

  @Test
  void aPermanentFailureIsAlsoTracedInTheDeadLetterTableOnItsFirstAttempt() {
    enqueued();
    doThrow(new TranscriptNotFoundException("https://x"))
        .when(urlExtraction)
        .extractMainText(any());

    tick();

    assertThat(deadLetterRows()).hasSize(1);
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
    // El evento lleva el código del contrato (#7609); el interno queda en last_error.
    assertThat(String.valueOf(outboxRow().get("payload"))).contains("INVALID_FILE");
    assertThat(finished.lastError()).contains("TRANSCRIPT_UNAVAILABLE");
    assertThat(outboxCount()).isEqualTo(1);
  }

  @Test
  void anOrphanedJobThatExhaustedItsAttemptsIsDiscardedAndReportedOnce() {
    RagIngestionJob job = enqueued();
    // Simula un worker que murió con el trabajo tomado: RUNNING y más viejo que
    // el umbral de 15 min del worker, con los cuatro intentos ya consumidos.
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING', attempts = 4,"
            + " updated_at = now() - interval '2 hours' where id = ?",
        job.id());

    tick();

    assertThat(jobs.findById(job.id()).orElseThrow().state())
        .isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(deadLetterRows()).hasSize(1);
    // Un fallo de plataforma y no uno del archivo: el material puede estar bien,
    // lo que se agotó fue el worker que lo tenía tomado.
    assertThat(String.valueOf(outboxRow().get("payload"))).contains("EMBEDDING_UNAVAILABLE");
    assertThat(outboxCount()).isEqualTo(1);
  }

  @Test
  void aWorkerInterruptedDeadLetterKeepsItsUrlAndCanBeRetriedToIndex() {
    RagIngestionJob job = enqueued();
    // Worker que murió con el trabajo tomado y ya consumió los cuatro intentos.
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING', attempts = 4,"
            + " updated_at = now() - interval '2 hours' where id = ?",
        job.id());

    tick();

    RagIngestionJob dead = jobs.findById(job.id()).orElseThrow();
    assertThat(dead.state()).isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(dead.lastError()).contains("WORKER_INTERRUPTED");
    assertThat(dead.source().url())
        .as("la URL se conserva para que el reintento pueda reanudar la descarga")
        .isEqualTo("https://x");

    assertThat(jobs.retryFailed(job.id())).isTrue();
    RagIngestionJob queued = jobs.findById(job.id()).orElseThrow();
    assertThat(queued.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(queued.source().url()).isEqualTo("https://x");

    doReturn(
            "Contenido del material reanudado con longitud suficiente para superar el mínimo "
                + "de fragmentación y quedar indexado correctamente.")
        .when(urlExtraction)
        .extractMainText(any());

    tick();

    RagIngestionJob finished = jobs.findById(job.id()).orElseThrow();
    assertThat(finished.state()).isEqualTo(RagJobState.SUCCEEDED);
    assertThat(finished.documentId()).isNotNull();
  }

  @Test
  void anOrphanedJobWithAttemptsLeftGoesBackToTheQueueWithoutAnyEvent() {
    RagIngestionJob job = enqueued();
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING', attempts = 1,"
            + " updated_at = now() - interval '2 hours' where id = ?",
        job.id());

    tick();

    RagIngestionJob recovered = jobs.findById(job.id()).orElseThrow();
    assertThat(recovered.state()).isEqualTo(RagJobState.QUEUED);
    // Vale 2 y no 3: la recuperación reencoló una sola vez. Antes valía 3 porque el
    // reencolado usaba next_attempt_at = now(), el mismo tick lo volvía a reclamar
    // y la recuperación consumía un intento sin que el backoff sirviera de nada.
    assertThat(recovered.attempts()).isEqualTo(2);
    // Reencolar no es fallar: avisar a Tema 02 sería ruido.
    assertThat(outboxCount()).isZero();
    assertThat(deadLetterRows()).isEmpty();
  }

  @Test
  void theSameMaterialIsNotQueuedTwiceWhileItWaits() {
    enqueued();

    assertThat(enqueue()).isEmpty();
    assertThat(countJobs()).isEqualTo(1);
  }

  @Test
  void theSameMaterialCanBeQueuedAgainAfterItFinished() {
    // Deliberado: republicar un material debe reindexarlo, así que un trabajo
    // terminado no bloquea la cola.
    RagIngestionJob job = enqueued();
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'SUCCEEDED', updated_at = now() where id = ?",
        job.id());

    assertThat(enqueue()).isPresent();
  }

  @Test
  void aMaterialThatEndedInTheDeadLetterQueueCanBeQueuedAgain() {
    // El docente corrigió o resubió el archivo: si el trabajo muerto bloqueara la
    // deduplicación, no habría forma de reprocesarlo.
    RagIngestionJob job = enqueued();
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', updated_at = now() where id = ?",
        job.id());

    assertThat(enqueue()).isPresent();
  }

  @Test
  void aFailedOutboxWriteDoesNotLeaveTheJobInTheDeadLetterQueue() {
    // El spy es el único modo de romper el outbox en un IT: la fila y el UPDATE a
    // DEAD_LETTER comparten transacción, así que si el reporter se tragara el
    // error el material quedaría descartado y Tema 02 nunca se enteraría.
    RagIngestionJob job = enqueued();
    // Fallo permanente: es el único camino que llega al reporter. Un transitorio
    // solo reencola y ni toca el outbox.
    doThrow(new TranscriptNotFoundException("https://x"))
        .when(urlExtraction)
        .extractMainText(any());
    doThrow(new IllegalStateException("outbox caído"))
        .when(eventProducer)
        .enqueueResultForCourse(any(), any(), any(), any(), any());

    assertThatThrownBy(this::tick).isInstanceOf(IllegalStateException.class);

    // La transacción revirtió el UPDATE a DEAD_LETTER: el trabajo sigue RUNNING (el
    // claim sí estaba confirmado) y lo recupera el barrido de huérfanos, en vez de
    // quedar descartado sin que Tema 02 se entere. Y el outbox, vacío.
    RagIngestionJob notDiscarded = jobs.findById(job.id()).orElseThrow();
    assertThat(notDiscarded.state()).isEqualTo(RagJobState.RUNNING);
    assertThat(outboxCount()).isZero();
    assertThat(deadLetterRows()).isEmpty();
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
            new RagIngestionJob.Correlation(TRACEPARENT, "req")));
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
        "select event_id, topic, message_key, event_type, payload, traceparent, request_id"
            + " from llm.event_outbox where"
            + " event_type = 'MATERIAL_INDEXING_FAILED' and message_key = ?",
        contentId);
  }

  /** `event_dead_letter` es append-only (V38): se filtra por la cohorte del test en vez de
   * limpiarse, así que las filas de otros ITs no interfieren. */
  private List<Map<String, Object>> deadLetterRows() {
    // Los campos salen extraídos por Postgres: `payload` es jsonb y el driver lo
    // devuelve como PGobject, no como Map.
    return jdbc.queryForList(
        "select source_topic, payload ->> 'job_id' as job_id,"
            + " payload ->> 'content_id' as content_id,"
            + " payload ->> 'course_cohort_id' as course_cohort_id,"
            + " payload ->> 'attempts' as attempts, reason from llm.event_dead_letter"
            + " where message_key = ?",
        cohortId.toString());
  }

  private int outboxCount() {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from llm.event_outbox where event_type ="
                + " 'MATERIAL_INDEXING_FAILED' and message_key = ?",
            Integer.class,
            contentId);
    return count == null ? 0 : count;
  }

  private int countJobs() {
    Integer count =
        jdbc.queryForObject("select count(*) from llm.rag_ingestion_jobs", Integer.class);
    return count == null ? 0 : count;
  }
}
