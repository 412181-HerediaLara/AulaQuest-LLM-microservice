package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * HU #3978, tarea #3983 con Postgres real: retirar una versión (por el docente o porque Cursos dio
 * de baja el material) invalida la caché de la cohorte; la misma pregunta deja de salir de caché y
 * no cita lo retirado. La activación ya la cubre RagShadowIndexingFlowIT (#4664).
 */
@DisplayName("#3983 — Caché invalidada al retirar una versión")
class RagRetirementCacheIT extends AbstractIntegrationIT {

  private static final String QUESTION = "¿Qué es una cola de prioridad y cómo se implementa?";
  private static final String TEXT =
      QUESTION
          + " Apunte de colas de prioridad con heap binario, con el detalle suficiente para superar"
          + " el umbral de calidad de la ingesta y generar al menos un fragmento indexable.";

  @Autowired RagMaterialIndexer indexer;
  @Autowired RagIngestionJobRepository jobQueue;
  @Autowired RagDocumentRepository documents;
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

  private RagDocument ingest(String contentId, int version, String text) {
    RagIngestionJob job =
        jobQueue
            .enqueue(
                cohort,
                new RagIngestionJob.Source(contentId, SourceType.LINK, "https://x", null, version, null))
            .orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    RagDocument document = indexer.ingestText(jobQueue.findById(job.id()).orElseThrow(),
        List.of(new ExtractedPage(1, text))).document();
    jobQueue.markSucceeded(job.id(), document.id());
    return document;
  }

  private JsonNode chat(UUID documentId) throws Exception {
    return body(
        mvc.perform(
                TutorRagIT.cohortTeacher(
                        TutorRagIT.practiceAs(UUID.randomUUID(), post("/api/llm/rag/chat")), cohort)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(
                        "{\"course_cohort_id\":\"" + cohort + "\",\"learner_id\":\""
                            + UUID.randomUUID() + "\",\"document_ids\":[\"" + documentId
                            + "\"],\"pregunta\":\"" + QUESTION + "\"}"))
            .andExpect(status().isOk()));
  }

  @Test
  @DisplayName("Pregunta cacheada → el docente retira la versión → no sale de caché ni la cita")
  void retiringByTheTeacherDropsTheCachedAnswer() throws Exception {
    RagDocument v1 = ingest("cnt-3983-a", 1, TEXT);
    assertThat(chat(v1.id()).path("cached").asBoolean()).isFalse();
    assertThat(chat(v1.id()).path("cached").asBoolean()).isTrue();

    mvc.perform(
            TutorRagIT.cohortTeacher(
                TutorRagIT.practice(delete("/api/llm/rag/documents/" + v1.id())), cohort))
        .andExpect(status().isNoContent());

    assertThat(guardrail.getCachedResponse(cohort + "|" + v1.id(), QUESTION)).isEmpty();
    JsonNode after = chat(v1.id());
    assertThat(after.path("cached").asBoolean()).isFalse();
    assertThat(after.path("estado").asText()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(after.path("fuentes")).isEmpty();
  }

  @Test
  @DisplayName("La baja de Cursos retira todas las versiones, cancela lo pendiente y purga la caché")
  void aRemovedMaterialRetiresEveryVersionAndDropsTheCache() throws Exception {
    RagDocument v1 = ingest("cnt-3983-b", 1, TEXT);
    RagDocument v2 = ingest("cnt-3983-b", 2, TEXT + " Segunda versión del apunte.");
    RagIngestionJob pending =
        jobQueue
            .enqueue(
                cohort,
                new RagIngestionJob.Source("cnt-3983-b", SourceType.LINK, "https://x", null, 3, null))
            .orElseThrow();
    assertThat(chat(v1.id()).path("cached").asBoolean()).isFalse();
    assertThat(chat(v1.id()).path("cached").asBoolean()).isTrue();

    int retired =
        retirement.retireMaterial(
            cohort,
            "cnt-3983-b",
            new RagVersionAuditPort.Actor(null, "req-baja", null),
            "Material dado de baja en Cursos (COURSE_MATERIAL_REMOVED)");

    assertThat(retired).isEqualTo(2);
    assertThat(documents.isRetired(v1.id())).isTrue();
    assertThat(documents.isRetired(v2.id())).isTrue();
    assertThat(jobQueue.findById(pending.id()).orElseThrow().state().name()).isEqualTo("DEAD_LETTER");
    assertThat(guardrail.getCachedResponse(cohort + "|" + v1.id(), QUESTION)).isEmpty();
    assertThat(chat(v1.id()).path("estado").asText()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(audit.findByMaterial(cohort, "cnt-3983-b"))
        .filteredOn(r -> r.transition().to() == MaterialVersionState.RETIRED)
        .extracting(r -> r.transition().from(), r -> r.transition().actor().requestId())
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(MaterialVersionState.ACTIVE, "req-baja"),
            org.assertj.core.groups.Tuple.tuple(MaterialVersionState.READY, "req-baja"));
  }
}
