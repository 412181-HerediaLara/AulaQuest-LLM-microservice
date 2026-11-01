package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Joins an existing financial transaction; a no-op does not create a command. */
final class CreditRecording {
  /** Own database and existing transaction. */
  private final JdbcTemplate jdbc;
  /** Cohort already locked by the caller. */
  private final UUID course;
  /** Canonical mutation or consolidated attribution opening. */
  private final String operation;
  /** Existing causal request, or null for internal opening. */
  private final String request;
  /** Original causal trace, or null for internal opening. */
  private final String trace;
  /** Authenticated human, absent for an actual technical operation. */
  private final CallerIdentity actor;
  /** Lazily persisted immutable command. */
  private UUID command;

  CreditRecording(JdbcTemplate jdbcParam, UUID courseParam, UUID existingCommand) {
    this(jdbcParam, courseParam, "joined", null, null);
    command = existingCommand;
  }

  CreditRecording(JdbcTemplate jdbcParam, UUID courseParam, String operationParam, String requestParam, String traceParam) {
    this(jdbcParam, courseParam, operationParam, requestParam, traceParam, null);
  }

  CreditRecording(JdbcTemplate jdbcParam, UUID courseParam, String operationParam, String requestParam, String traceParam,
      CallerIdentity actorParam) {
    jdbc = jdbcParam;
    course = courseParam;
    operation = operationParam;
    request = requestParam;
    trace = traceParam;
    actor = actorParam;
  }

  UUID post(UUID lot, String dimension, BigDecimal delta, String referenceType, UUID reference, UUID related) {
    if (delta.signum() == 0) {
      return null;
    }
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Credit posting requires the canonical financial transaction");
    }
    if (command == null) {
      command = UUID.randomUUID();
      String traceparent = trace == null ? "00-" + command.toString().replace("-", "") + "-0000000000000001-01" : trace;
      jdbc.update("insert into llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,actor_user_id,"
          + "idempotency_key,fingerprint,request_id,traceparent,result)"
          + " select ?,course_cohort_id,organization_id,?,?,?,?,?,?,?,'{\"actor_kind\":\"LEDGER\"}'::jsonb"
          + " from llm.credit_economy_cohorts where course_cohort_id=?", command, operation,
          actor == null ? "llm-service" : actor.serviceId(), actor == null ? null : actor.delegatedUserId(), command, command.toString(),
          request == null ? command.toString() : request, traceparent, course);
    }
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.credit_postings"
        + "(id,command_id,course_cohort_id,lot_id,dimension,delta_usd,reference_type,reference_id,related_posting_id)"
        + " values (?,?,?,?,?,?,?,?,?)", id, command, course, lot, dimension, delta, referenceType, reference, related);
    return id;
  }
}
