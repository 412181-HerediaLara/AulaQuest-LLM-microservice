package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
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
  /** Caller of every human route: the command is LLM's own. */
  static final String OWN_SERVICE = "llm-service";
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
    return execute(context, OWN_SERVICE, operation, payload, write);
  }

  // Same journal for a command a technical caller relays for a verified
  // human. Human routes keep (actor, key) as identity and their lock key, so
  // mixed versions in a rolling deploy still serialize. A technical caller's
  // identity is (caller, key): its key with another human is a conflict, so
  // a retry naming someone else can never apply the command twice.
  UUID execute(Context context, String caller, String operation, Map<String, String> payload, Consumer<UUID> write) {
    var scope = context.checkpoint().scope();
    String fingerprint = ProviderCostQuotes.configurationFingerprint(Map.of("course", scope.courseCohortId().toString(),
        "evidence", context.checkpoint().evidenceReference(), "payload", ProviderCostQuotes.configurationFingerprint(payload)));
    boolean own = OWN_SERVICE.equals(caller);
    String lock = "credit-command:" + scope.organizationId() + ":" + (own ? context.actor() : caller) + ":" + context.key();
    return transactions.execute(status -> {
      jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Object.class, lock);
      var replay = jdbc.query("select id,fingerprint,actor_user_id from llm.credit_commands where organization_id=?"
          + " and operation=? and caller_service=? and idempotency_key=? and (not ? or actor_user_id=?)",
          (rs, row) -> new Replay(rs.getObject("id", UUID.class), rs.getString("fingerprint"),
              rs.getObject("actor_user_id", UUID.class)),
          scope.organizationId(), operation, caller, context.key(), own, context.actor());
      if (!replay.isEmpty()) {
        var previous = replay.getFirst();
        if (!fingerprint.equals(previous.fingerprint()) || !context.actor().equals(previous.actor())) {
          throw new IdempotencyConflictException("Funding command identity conflict", null);
        }
        return previous.id();
      }
      UUID id = UUID.randomUUID();
      jdbc.update("insert into llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,actor_user_id,"
          + "idempotency_key,fingerprint,request_id,traceparent,result) values (?,?,?,?,?,?,?,?,?,?,"
          + "jsonb_build_object('id',?::text,'payload',?::jsonb,'evidence',?::text))", id, scope.courseCohortId(),
          scope.organizationId(), operation, caller, context.actor(), context.key(), fingerprint, context.checkpoint().requestId(),
          context.checkpoint().traceparent(), id, json(payload), context.checkpoint().evidenceReference());
      ResourceChangedSignals.credits(jdbc, scope.courseCohortId());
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

  /** @param id recorded command
   * @param fingerprint recorded terms
   * @param actor recorded human */
  private record Replay(UUID id, String fingerprint, UUID actor) { }
}
