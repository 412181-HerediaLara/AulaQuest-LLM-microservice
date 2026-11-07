package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class CourseEvaluatorNoticeRepositoryTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final CourseEvaluatorNoticeRepository repository = new CourseEvaluatorNoticeRepository(jdbc);

  @Test
  void pinsOnlyCoursesThatUseAiAndFollowTheGlobalAndRefreshesPendingNotices() {
    UUID previous = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    when(jdbc.update(contains("with pinned as"), eq(previous), eq(admin), eq(previous), eq(next), eq(admin)))
        .thenReturn(3);

    assertThat(repository.pinAndNotify(previous, next, admin)).isEqualTo(3);

    var order = inOrder(jdbc);
    order.verify(jdbc).update(contains("set offered_deployment_id = ?"), eq(next), eq(admin));
    order.verify(jdbc).update(contains("offered_deployment_id = kept_deployment_id"));
    var pin = org.mockito.ArgumentCaptor.forClass(String.class);
    order.verify(jdbc).update(pin.capture(), eq(previous), eq(admin), eq(previous), eq(next), eq(admin));
    assertThat(pin.getValue())
        .contains("llm.active_calibrations", "llm.published_evaluations", "'ACTIVE'")
        .contains("not exists (select 1 from llm.course_function_model_config c");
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
  void resolvesOnlyAPendingNotice() {
    UUID id = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    when(jdbc.update(contains("where id = ? and resolved_at is null"), eq("KEEP"), eq(teacher), eq(id)))
        .thenReturn(1);

    assertThat(repository.resolve(id, "KEEP", teacher)).isTrue();
    assertThat(repository.resolve(UUID.randomUUID(), "KEEP", teacher)).isFalse();
  }
}
