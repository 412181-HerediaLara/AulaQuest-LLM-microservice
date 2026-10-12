package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagIngestionJobWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * HU #3964 con Postgres real: el resultado de la ingesta por referencia sale por el outbox hacia
 * Tema 02 (#7444, #7610). Del almacenamiento solo se simula la descarga; la extracción del PDF, el
 * indexado y el outbox son los reales.
 *
 * <p>Mismas propiedades y beans que {@link RagIngestionRetryFlowIT}, para que reutilicen el
 * contexto de Spring: cada contexto extra abre su propio pool de Postgres.
 */
@SpringBootTest(
    properties = {
      // El worker se dispara a mano: el scheduler no debe robarle el job al test.
      "llm.rag.worker-delay-ms=3600000",
      "llm.rag.worker-initial-delay-ms=3600000"
    })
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

  @MockitoBean private UrlExtractionPort urlExtraction;
  @MockitoBean private ObjectDownloadPort objectDownload;
  @MockitoSpyBean private KafkaEventProducer eventProducer;

  private UUID cohortId;
  private String materialId;

  @BeforeEach
  void freshMaterial() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
    cohortId = UUID.randomUUID();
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
    assertThat(payload.path("materialId").asText()).isEqualTo(materialId);
    assertThat(payload.path("version").asInt()).isEqualTo(1);
    assertThat(payload.path("courseCohortId").asText()).isEqualTo(cohortId.toString());
    assertThat(payload.path("chunkCount").asInt()).isPositive().isEqualTo(chunkCount);
    assertThat(String.valueOf(event.get("request_id"))).isEqualTo("req-" + materialId);
    assertThat(String.valueOf(event.get("traceparent"))).contains(TRACE_ID);
    assertThat(outbox("COURSE_MATERIAL_INGESTION_FAILED")).isEmpty();
  }

  private RagIngestionJob enqueued(byte[] pdf, String declaredHash) {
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
                "application/pdf",
                "apunte.pdf",
                (long) pdf.length,
                null,
                null,
                null))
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
