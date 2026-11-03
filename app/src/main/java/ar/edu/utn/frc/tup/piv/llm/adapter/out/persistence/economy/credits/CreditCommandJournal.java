package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort.Context;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Atomic source-aware journal and canonical projections. */
final class CreditCommandJournal {
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Private durable payload. */
  private final ObjectMapper mapper;
  /** Atomic command and projections. */
  private final TransactionTemplate transactions;

  CreditCommandJournal(JdbcTemplate jdbcParam, ObjectMapper mapperParam, PlatformTransactionManager manager) {
    jdbc = jdbcParam;
    mapper = mapperParam;
    transactions = new TransactionTemplate(manager);
    transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  UUID execute(Context context, String operation, Map<String, String> payload, Consumer<UUID> write) {
    var scope = context.checkpoint().scope();
    String fingerprint = ProviderCostQuotes.configurationFingerprint(Map.of("course", scope.courseCohortId().toString(),
        "evidence", context.checkpoint().evidenceReference(), "payload", ProviderCostQuotes.configurationFingerprint(payload)));
    return transactions.execute(status -> {
      jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Object.class,
          "credit-command:" + scope.organizationId() + ":" + context.actor() + ":" + context.key());
      var replay = jdbc.query("select id,fingerprint from llm.credit_commands where organization_id=? and operation=?"
          + " and caller_service='llm-service' and actor_user_id=? and idempotency_key=?",
          (rs, row) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("fingerprint")),
          scope.organizationId(), operation, context.actor(), context.key());
      if (!replay.isEmpty()) {
        if (!fingerprint.equals(replay.getFirst().getValue())) {
          throw new IdempotencyConflictException("Funding command identity conflict", null);
        }
        return replay.getFirst().getKey();
      }
      UUID id = UUID.randomUUID();
      jdbc.update("insert into llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,actor_user_id,"
          + "idempotency_key,fingerprint,request_id,traceparent,result) values (?,?,?,?,'llm-service',?,?,?,?,?,"
          + "jsonb_build_object('id',?::text,'payload',?::jsonb,'evidence',?::text))", id, scope.courseCohortId(),
          scope.organizationId(), operation, context.actor(), context.key(), fingerprint, context.checkpoint().requestId(),
          context.checkpoint().traceparent(), id, json(payload), context.checkpoint().evidenceReference());
      write.accept(id);
      return id;
    });
  }

  void lockManaged(Context context, long expectedVersion) {
    lockCohort(context, expectedVersion, true);
  }

  void lockCohort(Context context, long expectedVersion, boolean managed) {
    var scope = context.checkpoint().scope();
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?::text,0))", Object.class, scope.courseCohortId());
    var versions = jdbc.queryForList("select version from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and organization_id=?"
        + " and (not ? or (mode='MANAGED' and transition_reference is not null))",
        Long.class, scope.courseCohortId(), scope.organizationId(), managed);
    if (versions.isEmpty() || versions.getFirst() != expectedVersion) {
      throw new IllegalStateException("Cohort transition or version conflict");
    }
  }

  void post(UUID command, UUID course, UUID lot, String dimension, BigDecimal amount, UUID reference) {
    jdbc.update("insert into llm.credit_postings(command_id,course_cohort_id,lot_id,dimension,delta_usd,reference_type,reference_id)"
        + " values (?,?,?,?,?,'FUNDING_COMMAND',?)", command, course, lot, dimension, amount, reference);
  }

  private String json(Map<String, String> payload) {
    try {
      return mapper.writeValueAsString(payload);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("Unable to serialize funding audit", failure);
    }
  }
}
