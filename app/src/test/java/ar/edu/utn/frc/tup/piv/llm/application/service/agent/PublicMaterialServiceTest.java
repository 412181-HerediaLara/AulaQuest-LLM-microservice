package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class PublicMaterialServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID OPEN = UUID.randomUUID();
  private static final UUID HIDDEN = UUID.randomUUID();
  private static final UUID DOCUMENT = UUID.randomUUID();

  private final CourseSectionsPort courses = mock(CourseSectionsPort.class);
  private final MaterialSectionPort materials = mock(MaterialSectionPort.class);
  private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-22T12:00:00Z"));
  private final Clock clock = new Clock() {
    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now.get();
    }
  };
  private final PublicMaterialService service =
      new PublicMaterialService(courses, materials, Duration.ofSeconds(60), clock);

  @Test
  void onlyTheOpenSectionsReachTheDocumentFilter() {
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(OPEN, null, true, true), new PublicSections.Section(HIDDEN, null, false, true)),
        Map.of()));
    when(materials.publicDocuments(COURSE, Set.of(OPEN))).thenReturn(Set.of(DOCUMENT));

    assertThat(service.documentsFor(COURSE)).containsExactly(DOCUMENT);
  }

  @Test
  void theSectionsAreReadAgainOnlyAfterTheCacheExpires() {
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(List.of(), Map.of()));

    service.documentsFor(COURSE);
    now.set(now.get().plusSeconds(30));
    service.documentsFor(COURSE);
    verify(courses, times(1)).structure(COURSE);

    now.set(now.get().plusSeconds(31));
    service.documentsFor(COURSE);
    verify(courses, times(2)).structure(COURSE);
  }

  @Test
  void withoutCoursesNoSectionCountsAsOpen() {
    when(courses.structure(any())).thenThrow(new IllegalStateException("Courses caído"));

    service.documentsFor(COURSE);

    verify(materials).publicDocuments(COURSE, Set.of());
  }

  @Test
  void aNonPositiveTtlIsRejected() {
    assertThatThrownBy(() -> new PublicMaterialService(courses, materials, Duration.ZERO, clock))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theGeneratorOnlyLosesTheDocumentsOfSectionsWhoseDateWindowEnded() {
    UUID ended = UUID.randomUUID();
    UUID future = UUID.randomUUID();
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(OPEN, null, true, true),
            new PublicSections.Section(HIDDEN, null, false, true),
            new PublicSections.Section(ended, null, true, true),
            new PublicSections.Section(future, null, true, true)),
        Map.of(ended, new PublicSections.Restriction("ALL", List.of(new PublicSections.Condition(
                PublicSections.DATE, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-20T00:00:00Z")))),
            future, new PublicSections.Restriction("ALL", List.of(new PublicSections.Condition(
                PublicSections.DATE, Instant.parse("2026-11-01T00:00:00Z"), null))))));
    when(materials.closedDocuments(COURSE, Set.of(OPEN, HIDDEN, future))).thenReturn(Set.of(DOCUMENT));

    assertThat(service.closedDocumentsFor(COURSE)).containsExactly(DOCUMENT);
  }

  @Test
  void withoutCoursesTheGeneratorExcludesNothing() {
    when(courses.structure(any())).thenThrow(new IllegalStateException("Courses caído"));

    assertThat(service.closedDocumentsFor(COURSE)).isEmpty();

    verify(materials, never()).closedDocuments(any(), any());
  }

  @Test
  void theClosedDocumentsAreReadOnceWhileTheCacheLasts() {
    when(courses.structure(COURSE)).thenReturn(new CourseSectionsPort.Structure(
        List.of(new PublicSections.Section(OPEN, null, true, true)), Map.of()));
    when(materials.closedDocuments(COURSE, Set.of(OPEN))).thenReturn(Set.of(DOCUMENT));

    service.closedDocumentsFor(COURSE);
    now.set(now.get().plusSeconds(30));
    assertThat(service.closedDocumentsFor(COURSE)).containsExactly(DOCUMENT);
    verify(materials, times(1)).closedDocuments(COURSE, Set.of(OPEN));

    now.set(now.get().plusSeconds(31));
    service.closedDocumentsFor(COURSE);
    verify(materials, times(2)).closedDocuments(COURSE, Set.of(OPEN));
  }
}
