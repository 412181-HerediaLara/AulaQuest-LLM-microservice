package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestRejectedException.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialRevision;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Pending requests do not create financial capacity. */
@Component
public final class JdbcFundingRequests implements FundingRequestPort {
  /** Exactly one pending request must transition. */
  private static final int ONE_ROW = 1;
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Configuration revision; never resolves a provider secret. */
  private final ProviderCredentialPort credentials;
  /** Durable command inputs, private to the financial journal. */
  private final ObjectMapper mapper;
  /** Shared pending and approved quota calculation. */
  private final CreditFundingPolicies fundingPolicies;
  /** Journal and pending quota commit together. */
  private final TransactionTemplate transactions;

  /** @param jdbcParam own database
   * @param manager own transaction manager
   * @param credentialsParam credential metadata
   * @param mapperParam durable serialization */
  public JdbcFundingRequests(JdbcTemplate jdbcParam, PlatformTransactionManager manager,
      ProviderCredentialPort credentialsParam, ObjectMapper mapperParam) {
    jdbc = jdbcParam;
    credentials = credentialsParam;
    mapper = mapperParam;
    fundingPolicies = new CreditFundingPolicies(jdbc);
    transactions = new TransactionTemplate(manager);
    transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Override
  public UUID configureLimit(LimitChange change) {
    var context = change.context();
    return command(context, "funding.limit", Map.of("kind", change.kind(), "subject", change.subjectId().toString(),
        "amount", change.amountUsd().toPlainString(), "version", Long.toString(change.expectedVersion())), () -> {
          var scope = context.checkpoint().scope();
          if ("COHORT".equals(change.kind()) && !scope.courseCohortId().equals(change.subjectId())) {
            throw new IllegalStateException("Funding policy context mismatch");
          }
          jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Object.class,
              "credit-policy:" + scope.organizationId() + ":" + change.kind() + ":" + change.subjectId());
          var policies = jdbc.query("select id,version from llm.credit_funding_policies"
              + " where organization_id=? and kind=? and subject_id=? for update",
              (rs, row) -> Map.entry(rs.getObject("id", UUID.class), rs.getLong("version")),
              scope.organizationId(), change.kind(), change.subjectId());
          lockCohort(context, false);
          if (policies.isEmpty()) {
            if (change.expectedVersion() != 0) {
              throw new IllegalStateException("Funding policy version mismatch");
            }
            UUID id = UUID.randomUUID();
            jdbc.update("insert into llm.credit_funding_policies"
                + "(id,organization_id,kind,subject_id,limit_usd,evidence_reference,created_by) values (?,?,?,?,?,?,?)",
                id, scope.organizationId(), change.kind(), change.subjectId(), change.amountUsd(),
                context.checkpoint().evidenceReference(), context.actor());
            return id;
          }
          var policy = policies.getFirst();
          if (policy.getValue() != change.expectedVersion()
              || fundingPolicies.used(policy.getKey(), change.kind(), change.subjectId()).compareTo(change.amountUsd()) > 0) {
            throw new IllegalStateException("Funding policy version or utilization conflict");
          }
          jdbc.update("update llm.credit_funding_policies set limit_usd=?,evidence_reference=?,version=version+1 where id=?",
              change.amountUsd(), context.checkpoint().evidenceReference(), policy.getKey());
          return policy.getKey();
        });
  }

  @Override
  public UUID requestOwned(Context context, UUID credential, BigDecimal amountUsd) {
    var original = jdbc.query("select result->'payload'->>'revision' revision,result->'payload'->>'group' economic_group"
        + " from llm.credit_commands where organization_id=? and actor_user_id=? and idempotency_key=?"
        + " and caller_service='llm-service' and operation='funding.request'",
        (rs, row) -> Map.entry(rs.getString("revision"), rs.getString("economic_group")),
        context.checkpoint().scope().organizationId(), context.actor(), context.key());
    if (!original.isEmpty()) {
      var previous = original.getFirst();
      UUID group = "null".equals(previous.getValue()) ? null : UUID.fromString(previous.getValue());
      return request(new Request(context, credential, previous.getKey(), group, amountUsd));
    }
    var metadata = credentials.get(credential).orElseThrow(() -> new FundingRequestRejectedException(Reason.CREDENTIAL_UNAVAILABLE));
    UUID group = jdbc.queryForObject("select p.subject_id from llm.provider_credentials c"
        + " left join llm.credit_funding_policies p on p.id=c.credit_backing_policy_id where c.id=?",
        UUID.class, credential);
    return request(new Request(context, credential, CredentialRevision.of(metadata), group, amountUsd));
  }

  @Override
  public UUID request(Request request) {
    var context = request.context();
    return command(context, "funding.request", Map.of("credential", request.credentialId().toString(),
        "revision", request.credentialRevision(), "group", String.valueOf(request.backingGroup()),
        "amount", request.amountUsd().toPlainString()), () -> {
          var scope = context.checkpoint().scope();
          var owned = jdbc.queryForList("select c.id from llm.provider_credentials c"
              + " left join llm.credit_funding_policies p on p.id=c.credit_backing_policy_id"
              + " where c.id=? and c.owner_user_id=? and c.scope='USER' and c.state='ACTIVE'"
              + " and not exists(select 1 from llm.credential_economic_availability a where a.credential_id=c.id"
              + " and a.configuration_revision=? and a.state='SUSPENDED'"
              + " and (a.suspended_until is null or a.suspended_until>clock_timestamp()))"
              + " and ((c.credit_backing_policy_id is null and ?::uuid is null)"
              + " or (p.kind='BACKING_GROUP' and p.subject_id=? and p.organization_id=?)) for share of c",
              UUID.class, request.credentialId(), context.actor(), request.credentialRevision(),
              request.backingGroup(), request.backingGroup(), scope.organizationId());
          if (owned.isEmpty() || !credentials.get(request.credentialId())
              .map(CredentialRevision::of).filter(request.credentialRevision()::equals).isPresent()) {
            throw new FundingRequestRejectedException(Reason.CREDENTIAL_UNAVAILABLE);
          }
          var policies = jdbc.query("select id,kind,subject_id,limit_usd from llm.credit_funding_policies"
              + " where organization_id=? and ((kind='COHORT' and subject_id=?) or (kind='BACKING_GROUP' and subject_id=?))"
              + " order by id for update", (rs, row) -> new Policy(rs.getObject("id", UUID.class), rs.getString("kind"),
                  rs.getObject("subject_id", UUID.class), rs.getBigDecimal("limit_usd")),
              scope.organizationId(), scope.courseCohortId(), request.backingGroup());
          lockCohort(context, true);
          if (policies.size() != (request.backingGroup() == null ? 1 : 2)) {
            throw new FundingRequestRejectedException(Reason.LIMITS_REQUIRED);
          }
          for (var policy : policies) {
            if (fundingPolicies.used(policy.id(), policy.kind(), policy.subject()).add(request.amountUsd()).compareTo(policy.limit()) > 0) {
              throw new FundingRequestRejectedException(Reason.LIMIT_EXHAUSTED);
            }
          }
          UUID groupPolicy = policies.stream().filter(p -> "BACKING_GROUP".equals(p.kind())).map(Policy::id).findFirst().orElse(null);
          UUID id = UUID.randomUUID();
          jdbc.update("insert into llm.credit_funding_sources(id,course_cohort_id,organization_id,kind,responsible_user_id,"
              + "credential_id,credential_revision,backing_policy_id,requested_usd,approval,backing,evidence_reference)"
              + " values (?,?,?,'TEACHER',?,?,?,?,?,'PENDING','REVIEW_REQUIRED',?)", id, scope.courseCohortId(), scope.organizationId(),
              context.actor(), request.credentialId(), request.credentialRevision(), groupPolicy, request.amountUsd(),
              context.checkpoint().evidenceReference());
          ResourceChangedSignals.credits(jdbc, scope.courseCohortId());
          return id;
        });
  }

  @Override
  public UUID cancel(Cancellation cancellation) {
    var context = cancellation.context();
    return command(context, "funding.cancel", Map.of("source", cancellation.sourceId().toString()), () -> {
      lockCohort(context, false);
      var scope = context.checkpoint().scope();
      if (jdbc.update("update llm.credit_funding_sources set approval='CANCELLED',version=version+1"
          + " where id=? and organization_id=? and course_cohort_id=? and responsible_user_id=? and approval='PENDING'",
          cancellation.sourceId(), scope.organizationId(), scope.courseCohortId(), context.actor()) != ONE_ROW) {
        throw new IllegalStateException("Pending source is unavailable");
      }
      return cancellation.sourceId();
    });
  }

  private void lockCohort(Context context, boolean managed) {
    var scope = context.checkpoint().scope();
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?::text,0))", Object.class, scope.courseCohortId());
    var modes = jdbc.queryForList("select mode from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and organization_id=?",
        String.class, scope.courseCohortId(), scope.organizationId());
    if (modes.isEmpty() || managed && !"MANAGED".equals(modes.getFirst())) {
      throw new IllegalStateException("Cohort transition is not approved");
    }
  }

  private UUID command(Context context, String operation, Map<String, String> payload, Supplier<UUID> write) {
    var scope = context.checkpoint().scope();
    String fingerprint = ProviderCostQuotes.configurationFingerprint(Map.of("course", scope.courseCohortId().toString(),
        "evidence", context.checkpoint().evidenceReference(), "payload", ProviderCostQuotes.configurationFingerprint(payload)));
    return transactions.execute(status -> {
      jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Object.class,
          "credit-command:" + scope.organizationId() + ":" + context.actor() + ":" + context.key());
      var replay = jdbc.query("select fingerprint,result->>'id' as id from llm.credit_commands"
          + " where organization_id=? and operation=? and caller_service='llm-service' and actor_user_id=? and idempotency_key=?",
          (rs, row) -> Map.entry(rs.getString("fingerprint"), UUID.fromString(rs.getString("id"))),
          scope.organizationId(), operation, context.actor(), context.key());
      if (!replay.isEmpty()) {
        if (!replay.getFirst().getKey().equals(fingerprint)) {
          throw new IdempotencyConflictException("Funding command identity conflict", null);
        }
        return replay.getFirst().getValue();
      }
      UUID id = write.get();
      jdbc.update("insert into llm.credit_commands(course_cohort_id,organization_id,operation,caller_service,actor_user_id,"
          + "idempotency_key,fingerprint,request_id,traceparent,result)"
          + " values (?,?,?,'llm-service',?,?,?,?,?,jsonb_build_object('id',?::text,'payload',?::jsonb,'evidence',?::text))",
          scope.courseCohortId(), scope.organizationId(), operation, context.actor(), context.key(), fingerprint,
          context.checkpoint().requestId(), context.checkpoint().traceparent(), id,
          json(payload), context.checkpoint().evidenceReference());
      ResourceChangedSignals.credits(jdbc, scope.courseCohortId());
      return id;
    });
  }

  private String json(Map<String, String> payload) {
    try {
      return mapper.writeValueAsString(payload);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("Unable to serialize funding audit", failure);
    }
  }

  /** @param id policy identity
   * @param kind scope
   * @param subject scoped subject
   * @param limit configured limit */
  private record Policy(UUID id, String kind, UUID subject, BigDecimal limit) { }
}
