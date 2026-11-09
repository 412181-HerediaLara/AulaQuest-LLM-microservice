package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.ReservationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.Usage;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class GatewayBudgetRepositoryTest {

  private JdbcTemplate jdbc;
  private Clock fixedClock;
  private GatewayBudgetRepository repository;
  private final Instant now = Instant.parse("2026-10-06T12:00:00Z");

  private static final UUID ORGANIZATION = ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID;

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    fixedClock = Clock.fixed(now, ZoneOffset.UTC);
    repository = new GatewayBudgetRepository(jdbc, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope(),
        new GatewayBudgetRepository.DefaultPolicy(1000L, 2_000_000L, new java.math.BigDecimal("20.00")), fixedClock);
  }

  @Test
  void reserve_throwsWhenMissingPolicy() {
    when(jdbc.queryForObject(anyString(), eq(Long.class), anyString())).thenReturn(1L);
    when(jdbc.query(contains("gateway_budget_policies"), any(RowMapper.class), eq(ORGANIZATION), eq("TUTOR")))
        .thenReturn(java.util.List.of());

    ReservationRequest request = new ReservationRequest(
        ModelFunction.TUTOR,
        null,
        null,
        UUID.randomUUID(),
        1,
        1000L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    assertThatThrownBy(() -> repository.reserve(request))
        .isInstanceOf(EvaluatorUnavailableException.class)
        .hasMessageContaining("no existe política vigente");
  }

  @Test
  void reserve_appliesTheConfiguredDefaultWhenTheOrganizationHasNoEvaluatorPolicy() {
    when(jdbc.query(contains("gateway_budget_policies"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR")))
        .thenReturn(java.util.List.of());
    when(jdbc.queryForObject(contains("coalesce(sum"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR"),
        any(LocalDate.class))).thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(1000L);
          return mapper.mapRow(rs, 1);
        });
    ReservationRequest request = new ReservationRequest(ModelFunction.EVALUATOR, null, null, UUID.randomUUID(), 1,
        1L, 0.01, null, "req-1", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    // The default of application.yml allows 1000 calls a day: the 1001st is refused.
    assertThatThrownBy(() -> repository.reserve(request)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void reserve_returnsExistingWhenRunIdPresent() throws SQLException {
    UUID runId = UUID.randomUUID();
    UUID resId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();

    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject(1, UUID.class)).thenReturn(resId);
    when(rs.getString(2)).thenReturn("EVALUATOR");
    when(rs.getObject(3, LocalDate.class)).thenReturn(LocalDate.of(2026, 10, 6));
    when(rs.getObject(4, UUID.class)).thenReturn(null);
    when(rs.getObject(5, UUID.class)).thenReturn(runId);
    when(rs.getObject(6, UUID.class)).thenReturn(cohortId);
    when(rs.getString(7)).thenReturn("HELD");
    when(rs.getInt(8)).thenReturn(1);
    when(rs.getLong(9)).thenReturn(1000L);
    when(rs.getDouble(10)).thenReturn(0.01);
    when(rs.getTimestamp(11)).thenReturn(Timestamp.from(now));
    when(rs.getTimestamp(12)).thenReturn(null);

    when(jdbc.query(contains("calibration_run_id=?"), any(RowMapper.class), eq(runId), eq("HELD")))
        .thenAnswer(inv -> {
          RowMapper<BudgetReservation> mapper = inv.getArgument(1);
          return List.of(mapper.mapRow(rs, 1));
        });
    when(jdbc.query(contains("calibration_run_id=?"), any(RowMapper.class), eq(runId), eq("CONSUMED")))
        .thenReturn(List.of());

    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        runId,
        cohortId,
        1,
        1000L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    BudgetReservation res = repository.reserve(request);
    assertThat(res.reservationId()).isEqualTo(resId);
    assertThat(res.calibrationRunId()).isEqualTo(runId);
  }

  @Test
  void reserve_throwsWhenQuotaExceeded() {
    when(jdbc.queryForObject(anyString(), eq(Long.class), anyString())).thenReturn(1L);

    // Mock policy query
    when(jdbc.query(contains("gateway_budget_policies"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR")))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(10L); // maxCalls
          when(rs.getLong(2)).thenReturn(10000L); // maxTokens
          when(rs.getDouble(3)).thenReturn(10.0); // maxCostUsd
          return java.util.List.of(mapper.mapRow(rs, 1));
        });

    // Mock usage query
    when(jdbc.queryForObject(contains("coalesce(sum"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR"), any(LocalDate.class)))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(8L); // consumedCalls
          when(rs.getLong(2)).thenReturn(2L); // heldCalls (total calls = 10)
          when(rs.getLong(3)).thenReturn(5000L); // consumedTokens
          when(rs.getLong(4)).thenReturn(1000L); // heldTokens
          when(rs.getDouble(5)).thenReturn(5.0); // consumedCost
          when(rs.getDouble(6)).thenReturn(1.0); // heldCost
          return mapper.mapRow(rs, 1);
        });

    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        UUID.randomUUID(),
        1,
        500L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    assertThatThrownBy(() -> repository.reserve(request))
        .isInstanceOf(BudgetExceededException.class)
        .hasMessageContaining("cuota agregada excedida");
  }

  @Test
  void reserve_throwsWhenDuplicateActiveRun() {
    when(jdbc.queryForObject(anyString(), eq(Long.class), anyString())).thenReturn(1L);

    // Policy query: high limits
    when(jdbc.query(contains("gateway_budget_policies"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR")))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(1000L);
          when(rs.getLong(2)).thenReturn(100000L);
          when(rs.getDouble(3)).thenReturn(100.0);
          return java.util.List.of(mapper.mapRow(rs, 1));
        });

    // Usage query: 0
    when(jdbc.queryForObject(contains("coalesce(sum"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR"), any(LocalDate.class)))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(0L);
          when(rs.getLong(2)).thenReturn(0L);
          when(rs.getLong(3)).thenReturn(0L);
          when(rs.getLong(4)).thenReturn(0L);
          when(rs.getDouble(5)).thenReturn(0.0);
          when(rs.getDouble(6)).thenReturn(0.0);
          return mapper.mapRow(rs, 1);
        });

    when(jdbc.update(contains("insert into llm.gateway_budget_reservations"), any(Object[].class)))
        .thenThrow(new DuplicateKeyException("unique_violation"));

    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        UUID.randomUUID(),
        1,
        500L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    assertThatThrownBy(() -> repository.reserve(request))
        .isInstanceOf(BudgetExceededException.class)
        .hasMessageContaining("Ya existe una corrida activa para el sujeto");
  }

  @Test
  void reserve_persistsAndReturnsHold() throws SQLException {
    when(jdbc.queryForObject(anyString(), eq(Long.class), anyString())).thenReturn(1L);

    when(jdbc.query(contains("gateway_budget_policies"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR")))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(1000L);
          when(rs.getLong(2)).thenReturn(100000L);
          when(rs.getDouble(3)).thenReturn(100.0);
          return java.util.List.of(mapper.mapRow(rs, 1));
        });

    when(jdbc.queryForObject(contains("coalesce(sum"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR"), any(LocalDate.class)))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(0L);
          when(rs.getLong(2)).thenReturn(0L);
          when(rs.getLong(3)).thenReturn(0L);
          when(rs.getLong(4)).thenReturn(0L);
          when(rs.getDouble(5)).thenReturn(0.0);
          when(rs.getDouble(6)).thenReturn(0.0);
          return mapper.mapRow(rs, 1);
        });

    UUID cohortId = UUID.randomUUID();
    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        cohortId,
        1,
        500L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    when(jdbc.update(contains("insert into llm.gateway_budget_reservations"), any(Object[].class)))
        .thenReturn(1);

    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject(1, UUID.class)).thenReturn(UUID.randomUUID());
    when(rs.getString(2)).thenReturn("EVALUATOR");
    when(rs.getObject(3, LocalDate.class)).thenReturn(LocalDate.of(2026, 10, 6));
    when(rs.getObject(4, UUID.class)).thenReturn(null);
    when(rs.getObject(5, UUID.class)).thenReturn(null);
    when(rs.getObject(6, UUID.class)).thenReturn(cohortId);
    when(rs.getString(7)).thenReturn("HELD");
    when(rs.getInt(8)).thenReturn(1);
    when(rs.getLong(9)).thenReturn(500L);
    when(rs.getDouble(10)).thenReturn(0.01);
    when(rs.getTimestamp(11)).thenReturn(Timestamp.from(now));
    when(rs.getTimestamp(12)).thenReturn(null);

    when(jdbc.query(contains("reservation_id="), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(inv -> {
          RowMapper<BudgetReservation> mapper = inv.getArgument(1);
          return List.of(mapper.mapRow(rs, 1));
        });

    BudgetReservation res = repository.reserve(request);
    assertThat(res.courseCohortId()).isEqualTo(cohortId);
    assertThat(res.status()).isEqualTo(BudgetReservation.Status.HELD);
  }

  @Test
  void release_returnsEmptyWhenNullId() {
    assertThat(repository.release(null)).isEmpty();
  }

  @Test
  void release_updatesHeldReservation() {
    UUID resId = UUID.randomUUID();
    when(jdbc.update(contains("update llm.gateway_budget_reservations set status='RELEASED'"), eq(Timestamp.from(now)), eq(resId)))
        .thenReturn(1);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(resId))).thenReturn(List.of());

    Optional<BudgetReservation> released = repository.release(resId);
    assertThat(released).isEmpty();
    verify(jdbc).update(contains("update llm.gateway_budget_reservations set status='RELEASED'"), eq(Timestamp.from(now)), eq(resId));
  }

  @Test
  void consume_returnsEmptyWhenNullId() {
    assertThat(repository.consume(null, new Usage(1, 100L, 0.01))).isEmpty();
  }

  @Test
  void consume_updatesHeldReservationWithUsage() {
    UUID resId = UUID.randomUUID();
    Usage usage = new Usage(1, 250L, 0.005);
    when(jdbc.update(contains("update llm.gateway_budget_reservations set status='CONSUMED'"), eq(1), eq(250L), eq(0.005), eq(Timestamp.from(now)), eq(resId)))
        .thenReturn(1);
    when(jdbc.query(anyString(), any(RowMapper.class), eq(resId))).thenReturn(List.of());

    Optional<BudgetReservation> consumed = repository.consume(resId, usage);
    assertThat(consumed).isEmpty();
    verify(jdbc).update(contains("update llm.gateway_budget_reservations set status='CONSUMED'"), eq(1), eq(250L), eq(0.005), eq(Timestamp.from(now)), eq(resId));
  }

  @Test
  void reserve_reusesHeldReservationWithinLease() throws SQLException {
    UUID runId = UUID.randomUUID();
    UUID resId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();

    ResultSet rs = budgetRow(resId, runId, cohortId, "HELD", now.plusSeconds(60));
    when(jdbc.query(contains("calibration_run_id=?"), any(RowMapper.class), eq(runId), eq("HELD")))
        .thenAnswer(inv -> {
          RowMapper<BudgetReservation> mapper = inv.getArgument(1);
          return List.of(mapper.mapRow(rs, 1));
        });

    BudgetReservation res = repository.reserve(request(runId, cohortId));

    assertThat(res.reservationId()).isEqualTo(resId);
    assertThat(res.calibrationRunId()).isEqualTo(runId);
  }

  @Test
  void reserve_doesNotReuseExpiredHeldReservation() throws SQLException {
    UUID runId = UUID.randomUUID();
    UUID staleId = UUID.randomUUID();
    UUID freshId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();

    ResultSet staleRs = budgetRow(staleId, runId, cohortId, "HELD", now.minusSeconds(60));
    when(jdbc.query(contains("calibration_run_id=?"), any(RowMapper.class), eq(runId), eq("HELD")))
        .thenAnswer(inv -> {
          RowMapper<BudgetReservation> mapper = inv.getArgument(1);
          return List.of(mapper.mapRow(staleRs, 1));
        });
    when(jdbc.query(contains("calibration_run_id=?"), any(RowMapper.class), eq(runId), eq("CONSUMED")))
        .thenReturn(List.of());

    when(jdbc.queryForObject(anyString(), eq(Long.class), anyString())).thenReturn(1L);
    when(jdbc.query(contains("gateway_budget_policies"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR")))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(1000L);
          when(rs.getLong(2)).thenReturn(100000L);
          when(rs.getDouble(3)).thenReturn(100.0);
          return java.util.List.of(mapper.mapRow(rs, 1));
        });
    when(jdbc.queryForObject(contains("coalesce(sum"), any(RowMapper.class), eq(ORGANIZATION), eq("EVALUATOR"), any(LocalDate.class)))
        .thenAnswer(inv -> {
          RowMapper<?> mapper = inv.getArgument(1);
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(0L);
          when(rs.getLong(2)).thenReturn(0L);
          when(rs.getLong(3)).thenReturn(0L);
          when(rs.getLong(4)).thenReturn(0L);
          when(rs.getDouble(5)).thenReturn(0.0);
          when(rs.getDouble(6)).thenReturn(0.0);
          return mapper.mapRow(rs, 1);
        });

    when(jdbc.update(contains("set status='EXPIRED'"), any(Timestamp.class), any(UUID.class), any(Timestamp.class)))
        .thenReturn(1);
    when(jdbc.update(contains("insert into llm.gateway_budget_reservations"), any(Object[].class)))
        .thenReturn(1);

    ResultSet freshRs = budgetRow(freshId, runId, cohortId, "HELD", now.plusSeconds(60));
    when(jdbc.query(contains("reservation_id="), any(RowMapper.class), any(UUID.class)))
        .thenAnswer(inv -> {
          RowMapper<BudgetReservation> mapper = inv.getArgument(1);
          return List.of(mapper.mapRow(freshRs, 1));
        });

    BudgetReservation res = repository.reserve(request(runId, cohortId));

    assertThat(res.reservationId()).isEqualTo(freshId);
    verify(jdbc).update(contains("set status='EXPIRED'"), any(Timestamp.class), any(UUID.class), any(Timestamp.class));
  }

  @Test
  void expireHeldReservations_updatesExpiredReservations() {
    when(jdbc.update(contains("update llm.gateway_budget_reservations set status='EXPIRED'"), eq(Timestamp.from(now)), eq(Timestamp.from(now))))
        .thenReturn(3);

    int expired = repository.expireHeldReservations();
    assertThat(expired).isEqualTo(3);
    verify(jdbc).update(contains("update llm.gateway_budget_reservations set status='EXPIRED'"), eq(Timestamp.from(now)), eq(Timestamp.from(now)));
  }

  private ResultSet budgetRow(UUID resId, UUID runId, UUID cohortId, String status, Instant leaseUntil)
      throws SQLException {
    ResultSet rs = mock(ResultSet.class);
    when(rs.getObject(1, UUID.class)).thenReturn(resId);
    when(rs.getString(2)).thenReturn("EVALUATOR");
    when(rs.getObject(3, LocalDate.class)).thenReturn(LocalDate.of(2026, 10, 6));
    when(rs.getObject(4, UUID.class)).thenReturn(null);
    when(rs.getObject(5, UUID.class)).thenReturn(runId);
    when(rs.getObject(6, UUID.class)).thenReturn(cohortId);
    when(rs.getString(7)).thenReturn(status);
    when(rs.getInt(8)).thenReturn(1);
    when(rs.getLong(9)).thenReturn(1000L);
    when(rs.getDouble(10)).thenReturn(0.01);
    when(rs.getTimestamp(11)).thenReturn(Timestamp.from(now));
    when(rs.getTimestamp(12)).thenReturn(leaseUntil == null ? null : Timestamp.from(leaseUntil));
    return rs;
  }

  private ReservationRequest request(UUID runId, UUID cohortId) {
    return new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        runId,
        cohortId,
        1,
        1000L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
  }
}
