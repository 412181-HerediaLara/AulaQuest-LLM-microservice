package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository.EvaluatorIncident;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class EvaluatorIncidentRepositoryTest {

  private JdbcTemplate jdbc;
  private EvaluatorIncidentRepository repository;

  private static final UUID ORGANIZATION = ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    repository = new EvaluatorIncidentRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
  }

  @Test
  void openIncident_whenNoOpenIncident_insertsAndReturnsNewId() {
    when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(1);

    UUID deploymentId = UUID.randomUUID();
    var result = repository.openIncidentIfNone("QUOTA_EXCEEDED", deploymentId);

    assertThat(result).isPresent();
    assertThat(result.orElseThrow().reasonCode()).isEqualTo("QUOTA_EXCEEDED");
    assertThat(result.orElseThrow().deploymentId()).isEqualTo(deploymentId);
    verify(jdbc).update(anyString(), any(), eq(ORGANIZATION), eq("QUOTA_EXCEEDED"), eq(deploymentId), any());
  }

  @Test
  void openIncident_whenAnotherOpenIncidentWins_returnsEmpty() {
    when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(0);

    var result = repository.openIncidentIfNone("MODEL_UNAVAILABLE", null);

    assertThat(result).isEmpty();
  }

  @Test
  void openIncidentIfNone_whenNoOpenIncident_returnsTheNewOne() {
    when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(1);

    var opened = repository.openIncidentIfNone("MODEL_UNAVAILABLE", null);

    assertThat(opened).isPresent();
    assertThat(opened.get().status()).isEqualTo("OPEN");
    assertThat(opened.get().reasonCode()).isEqualTo("MODEL_UNAVAILABLE");
  }

  @Test
  void openIncidentIfNone_whenOneIsAlreadyOpen_returnsEmptyAndInsertsNothing() {
    // Es lo que evita que EVALUATOR_UNAVAILABLE se reemita por cada intento diferido
    // mientras el evaluador sigue caído: sin esta distinción, una sola caída
    // inundaría el tópico con un evento por intento.
    when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(0);
    var opened = repository.openIncidentIfNone("MODEL_UNAVAILABLE", null);

    assertThat(opened).isEmpty();
    verify(jdbc).update(anyString(), any(), eq(ORGANIZATION), eq("MODEL_UNAVAILABLE"), eq(null), any());
  }

  @Test
  void resolveIncident_executesUpdate() {
    UUID incidentId = UUID.randomUUID();
    repository.resolveIncident(incidentId);

    verify(jdbc).update(anyString(), eq(incidentId), eq(ORGANIZATION));
  }

  @Test
  void findOpenIncident_mapsRowsCorrectly() throws SQLException {
    ArgumentCaptor<RowMapper<EvaluatorIncident>> captor = ArgumentCaptor.forClass(RowMapper.class);
    repository.findOpenIncident();
    verify(jdbc).query(anyString(), captor.capture(), eq(ORGANIZATION));

    ResultSet rs = mock(ResultSet.class);
    UUID id = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    Timestamp now = Timestamp.from(Instant.now());

    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getString("status")).thenReturn("OPEN");
    when(rs.getString("reason_code")).thenReturn("MODEL_DOWN");
    when(rs.getObject("deployment_id", UUID.class)).thenReturn(deploymentId);
    when(rs.getTimestamp("opened_at")).thenReturn(now);

    EvaluatorIncident incident = captor.getValue().mapRow(rs, 1);

    assertThat(incident.id()).isEqualTo(id);
    assertThat(incident.status()).isEqualTo("OPEN");
    assertThat(incident.reasonCode()).isEqualTo("MODEL_DOWN");
    assertThat(incident.deploymentId()).isEqualTo(deploymentId);
    assertThat(incident.openedAt()).isEqualTo(now.toInstant());
  }
}
