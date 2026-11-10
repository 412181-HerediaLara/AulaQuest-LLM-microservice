package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class CourseModelAssignmentRepositoryDeleteTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final CourseModelAssignmentRepository repository = new CourseModelAssignmentRepository(jdbc, new OrganizationScopeContext());
  private final UUID course = UUID.randomUUID();

  @Test
  void resettingTheEvaluatorClosesItsPendingChangeNotice() {
    when(jdbc.update(contains("delete from llm.course_function_model_config"), eq(course), eq("evaluator")))
        .thenReturn(1);

    assertThat(repository.delete(course, "evaluator")).isTrue();

    verify(jdbc).update(contains("decision = 'EXPIRED'"), eq(course));
  }

  @Test
  void otherFunctionsOrAMissingOverrideLeaveTheNoticeAlone() {
    when(jdbc.update(contains("delete from llm.course_function_model_config"), eq(course), eq("tutor")))
        .thenReturn(1);

    assertThat(repository.delete(course, "tutor")).isTrue();
    assertThat(repository.delete(course, "evaluator")).isFalse();

    verify(jdbc, never()).update(contains("change_notices"), eq(course));
  }
}
