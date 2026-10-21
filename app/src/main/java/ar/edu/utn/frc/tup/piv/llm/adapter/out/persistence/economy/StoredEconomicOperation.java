package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.Objects;

/** Snapshot bloqueado, sin divulgar capacidades.
 * @param id identidad
 * @param command intención original
 * @param state estado lógico
 * @param lease capacidad y vencimiento
 * @param completion resultado de cierre */
record StoredEconomicOperation(UUID id, LogicalOperation command, ReservationState state,
    Lease lease, Completion completion) {
  /** Columnas calificadas para evitar ambigüedad en el join. */
  static final String SELECT = "select o.*, a.kind, a.course_cohort_id, a.student_id"
      + " from llm.gateway_economic_operations o join llm.gateway_economic_accounts a on a.id = o.account_id";

  static StoredEconomicOperation map(ResultSet rs, int row) throws SQLException {
    var id = rs.getObject("id", UUID.class);
    var account = new EconomicAccount(EconomicAccount.Kind.valueOf(rs.getString("kind")),
        rs.getObject("course_cohort_id", UUID.class), rs.getObject("student_id", UUID.class));
    var key = new LogicalOperation.Key(rs.getString("caller"), rs.getString("operation"),
        rs.getObject("idempotency_key", UUID.class), rs.getString("fingerprint"));
    var trace = new LogicalOperation.Trace(rs.getString("request_id"), rs.getString("traceparent"));
    var attribution = new AiCallAttribution(AiCallDomain.parse(rs.getString("domain")),
        account.courseCohortId(), rs.getObject("attributed_user_id", UUID.class));
    var command = new LogicalOperation(key, account, new LogicalOperation.Terms(ModelFunction.valueOf(rs.getString("function_key")),
        rs.getString("tariff_version"), rs.getBigDecimal("amount_usd"),
        LogicalOperation.SettlementMode.valueOf(rs.getString("settlement_mode"))), trace, attribution);
    return new StoredEconomicOperation(id, command, ReservationState.valueOf(rs.getString("state")),
        new Lease(new EconomicClaim(id, rs.getObject("claim_token", UUID.class), rs.getLong("generation")),
            rs.getTimestamp("lease_expires_at").toInstant()),
        new Completion(rs.getObject("winning_attempt_id", UUID.class), rs.getString("resolution_reference")));
  }

  /** Capacidad interna de una generación.
   * @param claim token y generación
   * @param expiresAt vencimiento */
  record Lease(EconomicClaim claim, Instant expiresAt) { }

  /** Cierre persistido.
   * @param winner intento válido, si existe
   * @param resolution referencia de liquidación */
  record Completion(UUID winner, String resolution) { }

  EconomicClaim claim() {
    return lease.claim();
  }

  Instant expiresAt() {
    return lease.expiresAt();
  }

  UUID winner() {
    return completion.winner();
  }

  String resolution() {
    return completion.resolution();
  }

  boolean sameCommand(LogicalOperation other) {
    return command.key().equals(other.key()) && command.account().equals(other.account())
        && command.function() == other.function() && command.terms().mode() == other.terms().mode()
        && Objects.equals(command.tariffVersion(), other.tariffVersion())
        && (command.amountUsd() == null ? other.amountUsd() == null
            : other.amountUsd() != null && command.amountUsd().compareTo(other.amountUsd()) == 0)
        && command.attribution().equals(other.attribution());
  }

  /** @return descripción sin token del claim */
  @Override
  public String toString() {
    return "StoredEconomicOperation[redacted]";
  }
}
