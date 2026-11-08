package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Notice;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class CourseEvaluatorNoticeRepositoryTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final OrganizationScopeContext scope = new OrganizationScopeContext();
  private final CourseEvaluatorNoticeRepository repository = new CourseEvaluatorNoticeRepository(jdbc, scope);

  @Test
  void pinsOnlyCoursesThatUseAiAndFollowTheGlobalAndRefreshesPendingNotices() {
    UUID previous = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    when(jdbc.update(contains("with pinned as"), eq(previous), eq(admin), eq(previous), eq(next), eq(admin)))
        .thenReturn(3);

    assertThat(repository.pinAndNotify(previous, next, admin)).isEqualTo(3);

    var order = inOrder(jdbc);
    order.verify(jdbc).queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "course_evaluator_change_notices");
    order.verify(jdbc).update(contains("set offered_deployment_id = ?"), eq(next), eq(admin));
    order.verify(jdbc).update(contains("offered_deployment_id = kept_deployment_id"));
    order.verify(jdbc).update(contains("set previous_model_deployment_id = ?"), eq(previous));
    var pin = org.mockito.ArgumentCaptor.forClass(String.class);
    order.verify(jdbc).update(pin.capture(), eq(previous), eq(admin), eq(previous), eq(next), eq(admin));
    assertThat(pin.getValue())
        .contains("llm.active_calibrations", "llm.published_evaluations", "'ACTIVE'")
        .contains("not exists (select 1 from llm.course_function_model_config c")
        // A second pending notice (e.g. after a reset) refreshes the first one.
        .contains("on conflict (course_cohort_id) where resolved_at is null do update");
  }

  @Test
  void aPendingOwnEvaluatorWithoutPreviousKeepsTheGlobalOneItStillUsesAtRuntime() {
    UUID previous = UUID.randomUUID();
    repository.pinAndNotify(previous, UUID.randomUUID(), UUID.randomUUID());

    var keep = org.mockito.ArgumentCaptor.forClass(String.class);
    org.mockito.Mockito.verify(jdbc).update(keep.capture(), eq(previous));
    // The pending principal is left alone: only the previous column is filled.
    assertThat(keep.getValue())
        .contains("set previous_model_deployment_id = ?", "activation_state = 'PENDING_CALIBRATION'",
            "previous_model_deployment_id is null", "llm.active_calibrations")
        .doesNotContain("model_deployment_id = excluded");
  }

  @Test
  void withAnOrganizationOnlyItsCoursesAreRefreshedExpiredAndPinned() {
    UUID previous = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    try (var binding = scope.bindOrganization(organization)) {
      repository.pinAndNotify(previous, next, admin);
    }

    var refresh = org.mockito.ArgumentCaptor.forClass(String.class);
    org.mockito.Mockito.verify(jdbc).update(refresh.capture(), eq(next), eq(admin), eq(organization));
    var pin = org.mockito.ArgumentCaptor.forClass(String.class);
    org.mockito.Mockito.verify(jdbc).update(
        pin.capture(), eq(previous), eq(admin), eq(organization), eq(previous), eq(next), eq(admin));
    org.mockito.Mockito.verify(jdbc).update(contains("offered_deployment_id = kept_deployment_id"), eq(organization));
    org.mockito.Mockito.verify(jdbc).update(contains("set previous_model_deployment_id = ?"), eq(previous), eq(organization));
    assertThat(refresh.getValue()).contains("llm.course_organizations", "org.course_id = course_cohort_id");
    assertThat(pin.getValue()).contains("llm.course_organizations", "org.course_id = u.course");
  }

  @Test
  void readsThePendingNoticeWithBothModelNames() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    UUID kept = UUID.randomUUID();
    UUID offered = UUID.randomUUID();
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getObject("course_cohort_id", UUID.class)).thenReturn(course);
    when(rs.getObject("kept_deployment_id", UUID.class)).thenReturn(kept);
    when(rs.getString("kept_model")).thenReturn("gpt-a");
    when(rs.getObject("offered_deployment_id", UUID.class)).thenReturn(offered);
    when(rs.getString("offered_model")).thenReturn("gpt-b");
    when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(OffsetDateTime.now());
    when(jdbc.query(contains("n.resolved_at is null"), any(RowMapper.class), eq(course)))
        .thenAnswer(call -> List.of(((RowMapper<?>) call.getArgument(1)).mapRow(rs, 0)));

    var notice = repository.pending(course).orElseThrow();

    assertThat(notice.id()).isEqualTo(id);
    assertThat(notice.kept().modelId()).isEqualTo("gpt-a");
    assertThat(notice.offered().id()).isEqualTo(offered);
  }

  @Test
  void resolvesOnlyAPendingNoticeThatStillOffersWhatWasRead() {
    UUID teacher = UUID.randomUUID();
    var notice = new Notice(UUID.randomUUID(), UUID.randomUUID(), new Model(UUID.randomUUID(), "a"),
        new Model(UUID.randomUUID(), "b"), java.time.Instant.now());
    when(jdbc.update(contains("kept_deployment_id = ? and offered_deployment_id = ?"), eq("KEEP"), eq(teacher),
        eq(notice.id()), eq(notice.kept().id()), eq(notice.offered().id()))).thenReturn(1);

    assertThat(repository.resolve(notice, "KEEP", teacher)).isTrue();
    // The admin refreshed the offer (same id, other model): the compare finds no row.
    var refreshed = new Notice(notice.id(), notice.courseId(), notice.kept(),
        new Model(UUID.randomUUID(), "c"), notice.createdAt());
    assertThat(repository.resolve(refreshed, "KEEP", teacher)).isFalse();
  }
}
