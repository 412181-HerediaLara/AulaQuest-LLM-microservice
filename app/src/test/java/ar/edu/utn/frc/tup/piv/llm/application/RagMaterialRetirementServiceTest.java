package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagDocumentRetirementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialRetirementQueuePort;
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

  private final RagDocumentRetirementPort documents = mock(RagDocumentRetirementPort.class);
  private final RagMaterialRetirementQueuePort jobs = mock(RagMaterialRetirementQueuePort.class);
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
    List<RagDocument> both = List.of(version(a), version(b));
    when(documents.findNotRetiredByCourse(COHORT)).thenReturn(both);
    when(versions.retireAll(both, COHORT, ACTOR, "Curso archivado")).thenReturn(2);

    CourseRetirement result = service.retireCourse(COHORT, ACTOR, "Curso archivado");

    assertThat(result).isEqualTo(new CourseRetirement(3, 2));
    InOrder order = inOrder(jobs, versions);
    order.verify(jobs).cancelOpenForCourse(COHORT);
    order.verify(versions).retireAll(both, COHORT, ACTOR, "Curso archivado");
  }

  @Test
  @DisplayName("Un curso sin material ni trabajos no retira nada")
  void anEmptyCourseRetiresNothing() {
    when(documents.findNotRetiredByCourse(COHORT)).thenReturn(List.of());

    assertThat(service.retireCourse(COHORT, ACTOR, "Curso archivado").nothingToRetire()).isTrue();
    verify(versions, never()).retire(any(), any(), any(), any());
    verify(versions).retireAll(List.of(), COHORT, ACTOR, "Curso archivado");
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
    List<RagDocument> one = List.of(version(a));
    when(documents.findNotRetiredByContent(COHORT, "cnt-1")).thenReturn(one);
    when(versions.retireAll(one, COHORT, ACTOR, "Baja")).thenReturn(1);

    assertThat(service.retireMaterial(COHORT, "cnt-1", ACTOR, "Baja")).isEqualTo(1);
    verify(versions).retireAll(one, COHORT, ACTOR, "Baja");
  }

  @Test
  @DisplayName("El contenido compartido se retira solo si no lo enlaza otro material")
  void sharedContentIsRetiredOnlyWhenNoOtherMaterialLinksIt() {
    UUID shared = UUID.randomUUID();
    UUID own = UUID.randomUUID();
    RagDocument sharedDoc = version(shared);
    RagDocument ownDoc = version(own);
    when(documents.findNotRetiredByContent(COHORT, "cnt-2")).thenReturn(List.of(ownDoc));
    when(documents.findLinkedToContent(COHORT, "cnt-2")).thenReturn(List.of(sharedDoc));
    when(documents.activeLinks(shared)).thenReturn(1L);
    when(documents.activeLinks(own)).thenReturn(0L);
    when(versions.retireAll(List.of(ownDoc), COHORT, ACTOR, "Baja")).thenReturn(1);

    assertThat(service.retireMaterial(COHORT, "cnt-2", ACTOR, "Baja")).isEqualTo(1);
    verify(documents).removeLinksForContent(COHORT, "cnt-2");
    verify(versions).retireAll(List.of(ownDoc), COHORT, ACTOR, "Baja");
  }

  @Test
  @DisplayName("Retirar el curso limpia los enlaces material→documento")
  void retiringTheCourseRemovesItsLinks() {
    when(documents.findNotRetiredByCourse(COHORT)).thenReturn(List.of());

    service.retireCourse(COHORT, ACTOR, "Curso archivado");

    verify(documents).removeLinksForCourse(COHORT);
  }
}
