package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Pending;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Recuperación conservadora. Un lease vencido no prueba ausencia de gasto. */
final class EconomicRecovery {
  /** Lote máximo interno. */
  private static final int MAX_BATCH = 500;
  /** Longitud de la referencia de evidencia. */
  private static final int MAX_REFERENCE = 128;
  /** Acceso transaccional. */
  private final JdbcTemplate jdbc;
  /** Reloj y auditoría. */
  private final EconomicSql sql;
  /** Lock y transiciones de operación. */
  private final EconomicOperations operations;

  EconomicRecovery(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicOperations operationsParam) {
    this.jdbc = jdbcParam;
    this.sql = sqlParam;
    this.operations = operationsParam;
  }

  int recover(int limit) {
    checkLimit(limit);
    var ids = jdbc.query("select o.id from llm.gateway_economic_operations o"
        + " join llm.gateway_economic_accounts a on a.id = o.account_id"
        + " where o.lease_expires_at <= clock_timestamp() and (o.state = 'HELD' or (o.state = 'EXPOSED'"
        + " and exists (select 1 from llm.ai_call_log l where l.economic_operation_id = o.id and l.attempt_state = 'AUTHORIZED')))"
        + " order by a.course_cohort_id, o.id limit ?", (rs, row) -> rs.getObject("id", UUID.class), limit);
    for (UUID id : ids) {
      recoverOne(operations.lock(id));
    }
    return ids.size();
  }

  private void recoverOne(StoredEconomicOperation operation) {
    if (operation.expiresAt().isAfter(sql.now())) {
      return;
    }
    if (operation.state() == ReservationState.HELD) {
      operations.close(operation, ReservationState.RELEASED, "expired-before-dispatch", null);
    } else if (operation.state() == ReservationState.EXPOSED) {
      int updated = jdbc.update("update llm.ai_call_log set attempt_state = 'UNKNOWN', observed_at = clock_timestamp()"
          + " where economic_operation_id = ? and attempt_state = 'AUTHORIZED'", operation.id());
      if (updated > 0) {
        sql.event(operation.id(), "RECOVERY_UNCERTAIN", operation.claim().generation(), "lease-expired");
      }
    }
  }

  List<Pending> pending(int limit) {
    checkLimit(limit);
    return jdbc.query("select id, state, generation, lease_expires_at from llm.gateway_economic_operations"
        + " where state in ('HELD','EXPOSED') order by lease_expires_at, id limit ?",
        (rs, row) -> new Pending(rs.getObject("id", UUID.class), ReservationState.valueOf(rs.getString("state")),
            rs.getLong("generation"), rs.getTimestamp("lease_expires_at").toInstant()), limit);
  }

  void reconcile(UUID id, long generation, ReservationState resolution, String reference) {
    if ((resolution != ReservationState.CONFIRMED && resolution != ReservationState.RELEASED)
        || reference == null || reference.isBlank() || reference.length() > MAX_REFERENCE
        || reference.chars().anyMatch(Character::isISOControl)) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    var operation = operations.lock(id);
    if (operation.command().terms().mode() != LogicalOperation.SettlementMode.FIXED) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    if (operation.claim().generation() != generation) {
      throw EconomicSql.failure(Reason.STALE_CLAIM);
    }
    if (operation.state() == resolution && reference.equals(operation.resolution())) {
      return;
    }
    if (operation.state() != ReservationState.EXPOSED || operation.expiresAt().isAfter(sql.now())) {
      throw EconomicSql.failure(Reason.UNCERTAIN_RESULT);
    }
    operations.close(operation, resolution, reference, null);
  }

  private static void checkLimit(int limit) {
    if (limit < 1 || limit > MAX_BATCH) {
      throw new IllegalArgumentException("Lote de recuperación fuera de cota");
    }
  }
}
