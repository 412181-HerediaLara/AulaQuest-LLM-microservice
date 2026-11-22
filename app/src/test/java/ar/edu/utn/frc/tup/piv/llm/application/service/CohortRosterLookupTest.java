package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CohortRosterLookupTest {
  private static final CallerIdentity ACTOR =
      new CallerIdentity("backoffice-service", UUID.randomUUID(), "req-1", null);
  private static final UUID USER = UUID.randomUUID();

  private final CourseRosterPort roster = mock(CourseRosterPort.class);
  private final CohortRosterLookup lookup = new CohortRosterLookup(roster);

  private static List<UUID> cohorts(int count) {
    return IntStream.range(0, count).mapToObj(i -> UUID.randomUUID()).toList();
  }

  private static int status(Throwable failure) {
    return LlmErrorCode.statusOf((CodedException) failure).value();
  }

  @Test
  void readsEachCohortOnceAndKeepsItsRoles() {
    List<UUID> courses = cohorts(12);
    when(roster.reportRoles(any(), eq(ACTOR))).thenReturn(Map.of(USER, "STUDENT"));

    Map<UUID, Map<UUID, String>> rosters = lookup.rolesOf(courses, ACTOR);

    assertThat(rosters).containsOnlyKeys(courses);
    courses.forEach(course -> verify(roster).reportRoles(course, ACTOR));
  }

  @Test
  void aSingleCohortKeepsItsRoles() {
    UUID course = UUID.randomUUID();
    when(roster.reportRoles(course, ACTOR)).thenReturn(Map.of(USER, "STUDENT"));

    assertThat(lookup.rolesOf(Set.of(course), ACTOR)).containsEntry(course, Map.of(USER, "STUDENT"));
  }

  @Test
  void noCohortsMeansNoReads() {
    assertThat(lookup.rolesOf(List.of(), ACTOR)).isEmpty();
  }

  @Test
  void readsCoursesInParallelButNeverAboveTheCap() {
    AtomicInteger running = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();
    when(roster.reportRoles(any(), eq(ACTOR)))
        .thenAnswer(
            call -> {
              peak.accumulateAndGet(running.incrementAndGet(), Math::max);
              Thread.sleep(50);
              running.decrementAndGet();
              return Map.of();
            });

    long start = System.nanoTime();
    lookup.rolesOf(cohorts(40), ACTOR);
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;

    assertThat(peak.get()).isGreaterThan(1).isLessThanOrEqualTo(CohortRosterLookup.MAX_PARALLEL);
    // En serie serían 40 × 50 ms = 2 s; con 8 a la vez, unos 250 ms.
    assertThat(elapsedMs).isLessThan(1500);
  }

  @Test
  void withSeveralFailuresTheFirstCohortDecides() {
    List<UUID> courses = cohorts(10);
    CodedException first = LlmErrorCode.SERVICE_UNAVAILABLE.exception("first");
    when(roster.reportRoles(any(), eq(ACTOR))).thenReturn(Map.of());
    when(roster.reportRoles(courses.get(2), ACTOR)).thenThrow(first);
    when(roster.reportRoles(courses.get(7), ACTOR))
        .thenThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("second"));

    assertThatThrownBy(() -> lookup.rolesOf(courses, ACTOR)).isSameAs(first);
  }

  @Test
  void anUnexpectedErrorInAReadIsReportedAsCoursesUnavailable() {
    when(roster.reportRoles(any(), eq(ACTOR))).thenThrow(new AssertionError("boom"));

    assertThatThrownBy(() -> lookup.rolesOf(cohorts(3), ACTOR))
        .satisfies(failure -> assertThat(status(failure)).isEqualTo(503));
  }

  @Test
  void anInterruptedRequestStopsWaitingAndKeepsTheInterruptFlag() {
    CountDownLatch release = new CountDownLatch(1);
    when(roster.reportRoles(any(), eq(ACTOR)))
        .thenAnswer(
            call -> {
              release.await();
              return Map.of();
            });

    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> lookup.rolesOf(cohorts(2), ACTOR))
          .satisfies(failure -> assertThat(status(failure)).isEqualTo(503));
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
      release.countDown();
    }
  }
}
