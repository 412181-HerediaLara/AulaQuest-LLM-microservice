package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
  void pinsOnlyTheCoursesOfTheOrganizationThatUseAiAndFollowTheGlobal() {
    UUID previous = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    when(jdbc.update(contains("insert into llm.course_function_model_config"), eq(previous), eq(admin),
        eq(organization))).thenReturn(3);

    int pinned;
    try (var binding = scope.bindOrganization(organization)) {
      pinned = repository.pinAndNotify(previous, next, admin);
    }

    assertThat(pinned).isEqualTo(3);
    var order = inOrder(jdbc);
    order.verify(jdbc).queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "course_evaluator_change_notices");
    var refresh = org.mockito.ArgumentCaptor.forClass(String.class);
    order.verify(jdbc).update(refresh.capture(), eq(next), eq(admin), eq(organization));
    order.verify(jdbc).update(contains("offered_deployment_id = kept_deployment_id"), eq(organization));
    order.verify(jdbc).update(contains("set previous_model_deployment_id = ?"), eq(previous), eq(organization));
    var pin = org.mockito.ArgumentCaptor.forClass(String.class);
    order.verify(jdbc).update(pin.capture(), eq(previous), eq(admin), eq(organization));
    var notice = org.mockito.ArgumentCaptor.forClass(String.class);
    order.verify(jdbc).update(notice.capture(), eq(next), eq(admin), eq(next), eq(organization));
    assertThat(refresh.getValue()).contains("set offered_deployment_id = ?", "org.course_id = course_cohort_id");
    assertThat(pin.getValue())
        .contains("llm.active_calibrations", "llm.published_evaluations", "'ACTIVE'")
        .contains("llm.course_organizations", "org.course_id = u.course")
        .contains("not exists (select 1 from llm.course_function_model_config c");
    // El aviso sale de todo curso con evaluador propio activo distinto del nuevo global (el que fijó su
    // calibración al activarse o el cambio del global), y un segundo aviso (p. ej. tras un reset) refresca el primero.
    assertThat(notice.getValue())
        .contains("c.activation_state = 'ACTIVE'", "c.model_deployment_id <> ?", "llm.course_organizations")
        .contains("on conflict (course_cohort_id) where resolved_at is null do update");
  }

  @Test
  void aPendingOwnEvaluatorWithoutPreviousKeepsTheGlobalOneItStillUsesAtRuntime() {
    UUID previous = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    try (var binding = scope.bindOrganization(organization)) {
      repository.pinAndNotify(previous, UUID.randomUUID(), UUID.randomUUID());
    }

    var keep = org.mockito.ArgumentCaptor.forClass(String.class);
    org.mockito.Mockito.verify(jdbc).update(keep.capture(), eq(previous), eq(organization));
    // The pending principal is left alone: only the previous column is filled.
    assertThat(keep.getValue())
        .contains("set previous_model_deployment_id = ?", "activation_state = 'PENDING_CALIBRATION'",
            "previous_model_deployment_id is null", "llm.active_calibrations")
        .doesNotContain("model_deployment_id = excluded");
  }

  @Test
  void withoutAnOrganizationNothingIsPinnedOrNotified() {
    assertThatThrownBy(() -> repository.pinAndNotify(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);

    org.mockito.Mockito.verifyNoInteractions(jdbc);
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
        new Model(UUID.randomUUID(), "b"), java.time.Instant.now(), false);
    when(jdbc.update(contains("kept_deployment_id = ? and offered_deployment_id = ?"), eq("KEEP"), eq(teacher),
        eq(notice.id()), eq(notice.kept().id()), eq(notice.offered().id()))).thenReturn(1);

    assertThat(repository.resolve(notice, "KEEP", teacher)).isTrue();
    // The admin refreshed the offer (same id, other model): the compare finds no row.
    var refreshed = new Notice(notice.id(), notice.courseId(), notice.kept(),
        new Model(UUID.randomUUID(), "c"), notice.createdAt(), notice.certifiedTeam());
    assertThat(repository.resolve(refreshed, "KEEP", teacher)).isFalse();
  }
}
