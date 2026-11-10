package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.AttemptSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.IncidentSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.ReenqueueRequest;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.ReprocessingRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.SkillVersionSnapshot;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class SkillIncidentReprocessingRepositoryTest {

  private JdbcTemplate jdbc;
  private SkillIncidentReprocessingRepository repository;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    repository = new SkillIncidentReprocessingRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());
  }

  @Test
  void findIncidentMapsStatusAndReason() throws SQLException {
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of());
    ArgumentCaptor<RowMapper<IncidentSnapshot>> captor = ArgumentCaptor.forClass(RowMapper.class);

    assertThat(repository.findIncident(UUID.randomUUID())).isEmpty();
    verify(jdbc).query(anyString(), captor.capture(), any(), any());

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("status")).thenReturn("RESOLVED");
    when(rs.getString("reason_code")).thenReturn("SKILL_INCIDENT");
    IncidentSnapshot snapshot = captor.getValue().mapRow(rs, 1);

    assertThat(snapshot.status()).isEqualTo("RESOLVED");
    assertThat(snapshot.reasonCode()).isEqualTo("SKILL_INCIDENT");
  }

  @Test
  void findSkillVersionMapsState() throws SQLException {
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of());
    ArgumentCaptor<RowMapper<SkillVersionSnapshot>> captor =
        ArgumentCaptor.forClass(RowMapper.class);

    repository.findSkillVersion(UUID.randomUUID());
    verify(jdbc).query(anyString(), captor.capture(), any(), any());

    ResultSet rs = mock(ResultSet.class);
    when(rs.getString("state")).thenReturn("AVAILABLE");
    assertThat(captor.getValue().mapRow(rs, 1).state()).isEqualTo("AVAILABLE");
  }

  @Test
  void findAttemptMapsPartitionSnapshotAndTranscriptHash() throws SQLException {
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of());
    ArgumentCaptor<RowMapper<AttemptSnapshot>> captor = ArgumentCaptor.forClass(RowMapper.class);

    repository.findAttempt(UUID.randomUUID());
    verify(jdbc).query(anyString(), captor.capture(), any(), any());

    ResultSet rs = mock(ResultSet.class);
    UUID course = UUID.randomUUID();
    UUID snapshot = UUID.randomUUID();
    when(rs.getObject("course_cohort_id", UUID.class)).thenReturn(course);
    when(rs.getObject("evaluation_profile_snapshot_id", UUID.class)).thenReturn(snapshot);
    when(rs.getString("profile_content")).thenReturn("{\"profile\":1}");
    when(rs.getString("transcript_hash")).thenReturn("abc123");

    AttemptSnapshot attempt = captor.getValue().mapRow(rs, 1);

    assertThat(attempt.courseCohortId()).isEqualTo(course);
    assertThat(attempt.profileSnapshotId()).isEqualTo(snapshot);
    assertThat(attempt.profileContent()).isEqualTo("{\"profile\":1}");
    assertThat(attempt.transcriptHash()).isEqualTo("abc123");
  }

  @Test
  void findByIdempotencyKeyMapsRunAndEmptyWhenAbsent() throws SQLException {
    when(jdbc.query(anyString(), any(RowMapper.class), any())).thenReturn(List.of());
    ArgumentCaptor<RowMapper<ReprocessingRun>> captor = ArgumentCaptor.forClass(RowMapper.class);

    assertThat(repository.findByIdempotencyKey("missing")).isEmpty();
    verify(jdbc).query(anyString(), captor.capture(), eq("missing"));

    ResultSet rs = mock(ResultSet.class);
    UUID runId = UUID.randomUUID();
    when(rs.getObject("reprocessing_run_id", UUID.class)).thenReturn(runId);
    when(rs.getString("status")).thenReturn("COMPLETED");
    ReprocessingRun run = captor.getValue().mapRow(rs, 1);

    assertThat(run.reprocessingRunId()).isEqualTo(runId);
    assertThat(run.status()).isEqualTo("COMPLETED");
  }

  @Test
  void retryFailedOnlyReopensFailedRows() {
    when(jdbc.query(anyString(), any(RowMapper.class), eq("retry-key")))
        .thenReturn(List.of());

    assertThat(repository.retryFailed("retry-key")).isEmpty();

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(sql.capture(), any(RowMapper.class), eq("retry-key"));
    assertThat(sql.getValue()).contains("status = 'FAILED'").contains("status = 'PENDING'");
  }

  @Test
  void markFailedBoundsAndDefaultsTheReason() {
    when(jdbc.update(anyString(), any(), any())).thenReturn(1);

    repository.markFailed(UUID.randomUUID(), null);

    ArgumentCaptor<Object> reason = ArgumentCaptor.forClass(Object.class);
    verify(jdbc).update(anyString(), reason.capture(), any());
    assertThat((String) reason.getValue()).isEqualTo("REPROCESSING_FAILED");
  }

  @Test
  void markFailedTruncatesLongProviderMessages() {
    when(jdbc.update(anyString(), any(), any())).thenReturn(1);

    repository.markFailed(UUID.randomUUID(), "x".repeat(200));

    ArgumentCaptor<Object> reason = ArgumentCaptor.forClass(Object.class);
    verify(jdbc).update(anyString(), reason.capture(), any());
    assertThat((String) reason.getValue()).hasSize(64);
  }

  @Test
  void reenqueueAttemptReportsWhetherTheRowWasUpdated() {
    UUID origin = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any())).thenReturn(1, 0);

    assertThat(repository.reenqueueAttempt(
            new ReenqueueRequest(attempt, origin, "reason", "key", "request", "trace")))
        .isTrue();
    assertThat(repository.reenqueueAttempt(
            new ReenqueueRequest(attempt, origin, "reason", "key", "request", "trace")))
        .isFalse();
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc, times(2)).update(sql.capture(), any(), any(), any(), any(), any(), any());
    assertThat(sql.getAllValues()).allSatisfy(statement -> {
      assertThat(statement).contains("state in ('DEFERRED', 'QUEUED', 'RETRY_WAIT')");
      assertThat(statement).contains("transcript is not null");
      assertThat(statement).contains("deferred_evaluation_resumptions");
    });
  }

  @Test
  void markRunningAndCompletedIssueUpdatesForTheRun() {
    when(jdbc.update(anyString(), any(Object.class))).thenReturn(1);
    UUID runId = UUID.randomUUID();

    repository.markRunning(runId);
    repository.markCompleted(runId);

    verify(jdbc, times(2)).update(anyString(), eq(runId));
  }
}
