package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseStudentUsageQuery;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class CourseStudentUsageServiceTest {
  private final CourseConsumptionQueryPort queries = mock(CourseConsumptionQueryPort.class);
  private final UserConsumptionAuditPort audit = mock(UserConsumptionAuditPort.class);
  private final Clock clock = Clock.fixed(Instant.parse("2026-10-02T12:00:00Z"), ZoneOffset.UTC);
  private final CourseConsumptionService service =
      new CourseConsumptionService(queries, audit, new ObjectMapper(), clock);
  private final CallerIdentity actor = new CallerIdentity("synthetic", UUID.randomUUID(), "request", "trace");
  private final UUID course = UUID.randomUUID();
  private final ConsumptionFilter filter =
      new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3), false);

  private static StudentUsage usage(int seconds) {
    return new StudentUsage(UUID.randomUUID(), 1, 10, 5, Instant.parse("2026-10-02T12:00:00Z").minusSeconds(seconds));
  }

  @Test
  void anExtraRowMeansAnotherPageExistsAndIsNotReturned() {
    var query = new CourseStudentUsageQuery(course, filter, 0, 2);
    var rows = List.of(usage(1), usage(2), usage(3));
    when(queries.students(query)).thenReturn(rows);
    when(queries.studentCount(query)).thenReturn(7L);

    var page = service.students(query, actor);

    assertThat(page.totalItems()).isEqualTo(7);
    assertThat(page.hasMore()).isTrue();
    assertThat(page.items()).containsExactly(rows.get(0), rows.get(1));
  }

  @Test
  void aFullPageWithoutAnExtraRowIsTheLastOne() {
    var query = new CourseStudentUsageQuery(course, filter, 0, 2);
    when(queries.students(query)).thenReturn(List.of(usage(1), usage(2)));

    var page = service.students(query, actor);

    assertThat(page.hasMore()).isFalse();
    assertThat(page.items()).hasSize(2);
  }

  @Test
  void withoutDataThePageIsEmptyAndNothingIsInvented() {
    var query = new CourseStudentUsageQuery(course, filter, 0, 20);
    when(queries.students(query)).thenReturn(List.of());

    var page = service.students(query, actor);

    assertThat(page.items()).isEmpty();
    assertThat(page.hasMore()).isFalse();
  }

  @Test
  void theQueryIsAuditedWithItsPageBeforeReading() {
    var query = new CourseStudentUsageQuery(course, filter, 3, 5);
    when(queries.students(query)).thenReturn(List.of());

    service.students(query, actor);

    verify(audit).record(eq("consumption.course.students.queried"), eq("ai-consumption-course"), eq(course),
        eq(actor), contains("\"page\":3"));
  }

  @Test
  void anAuditFailurePreventsTheRead() {
    doThrow(new DataAccessResourceFailureException("synthetic")).when(audit)
        .record(anyString(), anyString(), any(), any(), anyString());
    var query = new CourseStudentUsageQuery(course, filter, 0, 20);

    assertThatThrownBy(() -> service.students(query, actor)).isInstanceOf(DataAccessResourceFailureException.class);
    verifyNoInteractions(queries);
  }
}
