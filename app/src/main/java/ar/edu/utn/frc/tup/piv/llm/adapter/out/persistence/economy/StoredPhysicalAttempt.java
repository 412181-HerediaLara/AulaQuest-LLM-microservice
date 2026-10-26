package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Attempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.CredentialAttribution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Snapshot de un intento físico, con ledger lógico opcional.
 * @param operationId reserva lógica, nula para observación independiente
 * @param request identidad y precio originales
 * @param state estado de observación
 * @param evidence última evidencia durable */
record StoredPhysicalAttempt(UUID operationId, PhysicalAttemptPort.Request request, String state, PhysicalEvidence evidence) {
  static StoredPhysicalAttempt map(ResultSet rs, int row) throws SQLException {
    PriceSnapshot price = rs.getBigDecimal("price_input_per_1k") == null ? null
        : new PriceSnapshot(rs.getBigDecimal("price_input_per_1k"), rs.getBigDecimal("price_output_per_1k"),
            rs.getString("price_source"), rs.getTimestamp("price_effective_from").toInstant());
    var credentialId = rs.getObject("credential_id", UUID.class);
    var credential = credentialId == null ? null : new CredentialAttribution(credentialId, rs.getString("credential_scope"));
    var target = new Target(rs.getString("provider"), rs.getString("model"), rs.getObject("deployment_id", UUID.class), credential);
    var attempt = new Attempt(rs.getObject("id", UUID.class), rs.getInt("attempt_sequence"), target, price,
        rs.getObject("course_ai_enabled", Boolean.class));
    var attribution = new AiCallAttribution(AiCallDomain.parse(rs.getString("domain")),
        rs.getObject("course_cohort_id", UUID.class), rs.getObject("user_id", UUID.class));
    var operation = new PhysicalAttemptPort.Operation(rs.getObject("gateway_operation_id", UUID.class),
        ModelFunction.valueOf(rs.getString("function_key")), attribution,
        new LogicalOperation.Trace(rs.getString("request_id"), rs.getString("traceparent")));
    var request = new PhysicalAttemptPort.Request(operation, attempt, rs.getTimestamp("dispatch_deadline").toInstant());
    var usage = new TokenUsage(rs.getObject("input_tokens", Integer.class), rs.getObject("output_tokens", Integer.class),
        TokenUsage.Quality.valueOf(rs.getString("usage_quality")));
    var evidence = new PhysicalEvidence(PhysicalEvidence.Outcome.valueOf(rs.getString("outcome")), usage, rs.getLong("latency_ms"));
    return new StoredPhysicalAttempt(rs.getObject("economic_operation_id", UUID.class), request,
        rs.getString("attempt_state"), evidence);
  }

  Attempt attempt() {
    return request.attempt();
  }

  boolean sameAttempt(Attempt other) {
    // El modo IA es metadata del primer despacho, no identidad del intento.
    // Un replay conserva el snapshot persistido aunque Courses cambie después.
    return attempt().id().equals(other.id()) && attempt().ordinal() == other.ordinal() && attempt().target().equals(other.target())
        && samePrice(attempt().price(), other.price());
  }

  boolean sameRequest(PhysicalAttemptPort.Request other) {
    return request.operation().equals(other.operation()) && sameAttempt(other.attempt())
        && request.deadline().equals(other.deadline().truncatedTo(ChronoUnit.MICROS));
  }

  boolean hasPrice(PriceSnapshot price) {
    return samePrice(attempt().price(), price);
  }

  private static boolean samePrice(PriceSnapshot first, PriceSnapshot second) {
    if (first == null || second == null) {
      return first == null && second == null;
    }
    return first.inputPerThousandUsd().compareTo(second.inputPerThousandUsd()) == 0
        && first.outputPerThousandUsd().compareTo(second.outputPerThousandUsd()) == 0
        && first.source().equals(second.source())
        && first.effectiveFrom().equals(second.effectiveFrom().truncatedTo(ChronoUnit.MICROS));
  }

}
