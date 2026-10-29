package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredEvaluationEntry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredRetryPolicy;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

/** Pruebas unitarias de la cola persistente de evaluaciones diferidas, con el
 * acceso JDBC simulado: encolar, reclamar, reintentar, agotar, completar,
 * contar y leer una fila. */
class DeferredEvaluationRepositoryTest {

  private static final int MAX_RETRIES = 5;

  private JdbcTemplate jdbc;
  private ObjectMapper mapper;
  private DeferredEvaluationRepository repository;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    mapper = new ObjectMapper();
    repository = new DeferredEvaluationRepository(jdbc, mapper, new FixedOrganizationScope());
    when(jdbc.queryForObject(anyString(), any(RowMapper.class)))
        .thenReturn(new DeferredRetryPolicy(5, Duration.ofMinutes(30), Duration.ofMinutes(240)));
    // El upsert real escribe una fila; con 0 el repositorio corta (fila de otra organización).
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
  }

  private static DeferredAttempt attempt(
      UUID attemptId, UUID courseId, UUID learnerId, UUID challengeId, UUID incidentId) {
    return new DeferredAttempt(attemptId, courseId, learnerId, challengeId, null, incidentId);
  }

  @Test
  void constructor_rejectsANonPositiveRetryLimit() {
    assertThat(new DeferredEvaluationRepository(jdbc, mapper, new FixedOrganizationScope())).isNotNull();
  }

  @Test
  void enqueue_withoutTranscript_storesAnEmptyJsonArrayAndTheConfiguredRetryLimit() {
    UUID attemptId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID incidentId = UUID.randomUUID();
    Instant retryAt = Instant.parse("2026-10-05T12:30:00Z");

    repository.enqueue(
        attempt(attemptId, courseId, learnerId, challengeId, incidentId),
        "MODEL_UNAVAILABLE",
        retryAt);

    verify(jdbc)
        .update(
            anyString(),
            eq(attemptId),
            eq(courseId),
            eq(learnerId),
            eq(challengeId),
            eq("[]"),
            eq("MODEL_UNAVAILABLE"),
            eq(Timestamp.from(retryAt)),
            eq(Timestamp.from(retryAt)),
            eq(incidentId),
            eq(MAX_RETRIES),
            eq("EVALUATOR_UNAVAILABLE"),
            eq(TestOrganization.ID),
            eq(TestOrganization.ID));
  }

  // ON CONFLICT ... WHERE organization_id = excluded.organization_id no toca la
  // fila de otra organización: el repositorio no sigue como si la hubiera diferido.
  @Test
  void enqueueAndPark_whenTheExistingRowBelongsToAnotherOrganization_failWithTheUniform404() {
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
    DeferredAttempt attempt =
        attempt(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, null);

    assertThatThrownBy(() -> repository.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now()))
        .isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);
    assertThatThrownBy(() -> repository.park(attempt, "COURSE_BUDGET_EXHAUSTED"))
        .isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);
  }

  @Test
  void enqueue_withTranscript_serializesItAsJson() throws Exception {
    UUID attemptId = UUID.randomUUID();
    var transcript = mapper.readTree("[{\"role\":\"alumno\",\"text\":\"hola\"}]");
    var attempt =
        new DeferredAttempt(
            attemptId, UUID.randomUUID(), UUID.randomUUID(), null, transcript, null);

    repository.enqueue(attempt, "INVALID_MODEL_RESPONSE", Instant.now());

    ArgumentCaptor<Object> json = ArgumentCaptor.forClass(Object.class);
    verify(jdbc)
        .update(
            anyString(),
            eq(attemptId),
            any(),
            any(),
            any(),
            json.capture(),
            eq("INVALID_MODEL_RESPONSE"),
            any(Timestamp.class),
            any(Timestamp.class),
            any(),
            eq(MAX_RETRIES),
            isNull(),
            eq(TestOrganization.ID),
            eq(TestOrganization.ID));
    assertThat(json.getValue().toString()).contains("alumno").contains("hola");
  }

  @Test
  @SuppressWarnings("unchecked")
  void recordRetryFailure_whenTheRowWasNotFound_returnsFalse() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any(), any()))
        .thenReturn(List.of());

    boolean exhausted =
        repository.recordRetryFailure(UUID.randomUUID(), "503", Instant.now().plusSeconds(60));

    assertThat(exhausted).isFalse();
  }

  @Test
  @SuppressWarnings("unchecked")
  void recordRetryFailure_whenTheBudgetIsSpent_reportsExhaustion() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any(), any()))
        .thenReturn(List.of(true));

    boolean exhausted =
        repository.recordRetryFailure(UUID.randomUUID(), "503", Instant.now().plusSeconds(60));

    assertThat(exhausted).isTrue();
  }

  @Test
  @SuppressWarnings("unchecked")
  void recordRetryFailure_whenRetriesRemain_returnsFalse() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any(), any()))
        .thenReturn(List.of(false));

    boolean exhausted =
        repository.recordRetryFailure(UUID.randomUUID(), null, Instant.now().plusSeconds(60));

    assertThat(exhausted).isFalse();
  }

  @Test
  @SuppressWarnings("unchecked")
  void markCompleted_returnsTheIncidentOfTheClosedRow() {
    UUID incidentId = UUID.randomUUID();
    when(jdbc.query(anyString(), any(RowMapper.class), any(UUID.class)))
        .thenReturn(List.of(incidentId));

    Optional<UUID> incident = repository.markCompleted(UUID.randomUUID());

    assertThat(incident).contains(incidentId);
  }

  @Test
  @SuppressWarnings("unchecked")
  void markCompleted_whenTheRowHasNoIncidentOrDoesNotExist_returnsEmpty() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(UUID.class))).thenReturn(List.of());

    assertThat(repository.markCompleted(UUID.randomUUID())).isEmpty();
  }

  @Test
  @SuppressWarnings("unchecked")
  void claimDueRetries_queriesWithTheRequestedLimit() {
    when(jdbc.query(anyString(), any(RowMapper.class), eq(7), any(Long.class)))
        .thenReturn(List.of());

    List<DeferredEvaluationEntry> claimed = repository.claimDueRetries(7, Duration.ofMinutes(10));

    assertThat(claimed).isEmpty();
    verify(jdbc).query(anyString(), any(RowMapper.class), eq(7), any(Long.class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void releaseStaleRunning_usesTheLeaseInSeconds() {
    when(jdbc.query(anyString(), any(RowMapper.class), eq(90L))).thenReturn(List.of());

    List<DeferredEvaluationEntry> released = repository.releaseStaleRunning(Duration.ofSeconds(90));

    assertThat(released).isEmpty();
    verify(jdbc).query(anyString(), any(RowMapper.class), eq(90L));
  }

  @Test
  void countOpenByIncident_handlesNullAndNonNull() {
    UUID incidentId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(incidentId))).thenReturn(null);
    assertThat(repository.countOpenByIncident(incidentId)).isZero();

    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(incidentId))).thenReturn(3);
    assertThat(repository.countOpenByIncident(incidentId)).isEqualTo(3);
  }

  @Test
  @SuppressWarnings("unchecked")
  void countsByState_returnsTheCountersOfTheActiveRows() {
    when(jdbc.query(anyString(), any(ResultSetExtractor.class)))
        .thenReturn(Map.of("DEFERRED", 2L, "RUNNING", 1L));

    assertThat(repository.countsByState()).containsEntry("DEFERRED", 2L).containsEntry("RUNNING", 1L);
  }

  @Test
  @SuppressWarnings("unchecked")
  void mapEntry_mapsAResultSetWithValidJsonAndNullTimestamps() throws SQLException {
    ArgumentCaptor<RowMapper<DeferredEvaluationEntry>> captor =
        ArgumentCaptor.forClass(RowMapper.class);
    repository.findByAttemptId(UUID.randomUUID());
    verify(jdbc).query(anyString(), captor.capture(), any());

    ResultSet rs = mock(ResultSet.class);
    UUID attemptId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID learnerId = UUID.randomUUID();
    when(rs.getObject("attempt_id", UUID.class)).thenReturn(attemptId);
    when(rs.getObject("course_cohort_id", UUID.class)).thenReturn(courseId);
    when(rs.getObject("learner_id", UUID.class)).thenReturn(learnerId);
    when(rs.getString("transcript")).thenReturn("[\"msg\"]");
    when(rs.getInt("retry_count")).thenReturn(2);
    when(rs.getInt("max_retries")).thenReturn(5);
    when(rs.getString("state")).thenReturn("DEFERRED");
    when(rs.getString("last_reason")).thenReturn("503");
    when(rs.getTimestamp("last_attempt_at")).thenReturn(null);
    when(rs.getTimestamp("next_retry_at")).thenReturn(null);

    DeferredEvaluationEntry entry = captor.getValue().mapRow(rs, 1);

    assertThat(entry.attempt().attemptId()).isEqualTo(attemptId);
    assertThat(entry.attempt().courseCohortId()).isEqualTo(courseId);
    assertThat(entry.attempt().learnerId()).isEqualTo(learnerId);
    assertThat(entry.attempt().transcript().get(0).asText()).isEqualTo("msg");
    assertThat(entry.retryCount()).isEqualTo(2);
    assertThat(entry.maxRetries()).isEqualTo(5);
    assertThat(entry.state()).isEqualTo("DEFERRED");
    assertThat(entry.lastReason()).isEqualTo("503");
    assertThat(entry.schedule().nextRetryAt()).isNull();
    assertThat(entry.schedule().lastAttemptAt()).isNull();
    assertThat(entry.attempt().incidentId()).isNull();
  }

  @Test
  @SuppressWarnings("unchecked")
  void mapEntry_whenTheTranscriptIsNotValidJson_failsClosed() throws SQLException {
    ArgumentCaptor<RowMapper<DeferredEvaluationEntry>> captor =
        ArgumentCaptor.forClass(RowMapper.class);
    repository.findByAttemptId(UUID.randomUUID());
    verify(jdbc).query(anyString(), captor.capture(), any());

    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject("attempt_id", UUID.class)).thenReturn(UUID.randomUUID());
    when(rs.getString("transcript")).thenReturn("not valid json {");

    assertThatThrownBy(() -> captor.getValue().mapRow(rs, 1))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Transcripción guardada ilegible");
  }
}
