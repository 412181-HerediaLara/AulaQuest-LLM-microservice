package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentMaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El tutor no usa documentos de secciones que el alumno no tiene disponibles. */
class TutorSectionAvailabilityTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID LEARNER = UUID.randomUUID();
  private static final CallerIdentity CALLER = CallerIdentity.ofUser(LEARNER, "req-1", null);

  private final RagActiveDocumentQueryPort documents = mock(RagActiveDocumentQueryPort.class);
  private final StudentMaterialScope students = mock(StudentMaterialScope.class);

  private TutorSectionAvailability service(Optional<TutorUnitScope> unit, boolean enabled) {
    return new TutorSectionAvailability(documents, unit, Optional.of(students), enabled);
  }

  @Test
  void withTheFilterOffTheSelectionIsReturnedUntouchedAndCursosIsNotAsked() {
    Set<UUID> selected = Set.of(UUID.randomUUID());
    var service = service(Optional.empty(), false);

    assertSame(selected, service.withoutClosedSections(COURSE, null, LEARNER, CALLER, selected));
    assertNull(service.withoutClosedSections(COURSE, null, LEARNER, CALLER, null));
    verifyNoInteractions(students);
  }

  @Test
  void withoutTheStudentScopeNothingIsRestricted() {
    var service = new TutorSectionAvailability(documents, Optional.empty(), Optional.empty(), true);

    assertNull(service.withoutClosedSections(COURSE, null, LEARNER, CALLER, null));
  }

  @Test
  void whenNothingIsClosedTheSelectionIsNotRestricted() {
    when(students.closedDocuments(COURSE, LEARNER, CALLER)).thenReturn(Set.of());

    assertNull(service(Optional.empty(), true).withoutClosedSections(COURSE, null, LEARNER, CALLER, null));
  }

  @Test
  void closedDocumentsAreRemovedFromTheSelectionAndAnEmptyResultLeavesNoneAllowed() {
    UUID open = UUID.randomUUID();
    UUID closed = UUID.randomUUID();
    when(students.closedDocuments(COURSE, LEARNER, CALLER)).thenReturn(Set.of(closed));
    var service = service(Optional.empty(), true);

    assertEquals(Set.of(open), service.withoutClosedSections(COURSE, null, LEARNER, CALLER, Set.of(open, closed)));
    assertEquals(Set.of(), service.withoutClosedSections(COURSE, null, LEARNER, CALLER, Set.of(closed)));
  }

  @Test
  void withoutSelectionTheActiveDocumentsMinusTheClosedOnesRemainAndTheUnitScopeStillApplies() {
    var unit = mock(TutorUnitScope.class);
    UUID section = UUID.randomUUID();
    UUID open = UUID.randomUUID();
    UUID closed = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    when(documents.findActiveByCourse(COURSE)).thenReturn(List.of(doc(open), doc(closed), doc(other)));
    when(students.closedDocuments(COURSE, LEARNER, CALLER)).thenReturn(Set.of(closed));
    var service = service(Optional.of(unit), true);

    when(unit.documentsFor(COURSE, section)).thenReturn(Optional.empty());
    assertEquals(Set.of(open, other), service.withoutClosedSections(COURSE, section, LEARNER, CALLER, null));

    when(unit.documentsFor(COURSE, section)).thenReturn(Optional.of(Set.of(open, closed)));
    assertEquals(Set.of(open), service.withoutClosedSections(COURSE, section, LEARNER, CALLER, null));

    assertEquals(Set.of(open, other), service.withoutClosedSections(COURSE, null, LEARNER, CALLER, null));
  }

  private static RagDocument doc(UUID id) {
    return new RagDocument(new RagDocument.Identity(id, UUID.randomUUID(), null),
        new RagDocument.Metadata("a.pdf", 0, 0, 0, null), new RagDocument.Lifecycle(true));
  }
}
