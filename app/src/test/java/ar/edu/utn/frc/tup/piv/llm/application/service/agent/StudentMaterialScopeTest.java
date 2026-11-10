package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El material del alumno sale de sus secciones disponibles; sin Cursos, el
 * alumno queda sin material y no se cachea la falla. */
class StudentMaterialScopeTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID GROUP = UUID.randomUUID();
  private static final CallerIdentity CALLER = CallerIdentity.ofUser(STUDENT, "req-1", null);
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-05T12:00:00Z"), ZoneOffset.UTC);

  private final CourseSectionsPort courses = mock(CourseSectionsPort.class);
  private final CourseRosterPort roster = mock(CourseRosterPort.class);
  private final MaterialSectionPort materials = mock(MaterialSectionPort.class);
  private final StudentMaterialScope scope =
      new StudentMaterialScope(courses, roster, materials, Duration.ofSeconds(60), CLOCK);

  @Test
  void theScopeHasTheDocumentsOfTheAvailableSectionsWithTheirUnits() {
    UUID unit1 = UUID.randomUUID();
    UUID topic = UUID.randomUUID();
    UUID groupUnit = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    UUID generalDoc = UUID.randomUUID();
    UUID foreignDoc = UUID.randomUUID();
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(unit1, null, true, true, 1, "Unidad 1"),
            new PublicSections.Section(topic, unit1, true, true, 1, "Tema"),
            new PublicSections.Section(groupUnit, null, true, true, 2, "Unidad 2")),
        Map.of(groupUnit, new PublicSections.Restriction("ALL",
            List.of(new PublicSections.Condition(PublicSections.GROUP, null, null, GROUP)), "LOCKED"))));
    when(roster.groupsOf(COURSE, STUDENT, CALLER)).thenReturn(Set.of());
    when(materials.studentDocuments(COURSE, Set.of(unit1, topic))).thenReturn(Set.of(doc, generalDoc));
    when(materials.documentSections(COURSE)).thenReturn(List.of(
        new MaterialSectionPort.DocumentSection(doc, topic),
        new MaterialSectionPort.DocumentSection(generalDoc, null),
        new MaterialSectionPort.DocumentSection(foreignDoc, groupUnit)));

    var result = scope.of(COURSE, STUDENT, CALLER);

    assertThat(result.documents()).containsExactlyInAnyOrder(doc, generalDoc);
    assertThat(result.unitOfDocument()).containsExactly(Map.entry(doc, "Unidad 1"));
    assertThat(result.units().available()).extracting(u -> u.title()).containsExactly("Unidad 1");
    assertThat(result.units().locked()).extracting(u -> u.title()).containsExactly("Unidad 2");
  }

  @Test
  void theStructureIsCachedButTheGroupsAndDocumentsAreReadEachTime() {
    UUID unit = UUID.randomUUID();
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(unit, null, true, true, 1, "Unidad 1")), Map.of()));
    when(materials.studentDocuments(eq(COURSE), any())).thenReturn(Set.of());

    scope.of(COURSE, STUDENT, CALLER);
    var second = scope.of(COURSE, STUDENT, CALLER);

    verify(courses, times(1)).structure(COURSE);
    verify(roster, times(2)).groupsOf(COURSE, STUDENT, CALLER);
    verify(materials, never()).documentSections(any());
    assertThat(second.documents()).isEmpty();
  }

  @Test
  void withoutCursosTheStudentHasNoMaterialAndTheFailureIsNotCached() {
    when(courses.structure(COURSE)).thenThrow(new IllegalStateException("caído"));

    assertThat(scope.of(COURSE, STUDENT, CALLER)).isSameAs(StudentMaterialScope.Scope.NONE);
    assertThat(scope.of(COURSE, STUDENT, CALLER)).isSameAs(StudentMaterialScope.Scope.NONE);

    verify(courses, times(2)).structure(COURSE);
    verify(materials, never()).studentDocuments(any(), any());
  }

  @Test
  void withoutTheRosterAGroupRestrictedSectionStaysClosed() {
    UUID groupUnit = UUID.randomUUID();
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(groupUnit, null, true, true, 1, "Unidad")),
        Map.of(groupUnit, new PublicSections.Restriction("ALL",
            List.of(new PublicSections.Condition(PublicSections.GROUP, null, null, GROUP))))));
    when(roster.groupsOf(COURSE, STUDENT, CALLER)).thenThrow(new IllegalStateException("401"));
    when(materials.studentDocuments(COURSE, Set.of())).thenReturn(Set.of());

    assertThat(scope.of(COURSE, STUDENT, CALLER).documents()).isEmpty();
    verify(materials).studentDocuments(COURSE, Set.of());
  }

  @Test
  void theCacheTimeToLiveMustBePositive() {
    assertThatThrownBy(() -> new StudentMaterialScope(courses, roster, materials, Duration.ZERO, CLOCK))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new StudentMaterialScope(courses, roster, materials, 30)).isNotNull();
  }

  @Test
  void aRosterWithoutGroupSupportLeavesTheStudentWithoutGroups() {
    CourseRosterPort rolesOnly = (course, caller) -> Map.of();
    assertThat(rolesOnly.groupsOf(COURSE, STUDENT, CALLER)).isEmpty();
  }

  @Test
  void aSectionWhoseDateWindowEndedLeavesItsDocumentsClosed() {
    UUID expired = UUID.randomUUID();
    UUID current = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(expired, null, true, true, 1, "Unidad 1"),
            new PublicSections.Section(current, null, true, true, 2, "Unidad 2")),
        Map.of(expired, new PublicSections.Restriction("ALL",
            List.of(new PublicSections.Condition(PublicSections.DATE,
                Instant.parse("2026-11-05T11:00:00Z"), Instant.parse("2026-11-05T11:55:00Z"))), "LOCKED"))));
    when(roster.groupsOf(COURSE, STUDENT, CALLER)).thenReturn(Set.of());
    when(materials.closedDocuments(COURSE, Set.of(current))).thenReturn(Set.of(doc));

    assertThat(scope.closedDocuments(COURSE, STUDENT, CALLER)).containsExactly(doc);
  }

  @Test
  void withoutCursosEverySectionIsClosedAndTheFailureIsNotCached() {
    when(courses.structure(COURSE)).thenThrow(new IllegalStateException("caído"));
    UUID doc = UUID.randomUUID();
    when(materials.closedDocuments(COURSE, Set.of())).thenReturn(Set.of(doc));

    assertThat(scope.closedDocuments(COURSE, STUDENT, CALLER)).containsExactly(doc);
    assertThat(scope.closedDocuments(COURSE, STUDENT, CALLER)).containsExactly(doc);

    verify(courses, times(2)).structure(COURSE);
  }
}
