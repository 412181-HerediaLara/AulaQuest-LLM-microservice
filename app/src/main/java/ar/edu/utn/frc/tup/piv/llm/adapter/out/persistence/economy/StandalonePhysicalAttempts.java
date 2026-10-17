package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure.Reason;
import java.time.Duration;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Observación física sin reserva de saldo ni autoridad presupuestaria nueva. */
final class StandalonePhysicalAttempts {
  /** Cota técnica para detectar evidencia faltante. */
  private static final Duration MAX_PENDING = Duration.ofMinutes(5);
  /** Lote máximo interno. */
  private static final int MAX_BATCH = 500;
  /** Persistencia propia. */
  private final JdbcTemplate jdbc;
  /** Bloqueo y reloj. */
  private final EconomicSql sql;
  /** Escritura canónica compartida con el ledger. */
  private final EconomicAttempts attempts;

  StandalonePhysicalAttempts(JdbcTemplate jdbcParam, EconomicSql sqlParam, EconomicAttempts attemptsParam) {
    this.jdbc = jdbcParam;
    this.sql = sqlParam;
    this.attempts = attemptsParam;
  }

  boolean prepare(PhysicalAttemptPort.Request request) {
    var operation = request.operation();
    sql.lockPhysical(operation.id());
    Integer logical = jdbc.queryForObject("select count(*) from llm.gateway_economic_operations where id = ?",
        Integer.class, operation.id());
    if (logical != null && logical > 0) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    var existing = attempts.find(request.attempt().id());
    if (existing.isPresent()) {
      if (existing.get().operationId() != null || !existing.get().sameRequest(request)) {
        throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
      }
      return false;
    }
    var now = sql.now();
    if (!request.deadline().isAfter(now) || request.deadline().isAfter(now.plus(MAX_PENDING))) {
      throw EconomicSql.failure(Reason.INVALID_EVIDENCE);
    }
    var prior = jdbc.query("select * from llm.ai_call_log where gateway_operation_id = ? order by attempt_sequence limit 1",
        StoredPhysicalAttempt::map, operation.id());
    if (!prior.isEmpty() && !prior.getFirst().request().operation().equals(operation)) {
      throw EconomicSql.failure(Reason.IDEMPOTENCY_CONFLICT);
    }
    Integer inFlight = jdbc.queryForObject("select count(*) from llm.ai_call_log"
        + " where gateway_operation_id = ? and attempt_state in ('AUTHORIZED','UNKNOWN')", Integer.class, operation.id());
    if (inFlight != null && inFlight > 0) {
      throw EconomicSql.failure(Reason.ATTEMPT_IN_FLIGHT);
    }
    attempts.insert(request, null);
    sql.physicalEvent(request.attempt().id(), "PHYSICAL_PREPARED");
    return true;
  }

  int recover(int limit) {
    if (limit < 1 || limit > MAX_BATCH) {
      throw new IllegalArgumentException("Lote físico fuera de cota");
    }
    var ids = jdbc.query("with pending as (select id from llm.ai_call_log"
        + " where economic_operation_id is null and attempt_state = 'AUTHORIZED' and dispatch_deadline <= clock_timestamp()"
        + " order by dispatch_deadline, id limit ? for update skip locked)"
        + " update llm.ai_call_log l set attempt_state = 'UNKNOWN', observed_at = clock_timestamp()"
        + " from pending p where l.id = p.id returning l.id", (rs, row) -> rs.getObject("id", UUID.class), limit);
    for (UUID id : ids) {
      sql.physicalEvent(id, "PHYSICAL_UNCERTAIN");
    }
    return ids.size();
  }
}
