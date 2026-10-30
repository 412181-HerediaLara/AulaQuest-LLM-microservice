package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort.Criteria;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class TeacherEvaluationQueryAdapterOrganizationTest {

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void deferredListAndDetailHideAttemptsFromOtherOrganizations() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OrganizationScopeContext scope = new OrganizationScopeContext("on");
    TeacherEvaluationQueryAdapter adapter =
        new TeacherEvaluationQueryAdapter(
            jdbc, new ObjectMapper(), mock(EvaluationCorrectionPort.class), scope);
    when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(0);
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
    UUID organizationA = UUID.randomUUID();
    UUID organizationB = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID attemptId = UUID.randomUUID();

    try (var binding = scope.bindRequest("user", organizationA.toString())) {
      adapter.list(courseId, new Criteria(TeacherEvaluationState.DEFERRED, null, null), 0, 20);
      assertThat(adapter.detail(courseId, attemptId, 0, 20)).isEmpty();
    }
    try (var binding = scope.bindRequest("user", organizationB.toString())) {
      adapter.list(courseId, new Criteria(TeacherEvaluationState.DEFERRED, null, null), 0, 20);
      assertThat(adapter.detail(courseId, attemptId, 0, 20)).isEmpty();
    }

    ArgumentCaptor<String> listSql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> listParameters = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc, times(2)).queryForObject(
        listSql.capture(), eq(Integer.class), listParameters.capture());
    assertThat(listSql.getAllValues())
        .allSatisfy(sql -> {
          assertThat(sql).contains("d.organization_id is not distinct from coalesce(?::uuid, d.organization_id)");
          assertThat(sql).contains("x.organization_id is not distinct from d.organization_id");
        });
    assertThat(listParameters.getAllValues()).hasSize(2);
    assertThat(listParameters.getAllValues().get(0))
        .containsExactly(organizationA, courseId, organizationA, "DEFERRED");
    assertThat(listParameters.getAllValues().get(1))
        .containsExactly(organizationB, courseId, organizationB, "DEFERRED");

    ArgumentCaptor<String> detailSql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> detailParameters = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc, times(6)).query(
        detailSql.capture(), any(RowMapper.class), detailParameters.capture());
    int deferredDetails = 0;
    for (int index = 0; index < detailSql.getAllValues().size(); index++) {
      String sql = detailSql.getAllValues().get(index);
      if (sql.contains("from llm.deferred_evaluations d")
          && sql.contains("where d.attempt_id = ?")
          && sql.contains("d.organization_id is not distinct from coalesce(?::uuid, d.organization_id)")) {
        assertThat(detailParameters.getAllValues().get(index))
            .containsExactly(attemptId, courseId, deferredDetails == 0 ? organizationA : organizationB);
        deferredDetails++;
      }
    }
    assertThat(deferredDetails).isEqualTo(2);
  }
}
