package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseRetirement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** #3985 — retirar todo el material de un curso, sin consumidor (el evento no tiene payload). */
class RagMaterialRetirementServiceTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final RagVersionAuditPort.Actor ACTOR =
      new RagVersionAuditPort.Actor(null, "req-archivo", null);

  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final RagIngestionJobRepository jobs = mock(RagIngestionJobRepository.class);
  private final RagVersionActivationService versions = mock(RagVersionActivationService.class);
  private final RagMaterialRetirementService service =
      new RagMaterialRetirementService(documents, jobs, versions);

  private static RagDocument version(UUID id) {
    return new RagDocument(
        new RagDocument.Identity(id, COHORT, OffsetDateTime.now()),
        new RagDocument.Metadata("m.pdf", 10, 1, 2, "preview"),
        new RagDocument.Lifecycle(true));
  }

  @Test
  @DisplayName("Descarta los trabajos del curso antes de retirar cada versión, con el motivo")
  void cancelsJobsBeforeRetiringEveryVersion() {
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    when(jobs.cancelOpenForCourse(COHORT)).thenReturn(3);
    when(documents.findNotRetiredByCourse(COHORT)).thenReturn(List.of(version(a), version(b)));

    CourseRetirement result = service.retireCourse(COHORT, ACTOR, "Curso archivado");

    assertThat(result).isEqualTo(new CourseRetirement(3, 2));
    InOrder order = inOrder(jobs, versions);
    order.verify(jobs).cancelOpenForCourse(COHORT);
    order.verify(versions).retire(a, COHORT, ACTOR, "Curso archivado");
    order.verify(versions).retire(b, COHORT, ACTOR, "Curso archivado");
  }

  @Test
  @DisplayName("Un curso sin material ni trabajos no retira nada")
  void anEmptyCourseRetiresNothing() {
    when(documents.findNotRetiredByCourse(COHORT)).thenReturn(List.of());

    assertThat(service.retireCourse(COHORT, ACTOR, "Curso archivado").nothingToRetire()).isTrue();
    verify(versions, never()).retire(any(), any(), any(), any());
  }

  @Test
  void aNullCohortIsRejected() {
    assertThatThrownBy(() -> service.retireCourse(null, ACTOR, "Curso archivado"))
        .isInstanceOf(IllegalArgumentException.class);
    verify(jobs, never()).cancelOpenForCourse(any());
  }

  @Test
  @DisplayName("Retirar un material cuenta las versiones que retiró")
  void retiringAMaterialReturnsHowManyVersionsItRetired() {
    UUID a = UUID.randomUUID();
    when(documents.findNotRetiredByContent(COHORT, "cnt-1")).thenReturn(List.of(version(a)));

    assertThat(service.retireMaterial(COHORT, "cnt-1", ACTOR, "Baja")).isEqualTo(1);
    verify(versions).retire(a, COHORT, ACTOR, "Baja");
  }
}
