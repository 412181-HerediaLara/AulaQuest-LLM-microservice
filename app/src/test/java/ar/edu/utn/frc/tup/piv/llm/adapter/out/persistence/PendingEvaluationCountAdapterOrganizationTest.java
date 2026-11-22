package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.PendingEvaluationCount;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PendingEvaluationCountAdapterOrganizationTest {

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void countScopesDeferredRowsByOrganization() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OrganizationScopeContext scope = new OrganizationScopeContext();
    PendingEvaluationCountAdapter adapter = new PendingEvaluationCountAdapter(jdbc, scope);
    UUID organizationA = UUID.randomUUID();
    UUID organizationB = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), any(RowMapper.class), any(Object[].class)))
        .thenReturn(new PendingEvaluationCount(courseId, 0, null));

    try (var binding = scope.bindRequest("user", organizationA.toString())) {
      assertThat(adapter.countFor(courseId).pendingCount()).isZero();
    }
    try (var binding = scope.bindRequest("user", organizationB.toString())) {
      assertThat(adapter.countFor(courseId).pendingCount()).isZero();
    }

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc, times(2)).queryForObject(sql.capture(), any(RowMapper.class), parameters.capture());
    assertThat(sql.getAllValues())
        .allSatisfy(query -> {
          assertThat(query).contains("d.organization_id is not distinct from coalesce(?::uuid, d.organization_id)");
          assertThat(query).contains("h.organization_id is not distinct from coalesce(?::uuid, h.organization_id)");
          assertThat(query).contains("x.organization_id is not distinct from d.organization_id");
          assertThat(query.chars().filter(c -> c == '?').count()).isEqualTo(4);
        });
    assertThat(parameters.getAllValues()).hasSize(2);
    assertThat(parameters.getAllValues().get(0))
        .containsExactly(courseId, organizationA, courseId, organizationA);
    assertThat(parameters.getAllValues().get(1))
        .containsExactly(courseId, organizationB, courseId, organizationB);
  }
}
