package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseRetirement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * HU #3978, tarea #3985 con Postgres real: retirar todo el material de un curso descarta sus
 * trabajos (incluidos los FAILED), retira cada versión con auditoría y no toca otra cohorte.
 */
@DisplayName("#3985 — Retirar todo el material de un curso")
class RagCourseRetirementIT extends AbstractIntegrationIT {

  private static final RagVersionAuditPort.Actor ACTOR =
      new RagVersionAuditPort.Actor(null, "req-curso-archivado", null);
  private static final String REASON = "Curso archivado";

  @Autowired RagDocumentRepository documents;
  @Autowired RagIngestionJobRepository jobs;
  @Autowired RagMaterialRetirementService retirement;
  @Autowired RagVersionAuditPort audit;

  private final UUID cohort = UUID.randomUUID();
  private final UUID otherCohort = UUID.randomUUID();

  private UUID version(UUID owner, String contentId, int number, boolean active) {
    ownCourse(owner);
    RagDocument document =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), owner, OffsetDateTime.now()),
            new RagDocument.Metadata(contentId + ".pdf", 100, 1, 2, "preview"),
            new RagDocument.Lifecycle(active));
    documents.saveMaterial(document, source(contentId, number), "hash-" + contentId + number);
    return document.id();
  }

  private UUID job(String contentId, int number, String state) {
    ownCourse(cohort);
    RagIngestionJob job = jobs.enqueue(cohort, source(contentId, number)).orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set state = ? where id = ?", state, job.id());
    return job.id();
  }

  private static RagIngestionJob.Source source(String contentId, int number) {
    return new RagIngestionJob.Source(contentId, SourceType.LINK, "https://x", null, number, null);
  }

  @Test
  @DisplayName("Retira todas las versiones del curso, descarta sus trabajos y respeta otra cohorte")
  void retiresTheWholeCourseAndLeavesOtherCohortsAlone() {
    UUID activeA = version(cohort, "cnt-3985-a", 1, true);
    UUID readyA = version(cohort, "cnt-3985-a", 2, false);
    UUID activeB = version(cohort, "cnt-3985-b", 1, true);
    UUID queued = job("cnt-3985-c", 1, "QUEUED");
    UUID failed = job("cnt-3985-d", 1, "FAILED");
    UUID foreign = version(otherCohort, "cnt-3985-a", 1, true);

    CourseRetirement result = retirement.retireCourse(cohort, ACTOR, REASON);

    assertThat(result).isEqualTo(new CourseRetirement(2, 3));
    assertThat(documents.isRetired(activeA)).isTrue();
    assertThat(documents.isRetired(readyA)).isTrue();
    assertThat(documents.isRetired(activeB)).isTrue();
    assertThat(documents.findActiveByCourse(cohort)).isEmpty();
    assertThat(jobs.findById(queued).orElseThrow().state().name()).isEqualTo("DEAD_LETTER");
    assertThat(jobs.findById(failed).orElseThrow().state().name()).isEqualTo("DEAD_LETTER");
    assertThat(documents.isRetired(foreign)).isFalse();
    assertThat(documents.findById(foreign).orElseThrow().active()).isTrue();
    assertThat(audit.findByMaterial(cohort, "cnt-3985-a"))
        .extracting(r -> r.transition().from(), r -> r.transition().to(), r -> r.transition().reason())
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(
                MaterialVersionState.ACTIVE, MaterialVersionState.RETIRED, REASON),
            org.assertj.core.groups.Tuple.tuple(
                MaterialVersionState.READY, MaterialVersionState.RETIRED, REASON));
  }

  @Test
  @DisplayName("Repetir el retiro del curso no retira de nuevo ni duplica la auditoría")
  void retiringTheCourseTwiceIsIdempotent() {
    version(cohort, "cnt-3985-e", 1, true);
    retirement.retireCourse(cohort, ACTOR, REASON);

    CourseRetirement again = retirement.retireCourse(cohort, ACTOR, REASON);

    assertThat(again.nothingToRetire()).isTrue();
    assertThat(audit.findByMaterial(cohort, "cnt-3985-e")).hasSize(1);
  }
}
