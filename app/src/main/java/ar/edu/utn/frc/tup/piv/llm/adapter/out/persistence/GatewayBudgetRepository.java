package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Adaptador JDBC de cuota agregada, bloqueada por función y día UTC. */
@Repository
public class GatewayBudgetRepository implements GatewayBudgetPort {
  /** Límites de la política diaria vigente, compartidos por lectura y admisión. */
  private static final String CURRENT_LIMITS_SQL =
      "select max_calls, max_tokens, max_cost_usd from llm.gateway_budget_policies "
          + "where function_key = ? and period_kind = 'UTC_DAY' and effective_to is null";

  /** Maximum length of an administrator's policy change reason. */
  private static final int MAX_POLICY_REASON_LENGTH = 500;
  /** Minimum timestamp increment if multiple policy versions share a clock instant. */
  private static final long POLICY_TIMESTAMP_INCREMENT_NANOS = 1_000L;
  /** Columna de estado del resultado de reserva. */
  private static final int STATUS_COLUMN = 7;
  /** Columna de llamadas reservadas. */
  private static final int RESERVED_CALLS_COLUMN = 8;
  /** Columna de tokens reservados. */
  private static final int RESERVED_TOKENS_COLUMN = 9;
  /** Columna de costo reservado. */
  private static final int RESERVED_COST_COLUMN = 10;
  /** Columna de creación del hold. */
  private static final int HELD_AT_COLUMN = 11;
  /** Columna de vencimiento del hold. */
  private static final int LEASE_UNTIL_COLUMN = 12;
  /** Columna de llamadas de la política. */
  private static final int POLICY_CALLS_COLUMN = 1;
  /** Columna de tokens de la política. */
  private static final int POLICY_TOKENS_COLUMN = 2;
  /** Columna de costo de la política. */
  private static final int POLICY_COST_COLUMN = 3;
  /** Columna de llamadas consumidas. */
  private static final int TOTAL_CONSUMED_CALLS_COLUMN = 1;
  /** Columna de llamadas retenidas. */
  private static final int TOTAL_HELD_CALLS_COLUMN = 2;
  /** Columna de tokens consumidos. */
  private static final int TOTAL_CONSUMED_TOKENS_COLUMN = 3;
  /** Columna de tokens retenidos. */
  private static final int TOTAL_HELD_TOKENS_COLUMN = 4;
  /** Columna de costo consumido. */
  private static final int TOTAL_CONSUMED_COST_COLUMN = 5;
  /** Columna de costo retenido. */
  private static final int TOTAL_HELD_COST_COLUMN = 6;
  /** Columna de identificador de reserva. */
  private static final int RESERVATION_ID_COLUMN = 1;
  /** Columna de función de reserva. */
  private static final int FUNCTION_COLUMN = 2;
  /** Columna de período de reserva. */
  private static final int PERIOD_COLUMN = 3;
  /** Columna de propietario de reserva. */
  private static final int OWNER_COLUMN = 4;
  /** Columna de corrida de reserva. */
  private static final int RUN_COLUMN = 5;
  /** Columna de cohorte de reserva. */
  private static final int COHORT_COLUMN = 6;
  /** Acceso JDBC a las tablas de cuota. */
  private final JdbcTemplate jdbc;
  /** Reloj para determinar período y marcas temporales. */
  private final Clock clock;

  /** @param jdbcParam acceso JDBC del servicio. */
  @org.springframework.beans.factory.annotation.Autowired
  public GatewayBudgetRepository(JdbcTemplate jdbcParam) {
    this(jdbcParam, Clock.systemUTC());
  }

  /** @param jdbcParam acceso JDBC del servicio.
   * @param clockParam reloj para pruebas de tiempo y expiración. */
  public GatewayBudgetRepository(JdbcTemplate jdbcParam, Clock clockParam) {
    this.jdbc = Objects.requireNonNull(jdbcParam, "jdbcParam no puede ser null");
    this.clock = Objects.requireNonNull(clockParam, "clockParam no puede ser null");
  }

  /** Reserva cuota bajo un lock agregado y una política vigente explícita.
   * @param request parámetros de admisión.
   * @return hold persistido. */
  @Override
  @Transactional
  public BudgetReservation reserve(ReservationRequest request) {
    Objects.requireNonNull(request, "request no puede ser null");
    Objects.requireNonNull(request.function(), "function no puede ser null");
    Objects.requireNonNull(request.courseCohortId(), "courseCohortId no puede ser null");

    LocalDate period = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    String function = request.function().name();
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
        function + ":" + period);
    Instant now = Instant.now(clock);
    if (request.calibrationRunId() != null) {
      Optional<BudgetReservation> held = findByRunAndStatus(request.calibrationRunId(),
          BudgetReservation.Status.HELD);
      if (held.isPresent()) {
        BudgetReservation reservation = held.get();
        if (reservation.leaseUntil() == null || !reservation.leaseUntil().isBefore(now)) {
          return reservation;
        }
        expireHold(reservation.reservationId(), now);
      }
      Optional<BudgetReservation> consumed = findByRunAndStatus(request.calibrationRunId(),
          BudgetReservation.Status.CONSUMED);
      if (consumed.isPresent()) {
        return consumed.get();
      }
    }
    Policy policy;
    try {
      policy = jdbc.queryForObject(
          CURRENT_LIMITS_SQL,
          (rs, row) -> new Policy(rs.getLong(POLICY_CALLS_COLUMN), rs.getLong(POLICY_TOKENS_COLUMN),
              rs.getDouble(POLICY_COST_COLUMN)), function);
    } catch (EmptyResultDataAccessException missingPolicy) {
      throw new EvaluatorUnavailableException(
          "EVALUATOR_UNAVAILABLE: no existe política vigente de cuota para " + function,
          missingPolicy);
    }
    var used = jdbc.queryForObject(
        "select coalesce(sum(case when status = 'CONSUMED' then consumed_calls else 0 end), 0), "
            + "coalesce(sum(case when status = 'HELD' then reserved_calls else 0 end), 0), "
            + "coalesce(sum(case when status = 'CONSUMED' then consumed_tokens else 0 end), 0), "
            + "coalesce(sum(case when status = 'HELD' then reserved_tokens else 0 end), 0), "
            + "coalesce(sum(case when status = 'CONSUMED' then consumed_cost_usd else 0 end), 0), "
            + "coalesce(sum(case when status = 'HELD' then reserved_cost_usd else 0 end), 0) "
            + "from llm.gateway_budget_reservations where function_key = ? and period_start = ?",
        (rs, row) -> new UsageTotals(rs.getLong(TOTAL_CONSUMED_CALLS_COLUMN),
            rs.getLong(TOTAL_HELD_CALLS_COLUMN), rs.getLong(TOTAL_CONSUMED_TOKENS_COLUMN),
            rs.getLong(TOTAL_HELD_TOKENS_COLUMN), rs.getDouble(TOTAL_CONSUMED_COST_COLUMN),
            rs.getDouble(TOTAL_HELD_COST_COLUMN)), function, period);
    if (used.calls() + request.calls() > policy.maxCalls()
        || used.tokens() + request.tokens() > policy.maxTokens()
        || used.costUsd() + request.costUsd() > policy.maxCostUsd()) {
      throw new BudgetExceededException(request.function(), "Reserva preventiva rechazada: cuota agregada excedida");
    }
    UUID id = UUID.randomUUID();
    Timestamp heldAtTimestamp = Timestamp.from(now);
    Timestamp leaseUntilTimestamp = request.leaseUntil() != null ? Timestamp.from(request.leaseUntil()) : null;
    try {
      jdbc.update("insert into llm.gateway_budget_reservations "
          + "(reservation_id,function_key,period_start,owner_user_id,calibration_run_id,course_cohort_id,"
          + "reserved_calls,reserved_tokens,reserved_cost_usd,held_at,lease_until,request_id,traceparent) "
          + "values (?,?,?,?,?,?,?,?,?,?,?,?,?)",
          id, function, period, request.ownerUserId(), request.calibrationRunId(), request.courseCohortId(),
          request.calls(), request.tokens(), request.costUsd(), heldAtTimestamp, leaseUntilTimestamp,
          request.requestId(), request.traceparent());
    } catch (DuplicateKeyException duplicate) {
      BudgetExceededException failure = new BudgetExceededException(
          request.function(), "Ya existe una corrida activa para el sujeto (docente o cohorte)");
      failure.initCause(duplicate);
      throw failure;
    }
    return find(id).orElseThrow();
  }

  /** Libera un hold idempotentemente.
   * @param reservationId identificador del hold.
   * @return reserva liberada, si existe. */
  @Override
  @Transactional
  public Optional<BudgetReservation> release(UUID reservationId) {
    if (reservationId == null) {
      return Optional.empty();
    }
    Timestamp now = Timestamp.from(Instant.now(clock));
    jdbc.update("update llm.gateway_budget_reservations set status='RELEASED', finalized_at=? "
        + "where reservation_id=? and status='HELD'", now, reservationId);
    return find(reservationId);
  }

  /** Concilia uso real y marca el hold como CONSUMED de forma idempotente.
   * @param reservationId identificador del hold.
   * @param usage consumo real informado.
   * @return reserva consumida, si existe. */
  @Override
  @Transactional
  public Optional<BudgetReservation> consume(UUID reservationId, Usage usage) {
    if (reservationId == null) {
      return Optional.empty();
    }
    Objects.requireNonNull(usage, "usage no puede ser null");
    Timestamp now = Timestamp.from(Instant.now(clock));
    jdbc.update("update llm.gateway_budget_reservations set status='CONSUMED', consumed_calls=?, "
        + "consumed_tokens=?, consumed_cost_usd=?, finalized_at=? where reservation_id=? and status='HELD'",
        usage.calls(), usage.tokens(), usage.costUsd(), now, reservationId);
    return find(reservationId);
  }

  /** Reconcilia holds expirados cuyo {@code lease_until} ya venció.
   * @return cantidad de reservas marcadas como EXPIRED. */
  @Override
  @Transactional
  public int expireHeldReservations() {
    Timestamp now = Timestamp.from(Instant.now(clock));
    return jdbc.update(
        "update llm.gateway_budget_reservations set status='EXPIRED', finalized_at=? "
            + "where status='HELD' and lease_until is not null and lease_until < ?",
        now, now);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<BudgetPolicyLimits> currentLimits(ModelFunction function) {
    return jdbc.query(
        CURRENT_LIMITS_SQL,
        (rs, row) -> new BudgetPolicyLimits(rs.getLong(POLICY_CALLS_COLUMN),
            rs.getLong(POLICY_TOKENS_COLUMN), rs.getBigDecimal(POLICY_COST_COLUMN)),
        function.name()).stream().findFirst();
  }

  /** Lists policy history, most recent first.
   * @return all stored policy versions */
  @Override
  public List<GatewayBudgetPort.BudgetPolicyVersion> listPolicies() {
    return jdbc.query("select policy_id,function_key,period_kind,max_calls,max_tokens,max_cost_usd,"
        + "effective_from,effective_to,changed_by_user_id,reason from llm.gateway_budget_policies "
        + "order by function_key,effective_from desc", (rs, row) -> new GatewayBudgetPort.BudgetPolicyVersion(
            rs.getObject("policy_id", UUID.class), rs.getString("function_key"), rs.getString("period_kind"),
            new GatewayBudgetPort.BudgetPolicyLimits(rs.getLong("max_calls"), rs.getLong("max_tokens"),
                rs.getBigDecimal("max_cost_usd")),
            new GatewayBudgetPort.BudgetPolicyDates(rs.getTimestamp("effective_from").toInstant(),
                Optional.ofNullable(rs.getTimestamp("effective_to")).map(Timestamp::toInstant).orElse(null)),
            new GatewayBudgetPort.BudgetPolicyAudit(rs.getObject("changed_by_user_id", UUID.class), rs.getString("reason"))));
  }

  /** Adds a current version and atomically closes the previous version.
   * @param change policy values and administrator audit context
   * @return the newly persisted version */
  @Transactional
  @Override
  public GatewayBudgetPort.BudgetPolicyVersion savePolicy(GatewayBudgetPort.BudgetPolicyChange change) {
    Objects.requireNonNull(change, "change no puede ser null");
    if (!List.of("EVALUATOR", "TUTOR").contains(change.functionKey()) || change.limits() == null
        || change.limits().maxCalls() < 0 || change.limits().maxTokens() < 0
        || change.limits().maxCostUsd() == null || change.limits().maxCostUsd().signum() < 0
        || change.audit() == null || change.audit().actor() == null || change.audit().reason() == null
        || change.audit().reason().isBlank() || change.audit().reason().length() > MAX_POLICY_REASON_LENGTH
        || change.trace() == null) {
      throw new IllegalArgumentException("Política de cuota inválida");
    }
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
        "gateway-budget-policy:" + change.functionKey());
    Instant effectiveFrom = Instant.now(clock);
    List<Timestamp> current = jdbc.query("select effective_from from llm.gateway_budget_policies "
        + "where function_key=? and period_kind='UTC_DAY' and effective_to is null for update",
        (rs, row) -> rs.getTimestamp(1), change.functionKey());
    if (!current.isEmpty()) {
      if (!effectiveFrom.isAfter(current.getFirst().toInstant())) {
        effectiveFrom = current.getFirst().toInstant().plusNanos(POLICY_TIMESTAMP_INCREMENT_NANOS);
      }
      jdbc.update("update llm.gateway_budget_policies set effective_to=? where function_key=? "
          + "and period_kind='UTC_DAY' and effective_to is null", Timestamp.from(effectiveFrom), change.functionKey());
    }
    UUID policyId = UUID.randomUUID();
    jdbc.update("insert into llm.gateway_budget_policies (policy_id,function_key,period_kind,max_calls,"
        + "max_tokens,max_cost_usd,effective_from,changed_by_user_id,reason,request_id,traceparent) "
        + "values (?,?,'UTC_DAY',?,?,?,?,?,?,?,?)", policyId, change.functionKey(),
        change.limits().maxCalls(), change.limits().maxTokens(), change.limits().maxCostUsd(),
        Timestamp.from(effectiveFrom), change.audit().actor(), change.audit().reason().trim(),
        change.trace().requestId(), change.trace().traceparent());
    return new GatewayBudgetPort.BudgetPolicyVersion(policyId, change.functionKey(), "UTC_DAY", change.limits(),
        new GatewayBudgetPort.BudgetPolicyDates(effectiveFrom, null),
        new GatewayBudgetPort.BudgetPolicyAudit(change.audit().actor(), change.audit().reason().trim()));
  }

  /** Inserts a default policy only when no current version exists.
   * @param functionKey limited model function
   * @param maxCalls allowed daily calls
   * @param maxTokens allowed daily tokens
   * @param maxCostUsd allowed daily cost */
  public void seedPolicy(String functionKey, long maxCalls, long maxTokens, BigDecimal maxCostUsd) {
    jdbc.update("insert into llm.gateway_budget_policies (function_key,period_kind,max_calls,max_tokens,"
        + "max_cost_usd,effective_from,reason) select ?,'UTC_DAY',?,?,?,now(),'application.yml default' "
        + "where not exists (select 1 from llm.gateway_budget_policies where function_key=? "
        + "and period_kind='UTC_DAY' and effective_to is null) "
        + "on conflict (function_key,period_kind) where effective_to is null do nothing", functionKey, maxCalls, maxTokens,
        maxCostUsd, functionKey);
  }

  private Optional<BudgetReservation> find(UUID id) {
    return jdbc.query("select reservation_id,function_key,period_start,owner_user_id,calibration_run_id,"
        + "course_cohort_id,status,reserved_calls,reserved_tokens,reserved_cost_usd,held_at,lease_until "
        + "from llm.gateway_budget_reservations where reservation_id=?", this::map, id).stream().findFirst();
  }

  private Optional<BudgetReservation> findByRunAndStatus(UUID runId, BudgetReservation.Status status) {
    return jdbc.query("select reservation_id,function_key,period_start,owner_user_id,calibration_run_id,"
        + "course_cohort_id,status,reserved_calls,reserved_tokens,reserved_cost_usd,held_at,lease_until "
        + "from llm.gateway_budget_reservations where calibration_run_id=? and status=? "
        + "order by held_at desc limit 1", this::map, runId, status.name())
        .stream().findFirst();
  }

  private void expireHold(UUID reservationId, Instant now) {
    Timestamp timestamp = Timestamp.from(now);
    jdbc.update("update llm.gateway_budget_reservations set status='EXPIRED', finalized_at=? "
        + "where reservation_id=? and status='HELD' and lease_until is not null and lease_until < ?",
        timestamp, reservationId, timestamp);
  }

  private BudgetReservation map(ResultSet rs, int row) throws SQLException {
    if (row < 0) {
      throw new SQLException("Índice de fila inválido");
    }
    return new BudgetReservation(rs.getObject(RESERVATION_ID_COLUMN, UUID.class),
        ModelFunction.valueOf(rs.getString(FUNCTION_COLUMN)), rs.getObject(PERIOD_COLUMN, LocalDate.class),
        rs.getObject(OWNER_COLUMN, UUID.class), rs.getObject(RUN_COLUMN, UUID.class),
        rs.getObject(COHORT_COLUMN, UUID.class), BudgetReservation.Status.valueOf(rs.getString(STATUS_COLUMN)),
        rs.getInt(RESERVED_CALLS_COLUMN), rs.getLong(RESERVED_TOKENS_COLUMN),
        rs.getDouble(RESERVED_COST_COLUMN), rs.getTimestamp(HELD_AT_COLUMN).toInstant(),
        Optional.ofNullable(rs.getTimestamp(LEASE_UNTIL_COLUMN)).map(Timestamp::toInstant).orElse(null));
  }

  private record Policy(long maxCalls, long maxTokens, double maxCostUsd) {
  }

  private record UsageTotals(long consumedCalls, long heldCalls, long consumedTokens, long heldTokens,
                             double consumedCost, double heldCost) {
    long calls() {
      return consumedCalls + heldCalls;
    }

    long tokens() {
      return consumedTokens + heldTokens;
    }

    double costUsd() {
      return consumedCost + heldCost;
    }
  }
}
