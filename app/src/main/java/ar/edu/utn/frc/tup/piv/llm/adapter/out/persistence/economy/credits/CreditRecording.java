package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.math.BigDecimal;
import java.util.UUID;
import org.slf4j.MDC;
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

  /** Passes causal context to tracking triggers within the writer transaction.
   * @param jdbc joined database
   * @param actor authenticated initiator */
  static void bindTracking(JdbcTemplate jdbc, CallerIdentity actor) {
    if (actor != null) {
      jdbc.queryForObject("select set_config('llm.credit_request',?,true),"
          + "set_config('llm.credit_trace',?,true),set_config('llm.credit_actor',?,true)",
          (rs, row) -> rs.getString(1), actor.requestId(), actor.traceparent(),
          actor.delegatedUserId() == null ? "" : actor.delegatedUserId().toString());
    }
  }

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
      var correlation = Correlation.of(request, trace, command);
      jdbc.update("insert into llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,actor_user_id,"
          + "idempotency_key,fingerprint,request_id,traceparent,result)"
          + " select ?,course_cohort_id,organization_id,?,?,?,?,?,?,?,jsonb_build_object('actor_kind','LEDGER','trace_origin',?::text)"
          + " from llm.credit_economy_cohorts where course_cohort_id=?", command, operation,
          actor == null ? "llm-service" : actor.serviceId(), actor == null ? null : actor.delegatedUserId(), command, command.toString(),
          correlation.requestId(), correlation.traceparent(), correlation.origin(), course);
    }
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.credit_postings"
        + "(id,command_id,course_cohort_id,lot_id,dimension,delta_usd,reference_type,reference_id,related_posting_id)"
        + " values (?,?,?,?,?,?,?,?,?)", id, command, course, lot, dimension, delta, referenceType, reference, related);
    ResourceChangedSignals.credits(jdbc, course);
    return id;
  }

  /** @param requestId persisted request id
   * @param traceparent persisted W3C trace
   * @param origin CALLER, THREAD or INTERNAL */
  private record Correlation(String requestId, String traceparent, String origin) {
    /** Caller trace, else the thread's request, else a flagged root.
     * @param request explicit causal request, or null
     * @param trace explicit causal trace, or null
     * @param command command identity, the last-resort request id
     * @return the correlation to persist */
    static Correlation of(String request, String trace, UUID command) {
      if (trace != null) {
        return new Correlation(request == null ? command.toString() : request, trace, "CALLER");
      }
      String threadTrace = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
      if (!TraceContext.isValidTraceparent(threadTrace)) {
        return new Correlation(request == null ? command.toString() : request, TraceContext.newRoot(), "INTERNAL");
      }
      String threadRequest = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
      String requestId = request != null ? request
          : TraceContext.isValidRequestId(threadRequest) ? threadRequest : command.toString();
      return new Correlation(requestId, TraceContext.childOf(threadTrace), "THREAD");
    }
  }
}
