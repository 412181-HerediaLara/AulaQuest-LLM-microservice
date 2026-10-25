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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ActiveStudentCheckTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final CallerIdentity ACTOR =
      new CallerIdentity("courses-service", UUID.randomUUID(), "req-1", null);
  private static final Membership STUDENT = new Membership("STUDENT", "ACTIVE");

  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final ActiveStudentCheck check = new ActiveStudentCheck(memberships);

  private static List<UUID> students(int count) {
    return IntStream.range(0, count).mapToObj(i -> UUID.randomUUID()).toList();
  }

  private static int status(Throwable failure) {
    return LlmErrorCode.statusOf((CodedException) failure).value();
  }

  @Test
  void everyActiveStudentPassesAndEachOneIsAskedOnce() {
    List<UUID> ids = students(20);
    when(memberships.membership(eq(COURSE), any(), eq(ACTOR))).thenReturn(STUDENT);

    check.requireAll(COURSE, ids, ACTOR);

    ids.forEach(id -> verify(memberships).membership(COURSE, id, ACTOR));
  }

  @Test
  void aBulkAsksCoursesInParallelButNeverAboveTheCap() {
    AtomicInteger running = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();
    when(memberships.membership(eq(COURSE), any(), eq(ACTOR)))
        .thenAnswer(
            call -> {
              peak.accumulateAndGet(running.incrementAndGet(), Math::max);
              Thread.sleep(50);
              running.decrementAndGet();
              return STUDENT;
            });

    long start = System.nanoTime();
    check.requireAll(COURSE, students(40), ACTOR);
    long elapsedMs = (System.nanoTime() - start) / 1_000_000;

    assertThat(peak.get()).isGreaterThan(1).isLessThanOrEqualTo(ActiveStudentCheck.MAX_PARALLEL);
    // En serie serían 40 × 50 ms = 2 s; con 8 a la vez, unos 250 ms.
    assertThat(elapsedMs).isLessThan(1500);
  }

  @Test
  void oneStudentWhoIsNotActiveRejectsTheWholeRequest() {
    List<UUID> ids = students(10);
    when(memberships.membership(eq(COURSE), any(), eq(ACTOR))).thenReturn(STUDENT);
    when(memberships.membership(COURSE, ids.get(6), ACTOR))
        .thenReturn(new Membership("OBSERVER", "ACTIVE"));

    assertThatThrownBy(() -> check.requireAll(COURSE, ids, ACTOR))
        .satisfies(failure -> assertThat(status(failure)).isEqualTo(403));
  }

  @Test
  void withSeveralFailuresTheFirstStudentOfTheListDecides() {
    List<UUID> ids = students(10);
    when(memberships.membership(eq(COURSE), any(), eq(ACTOR))).thenReturn(STUDENT);
    when(memberships.membership(COURSE, ids.get(2), ACTOR))
        .thenThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("service unavailable"));
    when(memberships.membership(COURSE, ids.get(7), ACTOR))
        .thenReturn(new Membership("TEACHER", "ACTIVE"));

    assertThatThrownBy(() -> check.requireAll(COURSE, ids, ACTOR))
        .satisfies(failure -> assertThat(status(failure)).isEqualTo(503));
  }

  @Test
  void aStudentWhoIsNotActiveIsRejectedWithItsCatalogCodeAndIds() {
    UUID only = UUID.randomUUID();
    when(memberships.membership(COURSE, only, ACTOR)).thenReturn(new Membership(null, null));

    assertThatThrownBy(() -> check.require(COURSE, only, ACTOR))
        .isInstanceOfSatisfying(
            CodedException.class,
            failure -> {
              assertThat(failure.code()).isEqualTo("LLM_STUDENT_NOT_ACTIVE");
              assertThat(failure.params())
                  .containsEntry("courseId", COURSE.toString())
                  .containsEntry("studentId", only.toString());
            });
  }

  @Test
  void aSingleStudentWhoIsNotAMemberIsRejected() {
    UUID only = UUID.randomUUID();
    when(memberships.membership(COURSE, only, ACTOR)).thenReturn(new Membership(null, null));

    assertThatThrownBy(() -> check.requireAll(COURSE, List.of(only), ACTOR))
        .satisfies(failure -> assertThat(status(failure)).isEqualTo(403));
  }
}
