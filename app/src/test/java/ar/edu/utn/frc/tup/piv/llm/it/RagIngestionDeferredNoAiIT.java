package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagDeferredIngestionResumeWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagIngestionJobWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Pruebas de integración para ingesta diferida, reanudación y reindex según modo del curso
 * (AC-8, AC-9, AC-10).
 */
@DisplayName("RAG · Ingesta diferida, reanudación y reindex por modo de IA (IT)")
class RagIngestionDeferredNoAiIT extends AbstractIntegrationIT {

  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  @Autowired private RagIngestionJobRepository jobs;
  @Autowired private RagIngestionJobWorker worker;
  @Autowired private RagDeferredIngestionResumeWorker resumeWorker;
  @Autowired private RagReindexService reindexService;
  @Autowired private RagDocumentRepository documents;
  @Autowired private PgVectorStoreAdapter vectorStore;
  @Autowired private RagMaterialRetirementService retirement;

  @MockitoBean private ObjectDownloadPort objectDownload;

  private UUID cohortId;
  private String materialId;

  @BeforeEach
  void setUp() {
    cohortId = UUID.randomUUID(); ownCourse(cohortId);
    ownCourse(cohortId);
    materialId = "mat-" + UUID.randomUUID();
    cleanTables();
  }

  @AfterEach
  void tearDown() {
    cleanTables();
  }

  private void cleanTables() {
    jdbc.update("delete from llm.event_outbox");
    jdbc.update("delete from llm.rag_ingestion_jobs");
    jdbc.update("delete from llm.rag_chunks");
    jdbc.update("delete from llm.rag_documents");
  }

  @Test
  void ac8_deferredIngestionWhenNoAiAndThenResumedWithAiProducesNoDuplicateEvent() throws Exception {
    // 1. Cohorte sin IA
    when(modes.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);

    byte[] content = samplePdf();
    String hash = sha256(content);
    RagIngestionJob job = enqueuePdfJob(cohortId, materialId, 1, content, hash);

    // Ejecuta el worker
    worker.processNext();

    // Verificación 1: El job queda DEFERRED_NO_AI
    Map<String, Object> jobRow =
        jdbc.queryForMap(
            "select state, no_ai_result_reported from llm.rag_ingestion_jobs where id = ?",
            job.id());
    assertThat(jobRow.get("state")).isEqualTo("DEFERRED_NO_AI");
    assertThat(jobRow.get("no_ai_result_reported")).isEqualTo(true);

    // Sin descarga ni OCR/embedder
    verify(objectDownload, never()).download(any(), any(), any());

    // Se publicó exactamente un evento MATERIAL_INDEXED con chunk_count=0
    List<Map<String, Object>> outboxRows = outbox("MATERIAL_INDEXED");
    assertThat(outboxRows).hasSize(1);
    JsonNode payload = json.readTree(outboxRows.get(0).get("payload").toString());
    assertThat(payload.get("material_id").asText()).isEqualTo(materialId);
    assertThat(payload.get("version").asInt()).isEqualTo(1);
    assertThat(payload.get("course_cohort_id").asText()).isEqualTo(cohortId.toString());
    assertThat(payload.get("chunk_count").asInt()).isZero();

    // 2. Ahora la cohorte pasa a tener IA
    when(modes.modeOf(cohortId)).thenReturn(CourseAiMode.AI_ENABLED);
    when(objectDownload.download(any(), any(), any()))
        .thenReturn(new DownloadedObject(content, hash));

    // Corre el worker de reanudación
    int resumed = resumeWorker.resumeDeferred();
    assertThat(resumed).isEqualTo(1);

    String stateAfterResume =
        jdbc.queryForObject(
            "select state from llm.rag_ingestion_jobs where id = ?", String.class, job.id());
    assertThat(stateAfterResume).isEqualTo("QUEUED");

    // Corre el worker de ingesta para procesar el trabajo reanudado
    worker.processNext();

    // Verificación 2: El trabajo pasa a SUCCEEDED y se crean chunks con embeddings
    String finalState =
        jdbc.queryForObject(
            "select state from llm.rag_ingestion_jobs where id = ?", String.class, job.id());
    assertThat(finalState).isEqualTo("SUCCEEDED");

    Integer chunkCount =
        jdbc.queryForObject(
            "select count(*) from llm.rag_chunks c join llm.rag_documents d on c.document_id = d.id"
                + " where d.course_cohort_id = ?",
            Integer.class,
            cohortId);
    assertThat(chunkCount).isGreaterThan(0);

    // NO hay segundo evento en el outbox
    List<Map<String, Object>> finalOutboxRows = outbox("MATERIAL_INDEXED");
    assertThat(finalOutboxRows).hasSize(1);
  }

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void ac8_bothNoAiAndUnknownModesDeferIngestion(CourseAiMode mode) throws Exception {
    when(modes.modeOf(cohortId)).thenReturn(mode);

    byte[] content = samplePdf();
    String hash = sha256(content);
    RagIngestionJob job = enqueuePdfJob(cohortId, materialId, 1, content, hash);

    worker.processNext();

    String state =
        jdbc.queryForObject(
            "select state from llm.rag_ingestion_jobs where id = ?", String.class, job.id());
    assertThat(state).isEqualTo("DEFERRED_NO_AI");
    verify(objectDownload, never()).download(any(), any(), any());

    List<Map<String, Object>> outboxRows = outbox("MATERIAL_INDEXED");
    assertThat(outboxRows).hasSize(1);
  }

  @Test
  void ac9_retirementOfDeferredJobCancelsIt() throws Exception {
    when(modes.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);

    byte[] content = samplePdf();
    String hash = sha256(content);
    RagIngestionJob job = enqueuePdfJob(cohortId, materialId, 1, content, hash);

    worker.processNext();

    String state =
        jdbc.queryForObject(
            "select state from llm.rag_ingestion_jobs where id = ?", String.class, job.id());
    assertThat(state).isEqualTo("DEFERRED_NO_AI");

    // Retiro del material
    retirement.retireMaterial(cohortId, materialId, RagVersionAuditPort.Actor.system(), "Baja de prueba");

    Map<String, Object> jobAfterRetire =
        jdbc.queryForMap(
            "select state, last_error, url from llm.rag_ingestion_jobs where id = ?", job.id());
    assertThat(jobAfterRetire.get("state")).isEqualTo("DEAD_LETTER");
    assertThat(jobAfterRetire.get("last_error")).isEqualTo("MATERIAL_REMOVED");
    assertThat(jobAfterRetire.get("url")).isNull();

    // No se generó ningún evento de error ni evento adicional
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).isEmpty();
  }

  @Test
  void ac9_deferredDownloadWith403FailsWithoutNewEvent() throws Exception {
    // 1. Ingesta diferida sin IA
    when(modes.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);

    byte[] content = samplePdf();
    String hash = sha256(content);
    RagIngestionJob job = enqueuePdfJob(cohortId, materialId, 1, content, hash);

    worker.processNext();
    assertThat(outbox("MATERIAL_INDEXED")).hasSize(1);

    // 2. Se activa IA pero la descarga prefirmada responde 403 Forbidden
    when(modes.modeOf(cohortId)).thenReturn(CourseAiMode.AI_ENABLED);
    when(objectDownload.download(any(), any(), any()))
        .thenThrow(new ObjectDownloadException("URL vencida", 403));

    resumeWorker.resumeDeferred();
    worker.processNext();

    // El trabajo queda en estado terminal fallido (FAILED o DEAD_LETTER)
    String terminalState =
        jdbc.queryForObject(
            "select state from llm.rag_ingestion_jobs where id = ?", String.class, job.id());
    assertThat(terminalState).isIn("FAILED", "DEAD_LETTER");

    // No debe publicarse ningún evento nuevo (ni MATERIAL_INDEXING_FAILED)
    assertThat(outbox("MATERIAL_INDEXING_FAILED")).isEmpty();
    assertThat(outbox("MATERIAL_INDEXED")).hasSize(1);
  }

  @Test
  void ac10_reindexDoesNotClaimChunksFromNonAiCohorts() {
    UUID nonAiCohort = UUID.randomUUID(); ownCourse(nonAiCohort);
    UUID aiCohort = UUID.randomUUID(); ownCourse(aiCohort);

    when(modes.modeOf(nonAiCohort)).thenReturn(CourseAiMode.NO_AI);
    when(modes.modeOf(aiCohort)).thenReturn(CourseAiMode.AI_ENABLED);

    UUID nonAiDoc = createDocumentWithPendingChunks(nonAiCohort, "fragmento sin IA");
    UUID aiDoc = createDocumentWithPendingChunks(aiCohort, "fragmento con IA");

    // Ciclo 1: reindex detecta que nonAiCohort no tiene IA, excluye su lote y embebe el de aiCohort
    int firstCycle = reindexService.reindexNextBatch();
    assertThat(firstCycle).isGreaterThanOrEqualTo(1);

    // Verificamos que el fragmento de la cohorte con IA sí fue vectorizado
    Integer aiChunksVectorized =
        jdbc.queryForObject(
            "select count(*) from llm.rag_chunks where document_id = ? and embedding is not null",
            Integer.class,
            aiDoc);
    assertThat(aiChunksVectorized).isEqualTo(1);

    // Verificamos que el fragmento de la cohorte sin IA sigue sin vector
    Integer nonAiChunksVectorized =
        jdbc.queryForObject(
            "select count(*) from llm.rag_chunks where document_id = ? and embedding is not null",
            Integer.class,
            nonAiDoc);
    assertThat(nonAiChunksVectorized).isZero();

    // Ciclo 2: dentro de la ventana de 60s, el reindex excluye a nonAiCohort en la consulta claimBatch
    int secondCycle = reindexService.reindexNextBatch();
    assertThat(secondCycle).isZero();
  }

  private UUID createDocumentWithPendingChunks(UUID cohort, String... chunkContents) {
    UUID documentId = UUID.randomUUID();
    documents.save(
        new RagDocument(
            new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc-" + documentId + ".pdf", 100, 1, chunkContents.length, "pdf"),
            new RagDocument.Lifecycle(true)),
        "dummy-pdf".getBytes());

    List<DocumentChunk> chunks = new ArrayList<>();
    for (int i = 0; i < chunkContents.length; i++) {
      chunks.add(DocumentChunk.nuevo(
          cohort,
          documentId,
          "doc-" + documentId + ".pdf",
          i + 1,
          i,
          chunkContents[i]));
    }
    vectorStore.indexChunks(documentId, chunks, null);
    return documentId;
  }

  private RagIngestionJob enqueuePdfJob(
      UUID cohort, String material, int version, byte[] content, String hash) {
    return jobs.enqueue(
            cohort,
            new RagIngestionJob.Source(
                material,
                SourceType.FILE,
                "https://storage.example/materials/" + material + ".pdf",
                null,
                version,
                new RagIngestionJob.Correlation(TRACEPARENT, "req-" + material),
                "course-materials/cohorts/" + cohort + "/" + material + ".pdf",
                hash,
                "application/pdf",
                material + ".pdf",
                (long) content.length,
                null,
                null,
                null, null, null, null, null, null))
        .orElseThrow();
  }

  private List<Map<String, Object>> outbox(String eventType) {
    return jdbc.queryForList(
        "select topic, message_key, payload::text as payload, traceparent, request_id from llm.event_outbox"
            + " where event_type = ? and payload::text like ?",
        eventType,
        "%" + materialId + "%");
  }

  private static final String LINE =
      "Las tablas hash resuelven colisiones por encadenamiento separado o direccionamiento"
          + " abierto.";

  private static byte[] samplePdf() throws IOException {
    try (PDDocument document = new PDDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 9);
        stream.setLeading(14);
        stream.newLineAtOffset(40, 750);
        for (int i = 0; i < 30; i++) {
          stream.showText(LINE);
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
