package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * HU #3978, tarea #3988 con Postgres real: versionado y retiro bajo concurrencia, fallas a mitad de
 * camino y aislamiento. Forma parte de la suite rag-regression de #4004. La caché al activar con el
 * docKey viejo ya la cubre RagShadowIndexingFlowIT; acá se prueba la purga del resto de la cohorte.
 */
@Tag(RagRegressionIT.TAG)
@DisplayName("RAG-REGRESIÓN · #3988 — Versionado y retiro de material")
class RagVersioningRegressionIT extends AbstractIntegrationIT {

  private static final String QUESTION = "¿Cómo funciona una tabla hash con encadenamiento?";
  private static final String TEXT =
      QUESTION
          + " Apunte de tablas hash con encadenamiento separado, con el detalle suficiente para"
          + " superar el umbral de calidad de la ingesta y generar un fragmento indexable.";

  @Autowired RagMaterialIndexer indexer;
  @Autowired RagIngestionJobRepository jobQueue;
  @Autowired RagDocumentRepository documents;
  @Autowired RagVersionActivationService activation;
  @Autowired RagMaterialRetirementService retirement;
  @Autowired RagQueryGuardrail guardrail;
  @Autowired RagVersionAuditPort audit;

  private final UUID cohort = UUID.randomUUID();

  @BeforeEach
  void useLabSupportPolicy() {
    ownCourse(cohort);
    jdbc.update(
        "update llm.rag_support_settings set min_score = -1, top_k = 8, min_chunks = 1,"
            + " exclude_suspect_chunks = false, updated_by_user_id = null where organization_id = 'a0000000-0000-4000-8000-000000000001'");
  }

  /** Sin mocks a propósito: un @MockitoSpyBean abre otro contexto con su propio pool y la suite
   * completa se queda sin conexiones de Postgres. La falla se provoca con un trigger de test. */
  @AfterEach
  void dropFailureTrigger() {
    jdbc.execute(
        "drop trigger if exists rag_3988_fail_activation on llm.rag_version_transitions");
    jdbc.execute("drop function if exists llm.rag_3988_fail_activation()");
  }

  private RagIngestionJob job(UUID owner, String contentId, int version) {
    ownCourse(owner);
    RagIngestionJob job =
        jobQueue
            .enqueue(
                owner,
                new RagIngestionJob.Source(contentId, SourceType.LINK, "https://x", null, version, null))
            .orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    return jobQueue.findById(job.id()).orElseThrow();
  }

  private RagDocument ingest(UUID owner, String contentId, int version, String text) {
    RagIngestionJob job = job(owner, contentId, version);
    RagDocument document = indexer.ingestText(job, List.of(new ExtractedPage(1, text))).document();
    jobQueue.markSucceeded(job.id(), document.id());
    return document;
  }

  private int activeVersions(String contentId) {
    return jdbc.queryForObject(
        "select count(*) from llm.rag_documents where course_cohort_id = ? and content_id = ?"
            + " and active",
        Integer.class,
        cohort,
        contentId);
  }

  private JsonNode chat(UUID... documentIds) throws Exception {
    List<String> ids = new ArrayList<>();
    for (UUID id : documentIds) {
      ids.add("\"" + id + "\"");
    }
    return body(
        mvc.perform(
                TutorRagIT.cohortTeacher(
                        TutorRagIT.practiceAs(UUID.randomUUID(), post("/api/llm/rag/chat")), cohort)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(
                        "{\"course_cohort_id\":\"" + cohort + "\",\"learner_id\":\""
                            + UUID.randomUUID() + "\",\"document_ids\":[" + String.join(",", ids)
                            + "],\"pregunta\":\"" + QUESTION + "\"}"))
            .andExpect(status().isOk()));
  }

  @Test
  @DisplayName("Dos ingestas simultáneas del mismo material nunca dejan dos versiones activas")
  void twoConcurrentIngestionsNeverLeaveTwoActiveVersions() throws Exception {
    RagIngestionJob first = job(cohort, "cnt-3988-race", 1);
    RagIngestionJob second = job(cohort, "cnt-3988-race", 2);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    List<Future<Object>> results = new ArrayList<>();
    try {
      for (RagIngestionJob job : List.of(first, second)) {
        results.add(
            pool.submit(
                () -> {
                  start.await(5, TimeUnit.SECONDS);
                  try {
                    return indexer.ingestText(
                            job, List.of(new ExtractedPage(1, TEXT + " v" + job.version())))
                        .document();
                  } catch (RuntimeException failure) {
                    return failure;
                  }
                }));
      }
      start.countDown();
      for (Future<Object> result : results) {
        // Si chocan con el índice de V75, la perdedora se reevalúa en el indexador (PR #103):
        // ninguna de las dos ingestas falla.
        assertThat(result.get(30, TimeUnit.SECONDS)).isInstanceOf(RagDocument.class);
      }
    } finally {
      pool.shutdownNow();
    }

    // La que llega segunda queda pasiva o cede ante la activa: en ningún caso quedan dos activas.
    assertThat(activeVersions("cnt-3988-race")).isEqualTo(1);
  }

  @Test
  @DisplayName("Si la activación falla a mitad de camino se deshace todo: switch y auditoría")
  void anActivationThatFailsHalfwayIsRolledBack() {
    RagDocument v1 = ingest(cohort, "cnt-3988-rollback", 1, TEXT);
    RagDocument v2 = ingest(cohort, "cnt-3988-rollback", 2, TEXT + " Segunda versión.");
    int auditedBefore = audit.findByMaterial(cohort, "cnt-3988-rollback").size();
    // La auditoría de la versión nueva falla después del switch y de auditar la reemplazada:
    // un trigger de test rechaza solo la fila 'active' de esta cohorte.
    jdbc.execute(
        "create function llm.rag_3988_fail_activation() returns trigger language plpgsql as $$"
            + " begin if new.to_state = 'active' and new.course_cohort_id = '" + cohort + "' then"
            + " raise exception 'falla simulada después del switch'; end if; return new; end $$");
    jdbc.execute(
        "create trigger rag_3988_fail_activation before insert on llm.rag_version_transitions"
            + " for each row execute function llm.rag_3988_fail_activation()");

    assertThatThrownBy(() -> activation.activate(v2.id(), cohort))
        .hasMessageContaining("falla simulada después del switch");

    assertThat(documents.findById(v1.id()).orElseThrow().active()).isTrue();
    assertThat(documents.findById(v2.id()).orElseThrow().active()).isFalse();
    assertThat(audit.findByMaterial(cohort, "cnt-3988-rollback")).hasSize(auditedBefore);
  }

  @Test
  @DisplayName("Activar purga toda la caché de la cohorte, también la de otros materiales")
  void activatingPurgesTheWholeCohortCache() throws Exception {
    RagDocument other = ingest(cohort, "cnt-3988-otro", 1, TEXT);
    ingest(cohort, "cnt-3988-cache", 1, TEXT + " Primera.");
    RagDocument v2 = ingest(cohort, "cnt-3988-cache", 2, TEXT + " Segunda.");
    chat(other.id());
    assertThat(chat(other.id()).path("cached").asBoolean()).isTrue();

    activation.activate(v2.id(), cohort);

    assertThat(guardrail.getCachedResponse(cohort + "|" + other.id(), QUESTION)).isEmpty();
    assertThat(chat(other.id()).path("cached").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("Con el curso retirado, ninguna consulta usa su material ni sale de caché")
  void aRetiredCourseIsNeverUsedAgain() throws Exception {
    RagDocument v1 = ingest(cohort, "cnt-3988-curso", 1, TEXT);
    chat(v1.id());
    assertThat(chat(v1.id()).path("cached").asBoolean()).isTrue();

    retirement.retireCourse(cohort, RagVersionAuditPort.Actor.system(), "Curso archivado");

    JsonNode after = chat(v1.id());
    assertThat(after.path("cached").asBoolean()).isFalse();
    assertThat(after.path("estado").asText()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(documents.findActiveByCourse(cohort)).isEmpty();
  }

  @Test
  @DisplayName("Una consulta nunca cita dos versiones del material ni material de otra cohorte")
  void aQueryNeverMixesVersionsNorCohorts() throws Exception {
    RagDocument v1 = ingest(cohort, "cnt-3988-mix", 1, TEXT);
    RagDocument v2 = ingest(cohort, "cnt-3988-mix", 2, TEXT + " Segunda versión.");
    RagDocument foreign = ingest(UUID.randomUUID(), "cnt-3988-mix", 1, TEXT);
    activation.activate(v2.id(), cohort);

    JsonNode answer = chat(v1.id(), v2.id(), foreign.id());

    assertThat(answer.path("fuentes").findValuesAsText("document_id"))
        .isNotEmpty()
        .containsOnly(v2.id().toString());
  }
}
