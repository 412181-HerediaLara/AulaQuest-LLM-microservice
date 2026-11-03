package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQualityService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagIngestionJobWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * HU #3964 con Postgres real: el resultado de la ingesta por referencia sale por el outbox hacia
 * Tema 02 (#7444, #7610), exactamente uno por material, o ninguno si se retiró. Del almacenamiento solo se simula la descarga; la extracción del PDF, el
 * indexado y el outbox son los reales.
 *
 * <p>Mismas propiedades y beans que {@link RagIngestionRetryFlowIT}, para que reutilicen el
 * contexto de Spring: cada contexto extra abre su propio pool de Postgres.
 */
@DisplayName("RAG · #3964 — Eventos de resultado de la ingesta por referencia")
class RagMaterialResultEventsIT extends AbstractIntegrationIT {

  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

  private static final String LINE =
      "Las tablas hash resuelven colisiones por encadenamiento separado o direccionamiento"
          + " abierto.";

  @Autowired private RagIngestionJobRepository jobs;
  @Autowired private RagIngestionJobWorker worker;
  @Autowired private RagMaterialRetirementService retirement;
  @Autowired private RagQualityService quality;

  @MockitoBean private UrlExtractionPort urlExtraction;
  @MockitoBean private ObjectDownloadPort objectDownload;
  @MockitoSpyBean private KafkaEventProducer eventProducer;

  private UUID cohortId;
  private String materialId;

  /** El umbral de calidad solo rechaza con {@code llm.rag.quality.enforce=true}
   * (falso por defecto). Se enciende sobre el bean y no por propiedad para no
   * abrir otro contexto de Spring. */
  @BeforeEach
  void enforceQuality() {
    ReflectionTestUtils.setField(quality, "enforce", true);
  }

  @AfterEach
  void restoreQuality() {
    ReflectionTestUtils.setField(quality, "enforce", false);
  }

  @BeforeEach
  void freshMaterial() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
    cohortId = UUID.randomUUID();
    ownCourse(cohortId);
    materialId = UUID.randomUUID().toString();
  }

  @Test
  @DisplayName("Indexar el material publica MATERIAL_INDEXED con key materialId y la correlación")
  void indexingTheMaterialPublishesMaterialIndexed() throws Exception {
    byte[] pdf = pdf(LINE, 40);
    RagIngestionJob job = enqueued(pdf, sha256(pdf));
    when(objectDownload.download(any(), any(), any()))
        .thenReturn(new DownloadedObject(pdf, sha256(pdf)));

    worker.processNext();

    RagIngestionJob finished = jobs.findById(job.id()).orElseThrow();
    assertThat(finished.state()).isEqualTo(RagJobState.SUCCEEDED);
    Integer chunkCount =
        jdbc.queryForObject(
            "select chunk_count from llm.rag_documents where id = ?",
            Integer.class,
            finished.documentId());
    List<Map<String, Object>> events = outbox("MATERIAL_INDEXED");
    assertThat(events).hasSize(1);
    Map<String, Object> event = events.get(0);
    assertThat(event).containsEntry("topic", "llm.events");
    assertThat(event).containsEntry("message_key", materialId);
    JsonNode payload = json.readTree(String.valueOf(event.get("payload")));
    assertThat(payload.path("material_id").asText()).isEqualTo(materialId);
    assertThat(payload.path("version").asInt()).isEqualTo(1);
    assertThat(payload.path("course_cohort_id").asText()).isEqualTo(cohortId.toString());
    assertThat(payload.path("chunk_count").asInt()).isPositive().isEqualTo(chunkCount);
    assertThat(String.valueOf(event.get("request_id"))).isEqualTo("req-" + materialId);
    assertThat(String.valueOf(event.get("traceparent"))).contains(TRACE_ID);
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).isEmpty();
  }

  @Test
  @DisplayName("Un media_type en mayúsculas se indexa igual y no cae en UNSUPPORTED_MEDIA_TYPE")
  void aMixedCaseMediaTypeIsIndexed() throws Exception {
    byte[] pdf = pdf(LINE, 40);
    RagIngestionJob job = enqueued(pdf, sha256(pdf), "Application/PDF");
    when(objectDownload.download(any(), any(), any()))
        .thenReturn(new DownloadedObject(pdf, sha256(pdf)));

    worker.processNext();

    assertThat(jobs.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.SUCCEEDED);
    assertThat(outbox("MATERIAL_INDEXED")).hasSize(1);
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).isEmpty();
  }

  @Test
  @DisplayName("El monitor distingue un resultado en outbox de un resultado ausente")
  void observationUsesOutboxEvidenceBeforeDeclaringAResultMissing() throws Exception {
    byte[] pdf = pdf(LINE, 40);
    RagIngestionJob job = enqueued(pdf, sha256(pdf));
    when(objectDownload.download(any(), any(), any()))
        .thenReturn(new DownloadedObject(pdf, sha256(pdf)));

    worker.processNext();

    OffsetDateTime now = OffsetDateTime.now();
    assertThat(jobs.observeMaterialResults(now.minusHours(1), now.plusMinutes(1)).missing()).isEmpty();
    jdbc.update(
        "delete from llm.event_outbox where message_key = ? and event_type = 'MATERIAL_INDEXED'",
        materialId);
    assertThat(jobs.observeMaterialResults(now.minusHours(1), now.plusMinutes(1)).missing())
        .extracting(RagIngestionJob::id)
        .containsExactly(job.id());
  }

  @Test
  void expiredStagingWithoutOutboxIsNotAMissingMaterialResult() throws Exception {
    byte[] pdf = pdf(LINE, 40);
    RagIngestionJob expired = enqueued(pdf, sha256(pdf));
    assertThat(jobs.claimNextQueued()).get().extracting(RagIngestionJob::id).isEqualTo(expired.id());
    assertThat(jobs.markDeadLetter(expired.id(), 0, "STAGING_EXPIRED")).isTrue();
    assertThat(outbox("MATERIAL_INDEXED")).isEmpty();
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).isEmpty();
    OffsetDateTime now = OffsetDateTime.now();
    var observation = jobs.observeMaterialResults(now.minusHours(1), now.plusMinutes(1));
    assertThat(observation.results()).isZero();
    assertThat(observation.failures()).isZero();
    assertThat(observation.missing()).isEmpty();

    RagIngestionJob failed = enqueued(pdf, sha256(pdf));
    assertThat(jobs.claimNextQueued()).get().extracting(RagIngestionJob::id).isEqualTo(failed.id());
    assertThat(jobs.markDeadLetter(failed.id(), 1, "DOWNLOAD_FAILED")).isTrue();
    observation = jobs.observeMaterialResults(now.minusHours(1), now.plusMinutes(1));
    assertThat(observation.results()).isEqualTo(1);
    assertThat(observation.failures()).isEqualTo(1);
    assertThat(observation.missing()).extracting(RagIngestionJob::id).containsExactly(failed.id());
  }

  @Test
  @DisplayName("Una falla de calidad terminal publica MATERIAL_INDEXING_FAILED QUALITY_CHECK_FAILED")
  void aTerminalQualityFailurePublishesQualityCheckFailed() throws Exception {
    byte[] pdf = pdf("Poco texto.", 1);
    RagIngestionJob job = enqueued(pdf, sha256(pdf));
    when(objectDownload.download(any(), any(), any()))
        .thenReturn(new DownloadedObject(pdf, sha256(pdf)));

    worker.processNext();

    assertThat(jobs.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.FAILED);
    assertThat(outbox("MATERIAL_INDEXED")).isEmpty();
    List<Map<String, Object>> failed = outbox("MATERIAL_INDEXING_FAILED");
    assertThat(failed).hasSize(1);
    assertThat(failed.get(0)).containsEntry("message_key", materialId);
    assertThat(json.readTree(String.valueOf(failed.get(0).get("payload")))
            .path("failure_reason").asText())
        .isEqualTo("QUALITY_CHECK_FAILED");
  }

  @Test
  @DisplayName("Reprocesar el mismo material y versión no inserta un segundo MATERIAL_INDEXED (#7611)")
  void reprocessingTheSameVersionDoesNotPublishASecondResult() throws Exception {
    byte[] pdf = pdf(LINE, 40);
    RagIngestionJob first = enqueued(pdf, sha256(pdf));
    when(objectDownload.download(any(), any(), any()))
        .thenReturn(new DownloadedObject(pdf, sha256(pdf)));

    worker.processNext();
    assertThat(jobs.findById(first.id()).orElseThrow().state()).isEqualTo(RagJobState.SUCCEEDED);

    // Cursos republica el mismo material y versión: se encola un job nuevo que
    // vuelve a indexar, pero el resultado ya emitido no se duplica.
    RagIngestionJob second = enqueued(pdf, sha256(pdf));
    worker.processNext();

    assertThat(jobs.findById(second.id()).orElseThrow().state()).isEqualTo(RagJobState.SUCCEEDED);
    assertThat(outbox("MATERIAL_INDEXED")).hasSize(1);
  }

  @Test
  @DisplayName("Reprocesar un fallo del mismo material y versión publica un solo fallo (#7611)")
  void reprocessingTheSameFailedVersionDoesNotPublishASecondFailure() throws Exception {
    byte[] pdf = pdf("Poco texto.", 1);
    RagIngestionJob first = enqueued(pdf, sha256(pdf));
    when(objectDownload.download(any(), any(), any()))
        .thenReturn(new DownloadedObject(pdf, sha256(pdf)));

    worker.processNext();
    assertThat(jobs.findById(first.id()).orElseThrow().state()).isEqualTo(RagJobState.FAILED);
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).hasSize(1);

    RagIngestionJob second = enqueued(pdf, sha256(pdf));
    worker.processNext();

    assertThat(jobs.findById(second.id()).orElseThrow().state()).isEqualTo(RagJobState.FAILED);
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).hasSize(1);
  }

  @Test
  @DisplayName("Un material retirado mientras se procesaba no publica ningún resultado")
  void aMaterialRetiredWhileProcessingPublishesNothing() throws Exception {
    byte[] pdf = pdf(LINE, 40);
    RagIngestionJob job = enqueued(pdf, sha256(pdf));
    retiredWhileDownloading(pdf);

    worker.processNext();

    assertThat(jobs.findById(job.id()).orElseThrow().state())
        .isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(outbox("MATERIAL_INDEXED")).isEmpty();
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).isEmpty();
  }

  /** Cada final posible del trabajo, con el resultado que tiene que dejar. */
  private enum Outcome {
    INDEXED(RagJobState.SUCCEEDED, 1, 0),
    ACCESS_DENIED(RagJobState.DEAD_LETTER, 0, 1),
    HASH_MISMATCH(RagJobState.DEAD_LETTER, 0, 1),
    NOT_FOUND_AFTER_RETRIES(RagJobState.DEAD_LETTER, 0, 1),
    QUALITY(RagJobState.FAILED, 0, 1),
    RETIRED(RagJobState.DEAD_LETTER, 0, 0);

    final RagJobState state;
    final int indexed;
    final int failed;

    Outcome(RagJobState stateArg, int indexedArg, int failedArg) {
      this.state = stateArg;
      this.indexed = indexedArg;
      this.failed = failedArg;
    }
  }

  @Test
  @DisplayName("Cada estado final deja exactamente un resultado, o ninguno si se retiró")
  void everyFinalStateLeavesExactlyOneResult() throws Exception {
    for (Outcome outcome : Outcome.values()) {
      freshMaterial();
      org.mockito.Mockito.reset(objectDownload);
      byte[] pdf = outcome == Outcome.QUALITY ? pdf("Poco texto.", 1) : pdf(LINE, 40);
      RagIngestionJob job = enqueued(pdf, sha256(pdf));
      switch (outcome) {
        case ACCESS_DENIED ->
            org.mockito.Mockito.doThrow(new ObjectDownloadException("rechazada", 403))
                .when(objectDownload).download(any(), any(), any());
        case NOT_FOUND_AFTER_RETRIES ->
            org.mockito.Mockito.doThrow(new ObjectDownloadException("no existe", 404))
                .when(objectDownload).download(any(), any(), any());
        case HASH_MISMATCH ->
            when(objectDownload.download(any(), any(), any()))
                .thenReturn(new DownloadedObject(pdf, "0".repeat(64)));
        case RETIRED -> retiredWhileDownloading(pdf);
        default ->
            when(objectDownload.download(any(), any(), any()))
                .thenReturn(new DownloadedObject(pdf, sha256(pdf)));
      }

      // Hasta cuatro ejecuciones: alcanza para agotar los reintentos del 404.
      for (int attempt = 0; attempt < 4; attempt++) {
        worker.processNext();
        jdbc.update(
            "update llm.rag_ingestion_jobs set next_attempt_at = now() where id = ?", job.id());
      }

      assertThat(jobs.findById(job.id()).orElseThrow().state()).as(outcome.name())
          .isEqualTo(outcome.state);
      assertThat(outbox("MATERIAL_INDEXED")).as(outcome.name()).hasSize(outcome.indexed);
      assertThat(outbox("MATERIAL_INDEXING_FAILED")).as(outcome.name())
          .hasSize(outcome.failed);
    }
  }

  /** El almacenamiento devuelve el PDF, pero mientras tanto Cursos retiró el
   * material por el mismo camino que {@code COURSE_MATERIAL_RETIRED}. */
  private void retiredWhileDownloading(byte[] pdf) {
    when(objectDownload.download(any(), any(), any()))
        .thenAnswer(
            call -> {
              retirement.retireMaterial(
                  cohortId, materialId, RagVersionAuditPort.Actor.system(), "retirado");
              return new DownloadedObject(pdf, sha256(pdf));
            });
  }

  private RagIngestionJob enqueued(byte[] pdf, String declaredHash) {
    return enqueued(pdf, declaredHash, "application/pdf");
  }

  private RagIngestionJob enqueued(byte[] pdf, String declaredHash, String mediaType) {
    return jobs.enqueue(
            cohortId,
            new RagIngestionJob.Source(
                materialId,
                SourceType.FILE,
                "https://storage.example/obj?X-Amz-Signature=x",
                null,
                1,
                new RagIngestionJob.Correlation(TRACEPARENT, "req-" + materialId),
                "course-materials/cohorts/" + cohortId + "/apunte.pdf",
                declaredHash,
                mediaType,
                "apunte.pdf",
                (long) pdf.length,
                null,
                null,
                null, null, null, null, null, null))
        .orElseThrow();
  }

  /** @return las filas del outbox del material con ese eventType */
  private List<Map<String, Object>> outbox(String eventType) {
    return jdbc.queryForList(
        "select topic, message_key, payload, traceparent, request_id from llm.event_outbox"
            + " where event_type = ? and payload::text like ?",
        eventType,
        "%" + materialId + "%");
  }

  /** @return un PDF de una página con {@code lines} renglones de {@code line} */
  private static byte[] pdf(String line, int lines) throws IOException {
    try (PDDocument document = new PDDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 9);
        stream.setLeading(14);
        stream.newLineAtOffset(40, 750);
        for (int i = 0; i < lines; i++) {
          stream.showText(line);
          stream.newLine();
        }
        stream.endText();
      }
      document.save(out);
      return out.toByteArray();
    }
  }

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }
}
