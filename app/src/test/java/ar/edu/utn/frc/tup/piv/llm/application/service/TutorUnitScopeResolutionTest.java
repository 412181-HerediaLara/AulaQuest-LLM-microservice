package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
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
import java.time.ZoneId;
import java.util.List;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort.DocumentSection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TutorUnitScopeResolutionTest {

  private static final UUID COHORT = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final UUID UNIT_1 = UUID.fromString("00000000-0000-4000-8000-000000000101");
  private static final UUID DOC_1 = UUID.fromString("00000000-0000-4000-8000-000000000011");

  private final CourseSectionsPort courses = mock(CourseSectionsPort.class);
  private final MaterialSectionPort materials = mock(MaterialSectionPort.class);
  private final AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2026-10-31T00:00:00Z"));
  private final Clock clock = new Clock() {
    @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
    @Override public Clock withZone(ZoneId zone) { return this; }
    @Override public Instant instant() { return now.get(); }
  };

  private TutorUnitScope scope;

  @BeforeEach
  void setUp() {
    scope = new TutorUnitScope(courses, materials, true, Duration.ofSeconds(60), clock);
  }

  @Test
  void resolvesOwnUnitSeparatelyFromEarlierUnits() {
    UUID unit2 = UUID.randomUUID();
    UUID child = UUID.randomUUID();
    UUID doc2 = UUID.randomUUID();
    UUID general = UUID.randomUUID();
    when(courses.sections(COHORT)).thenReturn(List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1),
        new PublicSections.Section(unit2, null, true, true, 2),
        new PublicSections.Section(child, unit2, true, true, 1)));
    when(materials.unitScopeDocuments(COHORT, Set.of(UNIT_1, unit2, child)))
        .thenReturn(Set.of(DOC_1, doc2, general));
    when(materials.documentSections(COHORT)).thenReturn(List.of(
        new DocumentSection(DOC_1, UNIT_1), new DocumentSection(doc2, child),
        new DocumentSection(doc2, null), new DocumentSection(general, null)));
    assertThat(scope.documentsFor(COHORT, child)).hasValue(Set.of(DOC_1, doc2, general));
    assertThat(scope.classifyDocuments(COHORT, child)).hasValue(
        new TutorUnitScope.Classification(Set.of(doc2), Set.of(DOC_1)));
    assertThat(scope.classifyDocuments(COHORT, UUID.randomUUID())).isEmpty();
  }

  @Test
  void classificationFailureDoesNotChangeResolvedScope() {
    when(courses.sections(COHORT))
        .thenReturn(List.of(new PublicSections.Section(UNIT_1, null, true, true, 1)));
    when(materials.unitScopeDocuments(COHORT, Set.of(UNIT_1))).thenReturn(Set.of(DOC_1));
    when(materials.documentSections(COHORT)).thenThrow(new IllegalStateException("falló consulta"));
    assertThat(scope.documentsFor(COHORT, UNIT_1)).hasValue(Set.of(DOC_1));
    assertThat(scope.classifyDocuments(COHORT, UNIT_1)).isEmpty();
  }

  @Test
  void whenDisabledDoesNotCallCoursesAndReturnsEmpty() {
    TutorUnitScope disabled =
        new TutorUnitScope(courses, materials, false, Duration.ofSeconds(60), clock);

    Optional<Set<UUID>> result = disabled.documentsFor(COHORT, UNIT_1);

    assertThat(result).isEmpty();
    verify(courses, never()).sections(any());
  }

  @Test
  void cachesSectionsAndRefreshesAfterTtlExpiration() {
    List<PublicSections.Section> sections = List.of(
        new PublicSections.Section(UNIT_1, null, true, true, 1));
    when(courses.sections(COHORT)).thenReturn(sections);
    when(materials.unitScopeDocuments(COHORT, Set.of(UNIT_1))).thenReturn(Set.of(DOC_1));

    Optional<Set<UUID>> first = scope.documentsFor(COHORT, UNIT_1);
    assertThat(first).hasValue(Set.of(DOC_1));
    verify(courses, times(1)).sections(COHORT);

    // Segunda llamada dentro del TTL: no vuelve a llamar a Cursos
    now.set(now.get().plusSeconds(30));
    Optional<Set<UUID>> second = scope.documentsFor(COHORT, UNIT_1);
    assertThat(second).hasValue(Set.of(DOC_1));
    verify(courses, times(1)).sections(COHORT);

    // Avanza más allá del TTL (60s): refresca desde Cursos
    now.set(now.get().plusSeconds(35));
    Optional<Set<UUID>> third = scope.documentsFor(COHORT, UNIT_1);
    assertThat(third).hasValue(Set.of(DOC_1));
    verify(courses, times(2)).sections(COHORT);
  }

  @Test
  void retriesCoursesFailureAfterTenSeconds() {
    when(courses.sections(COHORT)).thenThrow(new RuntimeException("Cursos caído"));

    Optional<Set<UUID>> first = scope.documentsFor(COHORT, UNIT_1);
    assertThat(first).isEmpty();
    verify(courses, times(1)).sections(COHORT);

    // Segunda llamada dentro del TTL: usa la falla cacheada sin volver a llamar
    now.set(now.get().plusSeconds(9));
    Optional<Set<UUID>> second = scope.documentsFor(COHORT, UNIT_1);
    assertThat(second).isEmpty();
    verify(courses, times(1)).sections(COHORT);

    // Pasado el TTL: vuelve a consultar Cursos
    now.set(now.get().plusSeconds(1));
    doReturn(List.of(new PublicSections.Section(UNIT_1, null, true, true, 1)))
        .when(courses).sections(COHORT);
    when(materials.unitScopeDocuments(COHORT, Set.of(UNIT_1))).thenReturn(Set.of(DOC_1));

    Optional<Set<UUID>> third = scope.documentsFor(COHORT, UNIT_1);
    assertThat(third).hasValue(Set.of(DOC_1));
    verify(courses, times(2)).sections(COHORT);
  }

  @Test
  void returnsEmptyForUnknownOrNullSectionOrCohort() {
    when(courses.sections(COHORT))
        .thenReturn(List.of(new PublicSections.Section(UNIT_1, null, true, true, 1)));

    assertThat(scope.documentsFor(COHORT, UUID.randomUUID())).isEmpty();
    assertThat(scope.documentsFor(COHORT, null)).isEmpty();
    assertThat(scope.documentsFor(null, UNIT_1)).isEmpty();
  }

  @Test
  void evictsOldestWhenReachingCapacityCeiling() {
    for (int i = 0; i < 10_005; i++) {
      UUID cohortId = UUID.randomUUID();
      UUID secId = UUID.randomUUID();
      when(courses.sections(cohortId))
          .thenReturn(List.of(new PublicSections.Section(secId, null, true, true, 1)));
      now.set(now.get().plusMillis(1));
      scope.documentsFor(cohortId, secId);
    }
    assertThat(scope.cacheSize()).isEqualTo(10_000);
  }

  @Test
  void returnsEmptyWhenMaterialLookupFails() {
    when(courses.sections(COHORT))
        .thenReturn(List.of(new PublicSections.Section(UNIT_1, null, true, true, 1)));
    when(materials.unitScopeDocuments(COHORT, Set.of(UNIT_1)))
        .thenThrow(new IllegalStateException("falló persistencia"));
    assertThat(scope.documentsFor(COHORT, UNIT_1)).isEmpty();
  }

  @Test
  void concurrentMissesShareASingleCoursesCall() throws Exception {
    CountDownLatch inCourses = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    when(courses.sections(COHORT)).thenAnswer(invocation -> {
      inCourses.countDown();
      release.await(5, TimeUnit.SECONDS);
      return List.of(new PublicSections.Section(UNIT_1, null, true, true, 1));
    });
    when(materials.unitScopeDocuments(any(), any())).thenReturn(Set.of(DOC_1));
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Optional<Set<UUID>>> first = pool.submit(() -> scope.documentsFor(COHORT, UNIT_1));
      assertThat(inCourses.await(5, TimeUnit.SECONDS)).isTrue();
      Future<Optional<Set<UUID>>> second = pool.submit(() -> scope.documentsFor(COHORT, UNIT_1));
      Thread.sleep(100);
      release.countDown();

      assertThat(first.get(5, TimeUnit.SECONDS)).hasValue(Set.of(DOC_1));
      assertThat(second.get(5, TimeUnit.SECONDS)).hasValue(Set.of(DOC_1));
    } finally {
      pool.shutdownNow();
    }
    verify(courses, times(1)).sections(COHORT);
  }

  @Test
  void anErrorWhileLoadingDoesNotLeaveTheCohortStuck() {
    when(courses.sections(COHORT))
        .thenThrow(new AssertionError("corte inesperado"))
        .thenReturn(List.of(new PublicSections.Section(UNIT_1, null, true, true, 1)));
    when(materials.unitScopeDocuments(any(), any())).thenReturn(Set.of(DOC_1));

    assertThatThrownBy(() -> scope.documentsFor(COHORT, UNIT_1)).isInstanceOf(AssertionError.class);
    assertThat(scope.documentsFor(COHORT, UNIT_1)).hasValue(Set.of(DOC_1));
  }

  @Test
  void validatesTtlParameter() {
    assertThatThrownBy(
        () -> new TutorUnitScope(courses, materials, true, Duration.ZERO, clock))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
        () -> new TutorUnitScope(courses, materials, true, Duration.ofSeconds(-1), clock))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
