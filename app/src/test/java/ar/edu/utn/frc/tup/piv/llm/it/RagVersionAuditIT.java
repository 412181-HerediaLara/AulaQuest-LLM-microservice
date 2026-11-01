package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.UncategorizedSQLException;

/**
 * HU #3978, tarea #3986 con Postgres real (V76): la ingesta, la activación y el retiro dejan su
 * transición en llm.rag_version_transitions, con quién la pidió, y la tabla no admite cambios.
 */
@DisplayName("#3986 — Auditoría de transiciones de versión")
class RagVersionAuditIT extends AbstractIntegrationIT {

  private static final String CONTENT_ID = "cnt-3986";
  private static final String TEXT =
      "Apunte de listas enlazadas con el detalle suficiente para superar el umbral de calidad de la"
          + " ingesta y generar al menos un fragmento indexable para la cohorte.";

  @Autowired RagMaterialIndexer indexer;
  @Autowired RagIngestionJobRepository jobQueue;
  @Autowired RagVersionAuditPort audit;

  private final UUID cohort = UUID.randomUUID();

  private RagDocument ingest(int version, String text) {
    ownCourse(cohort);
    RagIngestionJob job =
        jobQueue
            .enqueue(
                cohort,
                new RagIngestionJob.Source(CONTENT_ID, SourceType.LINK, "https://x", null, version, null))
            .orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    RagDocument document = indexer.ingestText(jobQueue.findById(job.id()).orElseThrow(),
        List.of(new ExtractedPage(1, text))).document();
    jobQueue.markSucceeded(job.id(), document.id());
    return document;
  }

  @Test
  @DisplayName("Ingesta, activación y retiro quedan auditados en orden y con el docente")
  void ingestionActivationAndRetirementAreAudited() throws Exception {
    RagDocument v1 = ingest(1, TEXT);
    RagDocument v2 = ingest(2, TEXT + " Segunda versión ampliada del apunte.");

    mvc.perform(
            TutorRagIT.cohortTeacher(
                    TutorRagIT.practice(post("/api/llm/rag/documents/" + v2.id() + "/activate")),
                    cohort)
                .header("X-Request-Id", "req-activa-3986"))
        .andExpect(status().isOk());
    mvc.perform(
            TutorRagIT.cohortTeacher(
                    TutorRagIT.practice(delete("/api/llm/rag/documents/" + v2.id())), cohort)
                .header("X-Request-Id", "req-retira-3986"))
        .andExpect(status().isNoContent());

    List<RagVersionAuditPort.Recorded> history = audit.findByMaterial(cohort, CONTENT_ID);

    assertThat(history)
        .extracting(
            r -> r.transition().version().version(),
            r -> r.transition().from(),
            r -> r.transition().to())
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(1, null, MaterialVersionState.READY),
            org.assertj.core.groups.Tuple.tuple(1, MaterialVersionState.READY, MaterialVersionState.ACTIVE),
            org.assertj.core.groups.Tuple.tuple(2, null, MaterialVersionState.READY),
            org.assertj.core.groups.Tuple.tuple(1, MaterialVersionState.ACTIVE, MaterialVersionState.READY),
            org.assertj.core.groups.Tuple.tuple(2, MaterialVersionState.READY, MaterialVersionState.ACTIVE),
            org.assertj.core.groups.Tuple.tuple(2, MaterialVersionState.ACTIVE, MaterialVersionState.RETIRED));
    assertThat(history.get(0).transition().actor().userId()).isNull();
    RagVersionAuditPort.Transition activation = history.get(4).transition();
    assertThat(activation.actor().userId()).isEqualTo(TEACHER);
    assertThat(activation.actor().requestId()).isEqualTo("req-activa-3986");
    assertThat(activation.version().documentId()).isEqualTo(v2.id());
    assertThat(history.get(3).transition().version().documentId()).isEqualTo(v1.id());
    assertThat(history.get(5).transition().actor().requestId()).isEqualTo("req-retira-3986");
    assertThat(history).allSatisfy(r -> assertThat(r.recordedAt()).isNotNull());
  }

  @Test
  @DisplayName("La auditoría es append-only: no se puede modificar ni borrar")
  void theAuditTrailCannotBeChangedOrDeleted() {
    ingest(1, TEXT);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update llm.rag_version_transitions set reason = 'x' where course_cohort_id = ?",
                    cohort))
        .isInstanceOf(UncategorizedSQLException.class)
        .hasMessageContaining("append-only");
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "delete from llm.rag_version_transitions where course_cohort_id = ?", cohort))
        .isInstanceOf(UncategorizedSQLException.class)
        .hasMessageContaining("append-only");
    assertThat(audit.findByMaterial(cohort, CONTENT_ID)).hasSize(2);
  }
}
