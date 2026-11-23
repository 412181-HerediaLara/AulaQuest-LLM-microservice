package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingApprovalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialRevision;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Internal economic approval, without any provider balance guarantee. */
@Component
public final class JdbcFundingApprovals implements FundingApprovalPort {
  /** Expected transition count. */
  private static final int ONE_ROW = 1;
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Existing budget projection. */
  private final CourseBudgetPort budgets;
  /** Current credential metadata, without Vault access. */
  private final ProviderCredentialPort credentials;
  /** Source-aware command journal. */
  private final CreditCommandJournal journal;
  /** Shared policy utilization. */
  private final CreditFundingPolicies policies;

  /** @param jdbcParam own database
   * @param manager transactions
   * @param budgetsParam budget projection
   * @param credentialsParam current metadata
   * @param mapper durable command serialization */
  public JdbcFundingApprovals(JdbcTemplate jdbcParam, PlatformTransactionManager manager,
      CourseBudgetPort budgetsParam, ProviderCredentialPort credentialsParam, ObjectMapper mapper) {
    jdbc = jdbcParam;
    budgets = budgetsParam;
    credentials = credentialsParam;
    journal = new CreditCommandJournal(jdbc, mapper, manager);
    policies = new CreditFundingPolicies(jdbc);
  }

  @Override
  public UUID decide(Decision decision) {
    var context = decision.context();
    return journal.execute(context, "funding.decision", Map.of("source", decision.sourceId().toString(),
        "approve", Boolean.toString(decision.approve()), "source_version", Long.toString(decision.sourceVersion()),
        "cohort_version", Long.toString(decision.cohortVersion())), command -> {
          var scope = context.checkpoint().scope();
          var pending = jdbc.query("select * from llm.credit_funding_sources where id=? and organization_id=?"
              + " and course_cohort_id=? and kind='TEACHER' and approval='PENDING'",
              (rs, row) -> new Pending(new Identity(rs.getObject("id", UUID.class), rs.getObject("responsible_user_id", UUID.class),
                  rs.getObject("credential_id", UUID.class), rs.getString("credential_revision"),
                  rs.getObject("backing_policy_id", UUID.class)), rs.getBigDecimal("requested_usd"), rs.getLong("version")),
              decision.sourceId(), scope.organizationId(), scope.courseCohortId());
          if (pending.isEmpty() || pending.getFirst().version() != decision.sourceVersion()) {
            throw new IllegalStateException("Pending contribution version conflict");
          }
          var source = pending.getFirst();
          if (decision.approve()) {
            lockBacking(decision, source.identity());
          }
          journal.lockCohort(context, decision.cohortVersion(), decision.approve());
          if (jdbc.update("update llm.credit_funding_sources set approval=?,backing=?,version=version+1,"
              + "funded_at=clock_timestamp(),evidence_reference=? where id=? and approval='PENDING' and version=?",
              decision.approve() ? "APPROVED" : "REJECTED", decision.approve() ? "ACTIVE" : "RETIRED",
              context.checkpoint().evidenceReference(), decision.sourceId(), decision.sourceVersion()) != ONE_ROW) {
            throw new IllegalStateException("Pending contribution changed");
          }
          ResourceChangedSignals.credits(jdbc, context.checkpoint().scope().courseCohortId());
          if (decision.approve()) {
            fund(decision, command, source);
          }
        });
  }

  private void lockBacking(Decision decision, Identity source) {
    var scope = decision.context().checkpoint().scope();
    var owned = jdbc.queryForList("select id from llm.provider_credentials where id=? and owner_user_id=?"
        + " and state='ACTIVE' and scope='USER' and credit_backing_policy_id is not distinct from ?::uuid"
        + " and not exists(select 1 from llm.credential_economic_availability a where a.credential_id=?"
        + " and a.configuration_revision=? and a.state='SUSPENDED'"
        + " and (a.suspended_until is null or a.suspended_until>clock_timestamp())) for share",
        UUID.class, source.credential(), source.owner(), source.policy(), source.credential(), source.revision());
    if (owned.isEmpty() || credentials.get(source.credential()).map(CredentialRevision::of)
        .filter(source.revision()::equals).isEmpty()) {
      throw new IllegalStateException("Approved credential must match the requested revision and owner");
    }
    var limits = jdbc.query("select id,kind,subject_id,limit_usd from llm.credit_funding_policies where organization_id=?"
        + " and ((kind='COHORT' and subject_id=?) or (kind='BACKING_GROUP' and id=?)) order by id for update",
        (rs, row) -> new Policy(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getObject("subject_id", UUID.class),
            rs.getBigDecimal("limit_usd")), scope.organizationId(), scope.courseCohortId(), source.policy());
    if (limits.size() != (source.policy() == null ? 1 : 2)) {
      throw new IllegalStateException("Explicit funding limits are required");
    }
    for (var limit : limits) {
      if (policies.used(limit.id(), limit.kind(), limit.subject()).compareTo(limit.limit()) > 0) {
        throw new IllegalStateException("Funding policy utilization conflict");
      }
    }
  }

  private void fund(Decision decision, UUID command, Pending source) {
    var context = decision.context();
    UUID course = context.checkpoint().scope().courseCohortId();
    UUID lot = UUID.randomUUID();
    jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,acquisition,fifo_at)"
        + " select ?,course_cohort_id,id,'FREE',funded_at from llm.credit_funding_sources where id=?", lot, source.identity().id());
    journal.post(command, course, lot, "FUNDING", source.amount(), source.identity().id());
    var budget = budgets.latestBudget(course);
    BigDecimal total = FundsAmount.parse(budget.map(value -> value.totalUsd()).orElse(BigDecimal.ZERO)
        .add(source.amount()).toPlainString());
    budgets.appendBudget(course, budget.map(value -> value.version() + 1).orElse(1), total,
        context.checkpoint().evidenceReference(), CallerIdentity.ofUser(context.actor(),
            context.checkpoint().requestId(), context.checkpoint().traceparent()));
    jdbc.update("update llm.credit_economy_cohorts set version=version+1 where course_cohort_id=?", course);
  }

  /** @param id source
   * @param owner real credential owner
   * @param credential personal key metadata
   * @param revision requested configuration
   * @param policy verified economic group policy */
  private record Identity(UUID id, UUID owner, UUID credential, String revision, UUID policy) { }

  /** @param identity source and backing identity
   * @param amount exact amount requested
   * @param version source version */
  private record Pending(Identity identity, BigDecimal amount, long version) { }

  /** @param id policy
   * @param kind scope
   * @param subject cohort or verified group
   * @param limit authorized limit */
  private record Policy(UUID id, String kind, UUID subject, BigDecimal limit) { }
}
