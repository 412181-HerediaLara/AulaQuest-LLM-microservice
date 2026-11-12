package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Reservation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reserva, identidad y fencing bajo el mismo bloqueo por cohorte de V91. */
final class EconomicOperations {
  /** Cota técnica del lease, no un límite de negocio. */
  private static final long MAX_LEASE_MILLIS = 300_000;
  /** Acceso transaccional JDBC. */
  private final JdbcTemplate jdbc;
  /** Primitivas PostgreSQL. */
  private final EconomicSql sql;
  /** Fuente vigente de asignaciones y corte histórico. */
  private final EconomicAccounts accounts;

  EconomicOperations(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicAccounts accountsParam) {
    this.jdbc = jdbcParam;
    this.sql = sqlParam;
    this.accounts = accountsParam;
  }

  Reservation reserve(LogicalOperation command, Duration lease) {
    if (command.terms().mode() != LogicalOperation.SettlementMode.FIXED) {
      throw new IllegalArgumentException("PROVIDER_COST requiere una solicitud económica agrupadora");
    }
    long millis = Objects.requireNonNull(lease, "lease").toMillis();
    if (millis < 1 || millis > MAX_LEASE_MILLIS) {
      throw new IllegalArgumentException("Lease fuera de cota técnica");
    }
    sql.lock(command.account().courseCohortId());
    var key = command.key();
    var existing = jdbc.query(StoredEconomicOperation.SELECT
        + " where o.caller = ? and o.operation = ? and o.idempotency_key = ? for update of o",
        StoredEconomicOperation::map, key.caller(), key.operation(), key.idempotencyKey());
    if (!existing.isEmpty()) {
      return replay(existing.getFirst(), command, millis);
    }
    accounts.requireCapacity(command);
    UUID id = UUID.randomUUID();
    UUID token = UUID.randomUUID();
    jdbc.update("insert into llm.gateway_economic_operations"
        + "(id, account_id, caller, operation, idempotency_key, fingerprint, function_key, tariff_version, amount_usd,"
        + " domain, attributed_user_id, request_id, traceparent, state, claim_token, generation, lease_expires_at)"
        + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'HELD', ?, 1, clock_timestamp() + (? * interval '1 millisecond'))",
        id, command.account().id(), key.caller(), key.operation(), key.idempotencyKey(), key.fingerprint(),
        command.function().name(), command.tariffVersion(), command.amountUsd(), command.attribution().domain().wire(),
        command.attribution().userId(), command.trace().requestId(), command.trace().traceparent(), token, millis);
    sql.event(id, "RESERVED", 1, "reserve");
    var stored = find(id);
    return new Reservation(id, stored.state(), stored.claim(), stored.expiresAt());
  }

  private Reservation replay(StoredEconomicOperation stored, LogicalOperation command, long millis) {
    if (!stored.sameCommand(command)) {
      throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
    }
    if (stored.state() == ReservationState.HELD && !stored.expiresAt().isAfter(sql.now())) {
      accounts.requireContinuation(command);
      UUID token = UUID.randomUUID();
      jdbc.update("update llm.gateway_economic_operations set claim_token = ?, generation = generation + 1,"
          + " lease_expires_at = clock_timestamp() + (? * interval '1 millisecond'), updated_at = clock_timestamp() where id = ?",
          token, millis, stored.id());
      var renewed = find(stored.id());
      sql.event(renewed.id(), "CLAIM_RENEWED", renewed.claim().generation(), "reserve");
      return new Reservation(renewed.id(), renewed.state(), renewed.claim(), renewed.expiresAt());
    }
    return new Reservation(stored.id(), stored.state(), null, stored.expiresAt());
  }

  StoredEconomicOperation find(UUID id) {
    return jdbc.query(StoredEconomicOperation.SELECT + " where o.id = ?", StoredEconomicOperation::map, id)
        .stream().findFirst().orElseThrow(() -> EconomicSql.failure(Reason.MISSING_CONFIGURATION));
  }

  StoredEconomicOperation lock(UUID id) {
    var initial = find(id);
    sql.lock(initial.command().account().courseCohortId());
    return jdbc.query(StoredEconomicOperation.SELECT + " where o.id = ? for update of o",
        StoredEconomicOperation::map, id).getFirst();
  }

  void requireDispatchCapacity(StoredEconomicOperation operation) {
    accounts.requireContinuation(operation.command());
    sql.requireFixedBacking(operation);
  }

  void requireClaim(StoredEconomicOperation operation, EconomicClaim claim) {
    if (!operation.claim().equals(claim)) {
      throw EconomicSql.failure(Reason.STALE_CLAIM);
    }
  }

  void requireLive(StoredEconomicOperation operation, EconomicClaim claim) {
    requireClaim(operation, claim);
    if (!operation.expiresAt().isAfter(sql.now())) {
      throw EconomicSql.failure(Reason.STALE_CLAIM);
    }
  }

  void close(StoredEconomicOperation operation, ReservationState state, String reference, UUID winner) {
    jdbc.update("update llm.gateway_economic_operations set state = ?, resolution_reference = ?, winning_attempt_id = ?,"
        + " updated_at = clock_timestamp() where id = ?", state.name(), reference, winner, operation.id());
    sql.event(operation.id(), state.name(), operation.claim().generation(), reference);
  }

  void release(EconomicClaim claim) {
    var stored = lock(claim.operationId());
    if (stored.command().terms().mode() != LogicalOperation.SettlementMode.FIXED) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    requireClaim(stored, claim);
    if (stored.state() == ReservationState.RELEASED && "before-dispatch".equals(stored.resolution())) {
      return;
    }
    requireLive(stored, claim);
    if (stored.state() != ReservationState.HELD) {
      throw EconomicSql.failure(Reason.UNCERTAIN_RESULT);
    }
    close(stored, ReservationState.RELEASED, "before-dispatch", null);
  }
}
