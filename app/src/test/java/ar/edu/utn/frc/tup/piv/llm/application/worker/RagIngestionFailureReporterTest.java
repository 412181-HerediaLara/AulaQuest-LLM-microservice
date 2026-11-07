package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort.RecoveredJobs;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexedPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexingFailedPayload;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

/** El reporter es el que junta el descarte y el aviso en una sola transacción, así
 * que su contrato a probar es doble: que el evento salga con la correlación del
 * trabajo y que no contamine el MDC del hilo que lo llama. */
class RagIngestionFailureReporterTest {

  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final String REQUEST_ID = "req-1";
  private static final Duration RETRY_DELAY = Duration.ofSeconds(30);

  private final UUID cohort = UUID.randomUUID();
  private RagIngestionFailurePort jobs;
  private KafkaEventProducer eventProducer;
  private RagMetrics metrics;
  private RagIngestionFailureReporter reporter;
  private List<String> traceparentsSeenByTheOutbox;
  private List<String> requestIdsSeenByTheOutbox;

  @BeforeEach
  void setUp() {
    jobs = mock(RagIngestionFailurePort.class);
    eventProducer = mock(KafkaEventProducer.class);
    metrics = mock(RagMetrics.class);
    reporter = new RagIngestionFailureReporter(jobs, eventProducer, metrics);
    when(jobs.markDeadLetter(any(), anyInt(), any())).thenReturn(true);
    when(jobs.markFailed(any(), anyInt(), any())).thenReturn(true);
    traceparentsSeenByTheOutbox = new ArrayList<>();
    requestIdsSeenByTheOutbox = new ArrayList<>();
    // El productor real de 4 argumentos lee el MDC para la correlación: es lo que
    // se observa, en vez del traceparent que el reporter no pasa explícito.
    // enqueueResult devuelve si insertó; true = resultado nuevo.
    when(eventProducer.enqueueResultForCourse(any(), any(), any(), any(), any()))
        .thenAnswer(
            call -> {
              traceparentsSeenByTheOutbox.add(MDC.get(TraceContext.TRACEPARENT_MDC_KEY));
              requestIdsSeenByTheOutbox.add(MDC.get(TraceContext.REQUEST_ID_MDC_KEY));
              return true;
            });
  }

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  @Test
  void completingTheJobPublishesMaterialIndexedKeyedByMaterial() {
    RagIngestionJob job = aReferenceJob();
    RagDocument document = indexed(job, 7);
    when(jobs.markSucceeded(job.id(), document.id())).thenReturn(true);

    assertThat(reporter.completeAndReport(job, document, job.version())).isTrue();

    ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq(RagIngestionJobWorker.MATERIAL_INDEXED),
            payload.capture(), any());
    assertThat(payload.getValue())
        .isEqualTo(
            new MaterialIndexedPayload(
                job.contentId(), job.version(), cohort, 7));
    assertThat(traceparentsSeenByTheOutbox).containsExactly(TRACEPARENT);
    assertThat(requestIdsSeenByTheOutbox).containsExactly(REQUEST_ID);
    assertThat(MDC.get(TraceContext.TRACEPARENT_MDC_KEY)).isNull();
  }

  @Test
  void aJobThatIsNoLongerRunningPublishesNothing() {
    RagIngestionJob job = aVideoJob();
    RagDocument document = indexed(job, 3);
    when(jobs.markSucceeded(job.id(), document.id())).thenReturn(false);

    assertThat(reporter.completeAndReport(job, document, document.version())).isFalse();

    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  private RagDocument indexed(RagIngestionJob job, int chunks) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("f.pdf", 1, 1, chunks, "p", "FILE", job.version(),
            job.contentId()),
        new RagDocument.Lifecycle(true));
  }

  @Test
  void materialIndexedPublishesTheVersionTheIndexerDecidesNotTheDocuments() {
    // #7611: cuando el job queda superado por una versión activa más nueva, el
    // indexador decide reportar esa versión (que no es la del documento devuelto
    // ni, necesariamente, la del job). El reporter publica lo que le pasa el
    // indexador, no document.version().
    RagIngestionJob job = aReferenceJob();
    RagDocument stored = indexed(job, 9);
    when(jobs.markSucceeded(job.id(), stored.id())).thenReturn(true);

    assertThat(reporter.completeAndReport(job, stored, job.version() + 1)).isTrue();

    ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq(RagIngestionJobWorker.MATERIAL_INDEXED),
            payload.capture(), any());
    assertThat(payload.getValue())
        .isEqualTo(
            new MaterialIndexedPayload(
                job.contentId(), job.version() + 1, cohort, 9));
  }

  @Test
  void aSuccessfulLegacyJobPublishesNoResult() {
    // Simetría con reportFailed: un job previo al contrato (FILE sin mediaType) no
    // tiene a quién notificar su éxito. El trabajo se cierra igual.
    RagIngestionJob job = aLegacyFileJob();
    RagDocument document = indexed(job, 3);
    when(jobs.markSucceeded(job.id(), document.id())).thenReturn(true);

    assertThat(reporter.completeAndReport(job, document, job.version())).isTrue();

    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aSuccessfulSectionJobPublishesNothingFireAndForget() {
    // SDD 10: la ingesta de secciones es fire-and-forget; llm-service indexa el
    // contenido inline pero no publica MATERIAL_INDEXED a courses.events.
    RagIngestionJob job = aSectionJob();
    RagDocument document = indexed(job, 3);
    when(jobs.markSucceeded(job.id(), document.id())).thenReturn(true);

    assertThat(reporter.completeAndReport(job, document, job.version())).isTrue();

    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aFailedSectionJobPublishesNothingFireAndForget() {
    RagIngestionJob job = aSectionJob();
    reporter.discardAndReport(job, 1, "causa", "SOURCE_REJECTED");

    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aSuccessfulVideoJobPublishesMaterialIndexed() {
    // H3: un VIDEO (sin media_type) sí es del contrato y notifica a Cursos.
    RagIngestionJob job = aVideoJob();
    RagDocument document = indexed(job, 3);
    when(jobs.markSucceeded(job.id(), document.id())).thenReturn(true);

    assertThat(reporter.completeAndReport(job, document, job.version())).isTrue();

    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq(RagIngestionJobWorker.MATERIAL_INDEXED),
            any(), any());
  }

  @Test
  void aFailedVideoJobPublishesMaterialIndexingFailed() {
    RagIngestionJob job = aVideoJob();

    reporter.discardAndReport(job, 1, "sin captions", "TRANSCRIPT_UNAVAILABLE");

    // The event is scoped to the course that owns the material.
    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq(RagIngestionJobWorker.MATERIAL_INDEXING_FAILED),
            any(), eq(cohort));
  }

  @Test
  void theFailureOfAMaterialCarriesTheOrganizationOfTheMaterialsCourse() {
    // Real producer over the outbox: the event, built from the job, resolves the owner of
    // the job's course and the outbox row is written with it (PC2: NOT NULL organization_id).
    var outbox = mock(ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository.class);
    UUID organization = UUID.randomUUID();
    when(outbox.organizationOfCourse(cohort)).thenReturn(organization);
    when(outbox.insert(any(), any(), any(), any(), any())).thenReturn(true);
    var environment = mock(org.springframework.core.env.Environment.class);
    when(environment.getProperty(eq("llm.kafka.producer"), any(String.class)))
        .thenReturn("tema-07-llm-service");
    var realReporter =
        new RagIngestionFailureReporter(jobs, new KafkaEventProducer(outbox, environment), metrics);
    RagIngestionJob job = aVideoJob();

    realReporter.discardAndReport(job, 1, "sin captions", "TRANSCRIPT_UNAVAILABLE");

    ArgumentCaptor<ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope> envelope =
        ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope.class);
    verify(outbox).insert(envelope.capture(), eq(KafkaTopics.LLM_EVENTS), eq(job.contentId()), any(), any());
    assertThat(envelope.getValue().eventType()).isEqualTo(RagIngestionJobWorker.MATERIAL_INDEXING_FAILED);
    assertThat(envelope.getValue().organizationId()).isEqualTo(organization);
  }

  @Test
  void aSuccessfulLinkJobPublishesMaterialIndexed() {
    RagIngestionJob job = aLinkJob();
    RagDocument document = indexed(job, 2);
    when(jobs.markSucceeded(job.id(), document.id())).thenReturn(true);

    assertThat(reporter.completeAndReport(job, document, job.version())).isTrue();

    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq(RagIngestionJobWorker.MATERIAL_INDEXED),
            any(), any());
  }

  @Test
  void aRequeuedOrphanRecordsTheQueuedTransitionWithoutPublishing() {
    RagIngestionJob orphan = aVideoJob();
    when(jobs.recoverStaleRunning(any(), anyInt(), any()))
        .thenReturn(new RecoveredJobs(List.of(), List.of(orphan)));

    assertThat(
            reporter.recoverAndReport(
                OffsetDateTime.now().minusMinutes(15), 4, RETRY_DELAY, "PROCESSING_ERROR"))
        .isEmpty();

    verify(metrics).recordJobStateTransition(any(), eq(RagJobState.QUEUED));
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aDiscardedLegacyFileJobPublishesNoResult() {
    // Un FILE sin media_type es un job legacy: ni el fallo ni la recuperación avisan.
    reporter.discardAndReport(aLegacyFileJob(), 1, "causa", "SOURCE_REJECTED");

    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aRecoveredLegacyFileJobPublishesNoResult() {
    when(jobs.recoverStaleRunning(any(), anyInt(), any()))
        .thenReturn(new RecoveredJobs(List.of(aLegacyFileJob()), List.of()));

    reporter.recoverAndReport(
        OffsetDateTime.now().minusMinutes(15), 4, RETRY_DELAY, "PROCESSING_ERROR");

    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }
  @Test
  void reprocessingAnIndexedVersionDoesNotRecordASecondMaterialIndexed() {
    // #7611: reprocesar una versión ya anunciada no registra un segundo resultado;
    // el índice único hace que el insert no escriba (enqueueResult = false).
    RagIngestionJob job = aReferenceJob();
    RagDocument document = indexed(job, 7);
    when(jobs.markSucceeded(job.id(), document.id())).thenReturn(true);
    when(eventProducer.enqueueResultForCourse(any(), any(), any(), any(), any())).thenReturn(false);

    assertThat(reporter.completeAndReport(job, document, job.version())).isTrue();

    verify(metrics, never()).recordMaterialResult(any(), any());
  }

  @Test
  void aFailureAlreadyReportedForThatVersionDoesNotRecordASecondFailedResult() {
    // #7611: un material y versión ya fallados no vuelven a registrar el fallo.
    RagIngestionJob job = aVideoJob();
    when(eventProducer.enqueueResultForCourse(any(), any(), any(), any(), any())).thenReturn(false);

    reporter.discardAndReport(job, 1, "causa", "SOURCE_REJECTED");

    verify(jobs).markDeadLetter(job.id(), 1, "causa");
    verify(metrics, never()).recordMaterialResult(any(), any());
  }

  @Test
  void discardsTheJobAndWarnsTema02InTheSameCall() {
    RagIngestionJob job = aVideoJob();

    reporter.discardAndReport(job, 4, "el origen respondió 404", "SOURCE_REJECTED");

    verify(jobs).markDeadLetter(job.id(), 4, "el origen respondió 404");
    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq("MATERIAL_INDEXING_FAILED"),
            any(), any());
  }

  @Test
  void aRecoverableFailureMarksTheJobFailedWithoutPublishingTheEvent() {
    RagIngestionJob job = aLegacyFileJob();

    reporter.reportFailed(job, 1, "QUALITY_BELOW_THRESHOLD", "QUALITY_BELOW_THRESHOLD");

    verify(jobs).markFailed(job.id(), 1, "QUALITY_BELOW_THRESHOLD");
    // MATERIAL_INDEXING_FAILED es exclusivo de los fallos permanentes; un FAILED
    // recuperable de un job legacy no rompe el contrato (B1 PR #81).
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aQualityFailureOfAReferenceJobIsTerminalAndPublishesQualityCheckFailed() {
    // #7610: markFailed purga la URL prefirmada, así que el job por referencia no
    // se puede reintentar y Tema 02 tiene que enterarse.
    RagIngestionJob job = aReferenceJob();

    reporter.reportFailed(job, 1, "QUALITY_BELOW_THRESHOLD", "QUALITY_BELOW_THRESHOLD");

    verify(jobs).markFailed(job.id(), 1, "QUALITY_BELOW_THRESHOLD");
    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq(RagIngestionJobWorker.MATERIAL_INDEXING_FAILED),
            any(), any());
    assertThat(capturedPayload().failureReason())
        .isEqualTo(MaterialIndexingFailureReason.QUALITY_CHECK_FAILED);
  }

  @Test
  void aJobRetiredWhileProcessingPublishesNoResult() {
    // #7610: el retiro ya cerró el trabajo; ni el fallo ni la calidad publican.
    RagIngestionJob job = aReferenceJob();
    when(jobs.markDeadLetter(any(), anyInt(), any())).thenReturn(false);
    when(jobs.markFailed(any(), anyInt(), any())).thenReturn(false);

    reporter.discardAndReport(job, 1, "OBJECT_ACCESS_DENIED", "OBJECT_ACCESS_DENIED");
    reporter.reportFailed(job, 1, "QUALITY_BELOW_THRESHOLD", "QUALITY_BELOW_THRESHOLD");

    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void publishesTheMaterialAsKeySoBothResultsOfAMaterialStayOrdered() {
    // #7609: la key pasa de courseCohortId a materialId, como MATERIAL_INDEXED.
    RagIngestionJob job = aVideoJob();

    reporter.discardAndReport(job, 1, "causa", "PROCESSING_ERROR");

    verify(eventProducer)
        .enqueueResultForCourse(eq(KafkaTopics.LLM_EVENTS), eq(job.contentId()), any(), any(), any());
  }

  @Test
  void everyInternalCodeIsPublishedAsOneOfTheEightContractCodes() {
    Map<String, MaterialIndexingFailureReason> expected = new LinkedHashMap<>();
    expected.put("OBJECT_NOT_FOUND", MaterialIndexingFailureReason.OBJECT_NOT_FOUND);
    expected.put("OBJECT_ACCESS_DENIED", MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED);
    expected.put("HASH_MISMATCH", MaterialIndexingFailureReason.HASH_MISMATCH);
    expected.put("SIZE_LIMIT_EXCEEDED", MaterialIndexingFailureReason.SIZE_LIMIT_EXCEEDED);
    expected.put("UNSUPPORTED_MEDIA_TYPE", MaterialIndexingFailureReason.UNSUPPORTED_MEDIA_TYPE);
    expected.put("INVALID_FILE", MaterialIndexingFailureReason.INVALID_FILE);
    expected.put("QUALITY_BELOW_THRESHOLD", MaterialIndexingFailureReason.QUALITY_CHECK_FAILED);
    expected.put("RETRIES_EXHAUSTED", MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE);
    expected.put("PROCESSING_ERROR", MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE);
    expected.put("INVALID_SOURCE", MaterialIndexingFailureReason.INVALID_FILE);
    expected.put("TRANSCRIPT_UNAVAILABLE", MaterialIndexingFailureReason.INVALID_FILE);
    expected.put("VIDEO_DISABLED", MaterialIndexingFailureReason.INVALID_FILE);
    expected.put("SOURCE_REJECTED", MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED);
    expected.put("GATEWAY_REJECTED", MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED);
    expected.put("SOURCE_UNREACHABLE", MaterialIndexingFailureReason.OBJECT_NOT_FOUND);
    expected.put("GATEWAY_UNREACHABLE", MaterialIndexingFailureReason.OBJECT_NOT_FOUND);

    for (Map.Entry<String, MaterialIndexingFailureReason> code : expected.entrySet()) {
      org.mockito.Mockito.clearInvocations(eventProducer);
      reporter.discardAndReport(aVideoJob(), 1, "causa", code.getKey());
      assertThat(capturedPayload().failureReason()).as(code.getKey()).isEqualTo(code.getValue());
    }
    assertThat(expected.values()).containsAll(List.of(MaterialIndexingFailureReason.values()));
  }

  @Test
  void theEventCarriesTheContentAndAStableReasonButNeverTheRawMessage() {
    RagIngestionJob job = aVideoJob();

    reporter.discardAndReport(
        job, 1, "https://x fallo con detalle", "TRANSCRIPT_UNAVAILABLE");

    MaterialIndexingFailedPayload payload = capturedPayload();
    assertThat(payload.materialId()).isEqualTo(job.contentId());
    assertThat(payload.version()).isEqualTo(job.version());
    assertThat(payload.courseCohortId()).isEqualTo(cohort);
    assertThat(payload.failureReason()).isEqualTo(MaterialIndexingFailureReason.INVALID_FILE);
    assertThat(payload.toString())
        .doesNotContain("https://x")
        .doesNotContain("fallo con detalle");
  }

  @Test
  void serializesTheFailurePayloadWithSnakeCaseWireNames() {
    MaterialIndexingFailedPayload payload =
        new MaterialIndexingFailedPayload(
            "content-1", 3, cohort, MaterialIndexingFailureReason.INVALID_FILE);

    var wire = new ObjectMapper().valueToTree(payload);

    assertThat(wire.fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder(
            "material_id", "version", "course_cohort_id", "failure_reason", "sub_reason", "human_hint");
    assertThat(wire.get("material_id").asText()).isEqualTo("content-1");
    assertThat(wire.get("course_cohort_id").asText()).isEqualTo(cohort.toString());
    assertThat(wire.get("failure_reason").asText()).isEqualTo("INVALID_FILE");
    assertThat(wire.has("courseCohortId")).isFalse();
    assertThat(wire.has("materialId")).isFalse();
  }

  @Test
  void theEventInheritsTheJobsCorrelationAndNotTheCallers() {
    reporter.discardAndReport(aVideoJob(), 1, "causa", "PROCESSING_ERROR");

    assertThat(traceparentsSeenByTheOutbox).containsExactly(TRACEPARENT);
    assertThat(requestIdsSeenByTheOutbox).containsExactly(REQUEST_ID);
  }

  @Test
  void restoresTheCallersCorrelationSoTheNextJobIsNotMisreported() {
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "00-del-hilo-0000000000000001-0000000000000001-01");
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "req-del-hilo");

    reporter.discardAndReport(aVideoJob(), 1, "causa", "PROCESSING_ERROR");

    assertThat(MDC.get(TraceContext.REQUEST_ID_MDC_KEY)).isEqualTo("req-del-hilo");
    assertThat(MDC.get(TraceContext.TRACEPARENT_MDC_KEY))
        .isEqualTo("00-del-hilo-0000000000000001-0000000000000001-01");
    assertThat(traceparentsSeenByTheOutbox).containsExactly(TRACEPARENT);
  }

  @Test
  void leavesTheMdcCleanWhenTheCallerHadNoCorrelation() {
    reporter.discardAndReport(aVideoJob(), 1, "causa", "PROCESSING_ERROR");

    assertThat(MDC.get(TraceContext.REQUEST_ID_MDC_KEY)).isNull();
    assertThat(MDC.get(TraceContext.TRACEPARENT_MDC_KEY)).isNull();
  }

  @Test
  void aRecoveredJobWithoutCorrelationDoesNotFailTheWholeBatch() {
    RagIngestionJob orphan = aVideoJob();
    RagIngestionJob legacy = aVideoJobWithoutCorrelation();
    when(jobs.recoverStaleRunning(any(), anyInt(), any()))
        .thenReturn(new RecoveredJobs(List.of(orphan, legacy), List.of()));

    List<RagIngestionJob> discarded =
        reporter.recoverAndReport(
            OffsetDateTime.now().minusMinutes(15), 4, RETRY_DELAY, RagIngestionJobWorker.PROCESSING_ERROR);

    assertThat(discarded).containsExactly(orphan, legacy);
    verify(eventProducer, times(2))
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            any(),
            eq(RagIngestionJobWorker.MATERIAL_INDEXING_FAILED),
            any(), any());
    assertThat(traceparentsSeenByTheOutbox).containsExactly(TRACEPARENT, null);
  }

  @Test
  void recoveringReportsOnlyTheJobsThatTheRepositoryActuallyDiscarded() {
    when(jobs.recoverStaleRunning(any(), anyInt(), any()))
        .thenReturn(new RecoveredJobs(List.of(), List.of()));

    assertThat(
            reporter.recoverAndReport(
                OffsetDateTime.now().minusMinutes(15), 4, RETRY_DELAY, "PROCESSING_ERROR"))
        .isEmpty();
    verify(eventProducer, times(0)).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void anOrphanIsReportedAsAProcessingErrorNotAsExhaustedRetries() {
    RagIngestionJob orphan = aVideoJob();
    when(jobs.recoverStaleRunning(any(), anyInt(), any()))
        .thenReturn(new RecoveredJobs(List.of(orphan), List.of()));

    reporter.recoverAndReport(
        OffsetDateTime.now().minusMinutes(15), 4, RETRY_DELAY, RagIngestionJobWorker.PROCESSING_ERROR);

    // El material puede estar bien: un motivo del archivo induciría a Tema 02 a
    // pedir al docente que re-suba un archivo correcto.
    assertThat(capturedPayload().failureReason())
        .isEqualTo(MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE);
  }

  @Test
  void aFailedOutboxWriteRollsBackTheDeadLetterSoTema02StillGetsTheEvent() {
    // Si el reporter se tragara el fallo del outbox, el UPDATE a DEAD_LETTER
    // confirmaría y el material se perdería sin aviso. Propagar la excepción es
    // lo que hace que la transacción revierta ambas escrituras.
    doThrow(new IllegalStateException("outbox caído"))
        .when(eventProducer)
        .enqueueResultForCourse(any(), any(), any(), any(), any());

    assertThatThrownBy(() -> reporter.discardAndReport(aVideoJob(), 4, "causa", "SOURCE_REJECTED"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void oneFailedEventDoesNotStopTheRecoveryOfTheRestOfTheBatch() {
    RagIngestionJob orphan = aVideoJob();
    RagIngestionJob legacy = aVideoJobWithoutCorrelation();
    when(jobs.recoverStaleRunning(any(), anyInt(), any()))
        .thenReturn(new RecoveredJobs(List.of(orphan, legacy), List.of()));
    doThrow(new IllegalStateException("outbox caído"))
        .when(eventProducer)
        .enqueueResultForCourse(any(), any(), any(), any(), any());

    assertThatThrownBy(
            () ->
                reporter.recoverAndReport(
                    OffsetDateTime.now().minusMinutes(15),
                    4,
                    RETRY_DELAY,
                    RagIngestionJobWorker.PROCESSING_ERROR))
        .isInstanceOf(IllegalStateException.class);

    // La transacción ya salió entera: el outbox queda sin ninguno de los dos.
    verify(eventProducer, times(1)).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  private MaterialIndexingFailedPayload capturedPayload() {
    ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
    verify(eventProducer).enqueueResultForCourse(any(), any(), any(), captor.capture(), any());
    return (MaterialIndexingFailedPayload) captor.getValue();
  }

  private RagIngestionJob aVideoJob() {
    return aVideoJobWith(new RagIngestionJob.Correlation(TRACEPARENT, REQUEST_ID));
  }

  /** @return un trabajo FILE del contrato de ingesta por referencia */
  private RagIngestionJob aReferenceJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            UUID.randomUUID().toString(), SourceType.FILE, null, null, 2,
            new RagIngestionJob.Correlation(TRACEPARENT, REQUEST_ID),
            "course-materials/x/f.pdf", "a".repeat(64), "application/pdf", "f.pdf", 10L,
            null, null, null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
  }

  /** @return un trabajo FILE anterior al contrato de referencia (sin mediaType) */
  private RagIngestionJob aLegacyFileJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            UUID.randomUUID().toString(), SourceType.FILE, null, null, 1,
            new RagIngestionJob.Correlation(TRACEPARENT, REQUEST_ID)),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
  }

  /** @return un trabajo SECTION de ingesta por contenido inline (SDD 10) */
  private RagIngestionJob aSectionJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            UUID.randomUUID().toString(), SourceType.SECTION, null, null, 1,
            new RagIngestionJob.Correlation(TRACEPARENT, REQUEST_ID)),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
  }

  /** @return un trabajo LINK del contrato de ingesta por referencia (sin mediaType) */
  private RagIngestionJob aLinkJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            UUID.randomUUID().toString(), SourceType.LINK, "https://example.com/x", null, 1,
            new RagIngestionJob.Correlation(TRACEPARENT, REQUEST_ID)),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
  }

  private RagIngestionJob aVideoJobWithoutCorrelation() {
    return aVideoJobWith(new RagIngestionJob.Correlation(null, null));
  }

  private RagIngestionJob aVideoJobWith(RagIngestionJob.Correlation correlation) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "c-1",
            SourceType.VIDEO,
            "https://v",
            null,
            1,
            correlation),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 3, null, null));
  }
}
