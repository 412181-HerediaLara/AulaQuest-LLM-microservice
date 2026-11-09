package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionFallbackRepository.ProviderSwitchRecord;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class FunctionFallbackRepositoryTest {

  private JdbcTemplate jdbc;
  private FunctionFallbackRepository repository;

  private static final UUID ORGANIZATION = ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    repository = new FunctionFallbackRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
  }

  @Test
  void findFallbackDeployments_executesQueryAndMapsRows() throws SQLException {
    ArgumentCaptor<RowMapper<UUID>> captor = ArgumentCaptor.forClass(RowMapper.class);
    repository.findFallbackDeployments(ModelFunction.EVALUATOR);
    verify(jdbc).query(anyString(), captor.capture(), eq(ORGANIZATION), eq("evaluator"));

    ResultSet rs = mock(ResultSet.class);
    UUID id = UUID.randomUUID();
    when(rs.getObject("model_deployment_id", UUID.class)).thenReturn(id);

    UUID mapped = captor.getValue().mapRow(rs, 1);
    assertThat(mapped).isEqualTo(id);
  }

  @Test
  void updateFallbacks_whenNullOrEmpty_onlyDeletes() {
    repository.updateFallbacks(ModelFunction.EVALUATOR, null);
    verify(jdbc).update("delete from llm.function_fallback_deployments where organization_id = ? and function = ?",
        ORGANIZATION, "evaluator");

    repository.updateFallbacks(ModelFunction.EVALUATOR, List.of());
    verify(jdbc, times(2)).update("delete from llm.function_fallback_deployments where organization_id = ? and function = ?",
        ORGANIZATION, "evaluator");
  }

  @Test
  void updateFallbacks_withDeployments_insertsEachInPriorityOrder() {
    UUID d1 = UUID.randomUUID();
    UUID d2 = UUID.randomUUID();

    repository.updateFallbacks(ModelFunction.EVALUATOR, List.of(d1, d2));

    verify(jdbc).update(anyString(), eq(ORGANIZATION), eq("evaluator"), eq(1), eq(d1));
    verify(jdbc).update(anyString(), eq(ORGANIZATION), eq("evaluator"), eq(2), eq(d2));
  }

  @Test
  void updateFallbacks_rejectsFunctionWithoutFallbackChain() {
    // `embedding` no está en el CHECK de llm.function_fallback_deployments. Sin la
    // validación previa, la escritura llegaba al motor y devolvía 500 por violación
    // de CHECK en vez de un 400 con un mensaje utilizable.
    assertThatThrownBy(() -> repository.updateFallbacks(ModelFunction.EMBEDDING, List.of(UUID.randomUUID())))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no admite cadena de despliegue de respaldo");

    assertThatThrownBy(() -> repository.updateFallbacks(null, List.of(UUID.randomUUID())))
        .isInstanceOf(IllegalArgumentException.class);

    // Rechazado antes de tocar la base: no debe ejecutar ni el delete.
    verify(jdbc, never()).update(anyString(), eq("embedding"));
  }

  @Test
  void recordSwitch_executesInsert() {
    UUID prev = UUID.randomUUID();
    UUID next = UUID.randomUUID();

    repository.recordSwitch(ModelFunction.EVALUATOR, "FALLBACK", prev, next, "Timeout");

    verify(jdbc).update(
        anyString(),
        any(UUID.class),
        eq(ORGANIZATION),
        eq("evaluator"),
        eq("FALLBACK"),
        eq(prev),
        eq(next),
        eq("Timeout"),
        any(Timestamp.class));
  }

  @Test
  void listSwitches_executesQueryAndMapsRows() throws SQLException {
    ArgumentCaptor<RowMapper<ProviderSwitchRecord>> captor = ArgumentCaptor.forClass(RowMapper.class);
    repository.listSwitches(ModelFunction.EVALUATOR);
    verify(jdbc).query(anyString(), captor.capture(), eq(ORGANIZATION), eq("evaluator"));

    ResultSet rs = mock(ResultSet.class);
    UUID id = UUID.randomUUID();
    UUID prev = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    Timestamp now = Timestamp.from(Instant.now());

    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getString("function")).thenReturn("evaluation");
    when(rs.getString("direction")).thenReturn("FALLBACK");
    when(rs.getObject("previous_deployment_id", UUID.class)).thenReturn(prev);
    when(rs.getObject("new_deployment_id", UUID.class)).thenReturn(next);
    when(rs.getString("reason")).thenReturn("Quota");
    when(rs.getTimestamp("occurred_at")).thenReturn(now);

    ProviderSwitchRecord record = captor.getValue().mapRow(rs, 1);

    assertThat(record.id()).isEqualTo(id);
    assertThat(record.function()).isEqualTo("evaluation");
    assertThat(record.direction()).isEqualTo("FALLBACK");
    assertThat(record.previousDeploymentId()).isEqualTo(prev);
    assertThat(record.newDeploymentId()).isEqualTo(next);
    assertThat(record.reason()).isEqualTo("Quota");
    assertThat(record.occurredAt()).isEqualTo(now.toInstant());
  }
}
