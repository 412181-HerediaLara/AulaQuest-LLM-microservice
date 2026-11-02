package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort.Order;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Transport identity within the order transaction. */
final class CreditMarketCommands {
  /** Same financial database and transaction. */
  private final JdbcTemplate jdbc;

  CreditMarketCommands(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  void lock(Order order, String action) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Object.class,
        "market-command:" + order.scope().organizationId() + ":" + order.actor().serviceId() + ":" + action + ":" + order.key());
  }

  boolean register(Order order, String action, UUID financialOrder) {
    String operation = "market.order." + action.toLowerCase(java.util.Locale.ROOT);
    String fingerprint = ProviderCostQuotes.configurationFingerprint(Map.of(
        "course", order.scope().courseCohortId().toString(), "cap", order.cap().toString(), "order", order.reference(),
        "student", order.student().toString(), "amount", order.amountUsd().toPlainString(),
        "acquisition", order.acquisition(), "evidence", order.evidence()));
    var previous = jdbc.query("select id,fingerprint from llm.credit_commands where organization_id=? and caller_service=?"
        + " and actor_user_id is null and operation=? and idempotency_key=?",
        (rs, row) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("fingerprint")), order.scope().organizationId(),
        order.actor().serviceId(), operation, order.key());
    UUID id;
    if (previous.isEmpty()) {
      id = UUID.randomUUID();
      jdbc.update("insert into llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,idempotency_key,"
          + "fingerprint,request_id,traceparent,result) values (?,?,?,?,?,?,?,?,?,jsonb_build_object('order',?::text))",
          id, order.scope().courseCohortId(), order.scope().organizationId(), operation, order.actor().serviceId(), order.key(),
          fingerprint, order.actor().requestId(), order.actor().traceparent(), financialOrder);
    } else {
      if (!fingerprint.equals(previous.getFirst().getValue())) {
        throw new IdempotencyConflictException("Transport identity cannot change financial terms", null);
      }
      id = previous.getFirst().getKey();
    }
    jdbc.queryForObject("select set_config('llm.credit_market_command',?,true)", String.class, id.toString());
    return !previous.isEmpty();
  }
}
