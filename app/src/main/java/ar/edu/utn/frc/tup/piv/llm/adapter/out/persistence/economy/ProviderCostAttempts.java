package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Claim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Operaciones hijas del mismo ledger; cada una conserva su identidad física. */
final class ProviderCostAttempts {
  /** SQL propio del ledger. */
  private final JdbcTemplate jdbc;
  /** Locks y eventos existentes. */
  private final EconomicSql sql;
  /** Sobres compartidos entre ramas. */
  private final ProviderCostRequests requests;
  /** Único escritor físico. */
  private final EconomicAttempts attempts;
  /** Liquidaciones, nunca cargos fijos. */
  private final ProviderCostSettlement settlement;

  ProviderCostAttempts(JdbcTemplate jdbcParam, EconomicSql sqlParam, ProviderCostRequests requestsParam,
      EconomicAttempts attemptsParam, ProviderCostSettlement settlementParam) {
    jdbc = jdbcParam;
    sql = sqlParam;
    requests = requestsParam;
    attempts = attemptsParam;
    settlement = settlementParam;
  }

  boolean authorize(Claim claim, PhysicalAttemptPort.Request command, BigDecimal maximumUsd) {
    BigDecimal maximum = EconomicMoney.nonNegative(maximumUsd);
    var request = requests.lock(claim, false);
    var previous = attempts.find(command.attempt().id());
    if (previous.isPresent()) {
      var amount = jdbc.query("select reserved_usd from llm.gateway_economic_attempt_balances"
          + " where attempt_id = ? and request_id = ?", (rs, row) -> rs.getBigDecimal("reserved_usd"),
          command.attempt().id(), request.id());
      if (amount.isEmpty() || amount.getFirst().compareTo(maximum) != 0 || !previous.get().sameRequest(command)
          || !command.operation().id().equals(previous.get().operationId())) {
        throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
      }
      return false;
    }
    requests.lock(claim, true);
    validate(request, command);
    ensureOperation(request, command);
    Integer active = jdbc.queryForObject("select count(*) from llm.ai_call_log"
        + " where gateway_operation_id = ? and attempt_state = 'AUTHORIZED'", Integer.class, command.operation().id());
    if (active != null && active > 0) {
      throw EconomicSql.failure(Reason.ATTEMPT_IN_FLIGHT);
    }
    requests.transfer(request, maximum);
    attempts.insert(command, command.operation().id());
    jdbc.update("insert into llm.gateway_economic_attempt_balances(attempt_id, request_id, reserved_usd, held_usd)"
        + " values (?, ?, ?, ?)", command.attempt().id(), request.id(), maximum, maximum);
    jdbc.update("update llm.gateway_economic_operations set state = 'EXPOSED', updated_at = clock_timestamp() where id = ?",
        command.operation().id());
    sql.event(command.operation().id(), "DISPATCH_AUTHORIZED", 1, command.attempt().id().toString());
    return true;
  }

  private void validate(ProviderCostRequests.Stored request, PhysicalAttemptPort.Request command) {
    var price = command.attempt().price();
    if (!Objects.equals(command.operation().attribution().courseCohortId(), request.account().courseCohortId())
        || price == null || price.effectiveFrom().isAfter(sql.now())
        || !command.deadline().isAfter(sql.now()) || command.deadline().isAfter(request.deadline())) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
  }

  private void ensureOperation(ProviderCostRequests.Stored request, PhysicalAttemptPort.Request command) {
    UUID id = command.operation().id();
    var stored = jdbc.query(StoredEconomicOperation.SELECT + " where o.id = ?", StoredEconomicOperation::map, id);
    if (!stored.isEmpty()) {
      String owner = jdbc.queryForObject("select billing_request_id::text from llm.gateway_economic_operations where id = ?",
          String.class, id);
      var operation = stored.getFirst();
      if (!request.id().toString().equals(owner) || operation.command().function() != command.operation().function()
          || !operation.command().attribution().equals(command.operation().attribution())
          || !operation.command().trace().equals(command.operation().trace())) {
        throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
      }
      if (!"HELD".equals(operation.state().name()) && !"EXPOSED".equals(operation.state().name())) {
        throw EconomicSql.failure(Reason.OPERATION_CLOSED);
      }
      return;
    }
    var physical = command.operation();
    jdbc.update("""
        insert into llm.gateway_economic_operations
          (id, account_id, caller, operation, idempotency_key, fingerprint, function_key, domain, attributed_user_id,
           request_id, traceparent, state, claim_token, generation, lease_expires_at, settlement_mode, billing_request_id)
        values (?, ?, 'provider-cost', 'physical-chain', ?, ?, ?, ?, ?, ?, ?, 'HELD', ?, 1, ?, 'PROVIDER_COST', ?)
        """, id, request.account().id(), id, request.fingerprint(), physical.function().name(),
        physical.attribution().domain().wire(), physical.attribution().userId(), physical.trace().requestId(),
        physical.trace().traceparent(), request.token(), Timestamp.from(request.deadline()), request.id());
    sql.event(id, "RESERVED", 1, request.id().toString());
  }

  void finish(Claim claim) {
    requests.finish(claim);
    var ids = jdbc.query("select id from llm.gateway_economic_operations where billing_request_id = ?"
        + " and state = 'EXPOSED' order by id", (rs, row) -> rs.getObject("id", UUID.class), claim.requestId());
    for (UUID id : ids) {
      settlement.closeIfSettled(id);
    }
  }

  int recover(int limit) {
    var expired = requests.expired(limit);
    for (var request : expired) {
      recoverOne(request);
    }
    return expired.size();
  }

  private void recoverOne(ProviderCostRequests.Stored request) {
    finish(new Claim(request.id(), request.token()));
  }
}
