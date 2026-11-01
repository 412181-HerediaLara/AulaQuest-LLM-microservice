package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagQualityReportRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Operaciones docentes del RAG contra Postgres real (HU #4008): reporte de calidad,
 * activación (Shadow Indexing), listado de trabajos y reintento de fallos. */
class RagOperationsControllerIT extends AbstractIntegrationIT {

  private static final String RAG = "/api/llm/rag";

  @Autowired RagDocumentRepository documents;
  @Autowired RagQualityReportRepository reports;
  @Autowired RagIngestionJobRepository jobs;

  /** La cola es global: se vacía para que el reintento reclame este trabajo y no
   * uno dejado por otro IT. Documentos y reportes usan cohortes aleatorias. */
  @BeforeEach
  void clearQueue() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
  }

  /** Identidad M2M de `practice-service` delegando en el docente de la cohorte. */
  private static MockHttpServletRequestBuilder asRagTeacher(
      MockHttpServletRequestBuilder request, UUID cohort) {
    CURSOS_DEL_DOCENTE.clear();
    CURSOS_DEL_DOCENTE.add(cohort);
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.rag.query")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-User-Roles", "TEACHER")
        .header("X-Teacher-Course-Ids", cohort.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private UUID seedDocument(UUID cohort, boolean active, int chunks) {
    UUID id = UUID.randomUUID();
    ownCourse(cohort);
    documents.save(
        new RagDocument(
            new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc.pdf", 100, 2, chunks, "preview"),
            new RagDocument.Lifecycle(active)),
        "pdf".getBytes());
    return id;
  }

  private RagIngestionJob seedJob(UUID cohort, String contentId) {
    ownCourse(cohort);
    return jobs.enqueue(
            cohort,
            new RagIngestionJob.Source(
                contentId,
                SourceType.FILE,
                "/download",
                null,
                1,
                new RagIngestionJob.Correlation(null, null)))
        .orElseThrow();
  }

  @Test
  void qualityReportIsReturnedToTheTeacherOfTheCohort() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, true, 5);
    reports.save(
        new QualityReport(documentId, cohort, "mat-1", 2, 48, 1820.5, 0.004, 1, 100, true, null));

    JsonNode view =
        body(
            mvc.perform(
                    asRagTeacher(
                        get(RAG + "/documents/" + documentId + "/quality-report"), cohort))
                .andExpect(status().isOk()));

    assertThat(view.get("document_id").asText()).isEqualTo(documentId.toString());
    assertThat(view.get("content_id").asText()).isEqualTo("mat-1");
    assertThat(view.get("pages").asInt()).isEqualTo(48);
    assertThat(view.get("chars_per_page_avg").asDouble()).isEqualTo(1820.5);
    assertThat(view.get("passed").asBoolean()).isTrue();
    assertThat(view.get("evaluated_at").asText()).isNotBlank();
  }

  @Test
  void qualityReportIs404WithoutAReport() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, true, 5);

    mvc.perform(
            asRagTeacher(get(RAG + "/documents/" + documentId + "/quality-report"), cohort))
        .andExpect(status().isNotFound());
  }

  @Test
  void qualityReportIs404ForAnotherCohort() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, true, 5);
    reports.save(
        new QualityReport(documentId, cohort, "mat-1", 1, 2, 500.0, 0.01, 0, 100, true, null));

    // El docente declara OTRA cohorte: no debe ver el material ajeno (404, no 403).
    mvc.perform(
            asRagTeacher(
                get(RAG + "/documents/" + documentId + "/quality-report"), UUID.randomUUID()))
        .andExpect(status().isNotFound());
  }

  @Test
  void activatingAPendingVersionTurnsItActive() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, false, 5);

    body(mvc.perform(asRagTeacher(post(RAG + "/documents/" + documentId + "/activate"), cohort))
            .andExpect(status().isOk()));

    assertThat(documents.findById(documentId).orElseThrow().active()).isTrue();
  }

  @Test
  void activatingAnUnknownDocumentIs404() throws Exception {
    UUID cohort = UUID.randomUUID();
    mvc.perform(
            asRagTeacher(post(RAG + "/documents/" + UUID.randomUUID() + "/activate"), cohort))
        .andExpect(status().isNotFound());
  }

  @Test
  void jobsAreListedForTheCohort() throws Exception {
    UUID cohort = UUID.randomUUID();
    seedJob(cohort, "c-1");
    seedJob(cohort, "c-2");

    JsonNode list =
        body(
            mvc.perform(asRagTeacher(get(RAG + "/jobs?course_cohort_id=" + cohort), cohort))
                .andExpect(status().isOk()));

    assertThat(list.size()).isEqualTo(2);
    assertThat(list.get(0).get("state").asText()).isEqualTo("QUEUED");
    assertThat(list.get(0).get("course_cohort_id").asText()).isEqualTo(cohort.toString());
  }

  @Test
  void retryMovesAFailedJobBackToQueued() throws Exception {
    UUID cohort = UUID.randomUUID();
    RagIngestionJob job = seedJob(cohort, "c-1");
    jobs.claimNextQueued();
    jobs.markFailed(job.id(), 2, "download_error");

    JsonNode view =
        body(
            mvc.perform(asRagTeacher(post(RAG + "/jobs/" + job.id() + "/retry"), cohort))
                .andExpect(status().isOk()));

    assertThat(view.get("state").asText()).isEqualTo("QUEUED");
    assertThat(jobs.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.QUEUED);
  }

  @Test
  void retryMovesAWorkerInterruptedDeadLetterBackToQueued() throws Exception {
    UUID cohort = UUID.randomUUID();
    RagIngestionJob job = seedJob(cohort, "c-1");
    jobs.claimNextQueued();
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'DEAD_LETTER', attempts = 4,"
            + " last_error = 'WORKER_INTERRUPTED' where id = ?",
        job.id());

    JsonNode view =
        body(
            mvc.perform(asRagTeacher(post(RAG + "/jobs/" + job.id() + "/retry"), cohort))
                .andExpect(status().isOk()));

    assertThat(view.get("state").asText()).isEqualTo("QUEUED");
    assertThat(jobs.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.QUEUED);
  }

  @Test
  void retryOnANonFailedJobIs409() throws Exception {
    UUID cohort = UUID.randomUUID();
    RagIngestionJob job = seedJob(cohort, "c-1");

    mvc.perform(asRagTeacher(post(RAG + "/jobs/" + job.id() + "/retry"), cohort))
        .andExpect(status().isConflict());
  }

  @Test
  void retryOnAnUnknownJobIs404() throws Exception {
    UUID cohort = UUID.randomUUID();
    mvc.perform(asRagTeacher(post(RAG + "/jobs/" + UUID.randomUUID() + "/retry"), cohort))
        .andExpect(status().isNotFound());
  }

  @Test
  void documentsAreListedForTheCohort() throws Exception {
    UUID cohort = UUID.randomUUID();
    seedDocument(cohort, true, 5);
    seedDocument(cohort, false, 3);

    JsonNode list =
        body(
            mvc.perform(
                    asRagTeacher(get(RAG + "/documents?course_cohort_id=" + cohort), cohort))
                .andExpect(status().isOk()));

    assertThat(list.size()).isEqualTo(2);
    assertThat(list.get(0).get("filename").asText()).isEqualTo("doc.pdf");
    assertThat(list.get(0).get("source_type").asText()).isEqualTo("FILE");
    assertThat(list.get(0).get("version").asInt()).isEqualTo(1);
    assertThat(list.get(0).get("pending_reindex_chunks").asInt()).isZero();
    assertThat(list.get(0).get("created_at").asText()).isNotBlank();
  }

  @Test
  void activatingADocumentFromAnotherCohortIs404() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, false, 5);

    // El docente declara OTRA cohorte: no debe activar el material ajeno (404, no 403).
    mvc.perform(
            asRagTeacher(
                post(RAG + "/documents/" + documentId + "/activate"), UUID.randomUUID()))
        .andExpect(status().isNotFound());

    assertThat(documents.findById(documentId).orElseThrow().active()).isFalse();
  }
}
