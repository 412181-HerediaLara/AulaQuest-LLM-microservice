package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingBackingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialRevision;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Financial command boundary. */
@Component
public final class JdbcFundingBacking implements FundingBackingPort {
  /** Expected optimistic update count. */
  private static final int ONE_ROW = 1;
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Metadata without secrets. */
  private final ProviderCredentialPort credentials;
  /** Atomic financial commands. */
  private final CreditCommandJournal journal;

  /** @param jdbcParam own database
   * @param manager financial transaction manager
   * @param credentialsParam credential metadata
   * @param mapper durable serialization */
  public JdbcFundingBacking(JdbcTemplate jdbcParam, PlatformTransactionManager manager, ProviderCredentialPort credentialsParam,
      ObjectMapper mapper) {
    jdbc = jdbcParam;
    credentials = credentialsParam;
    journal = new CreditCommandJournal(jdbc, mapper, manager);
  }

  @Override
  public UUID change(Change change) {
    var context = change.context();
    return journal.execute(context, "funding.backing.change", Map.of("source", change.source().toString(), "state", change.state(),
        "credential", String.valueOf(change.credential()), "source_version", Long.toString(change.sourceVersion()),
        "cohort_version", Long.toString(change.cohortVersion())), command -> {
          String revision = "ACTIVE".equals(change.state()) ? lockReplacement(change) : null;
          journal.lockManaged(context, change.cohortVersion());
          int changed = jdbc.update("update llm.credit_funding_sources set backing=?,restriction_reason=?,version=version+1,"
              + "credential_id=coalesce(?::uuid,credential_id),credential_revision=coalesce(?,credential_revision),evidence_reference=?"
              + " where id=? and course_cohort_id=? and organization_id=? and kind='TEACHER' and approval='APPROVED'"
              + " and backing<>'RETIRED' and version=?",
              change.state(), "ACTIVE".equals(change.state()) ? null : "BACKING_INVALID", change.credential(), revision,
              context.checkpoint().evidenceReference(), change.source(), context.checkpoint().scope().courseCohortId(),
              context.checkpoint().scope().organizationId(), change.sourceVersion());
          if (changed != ONE_ROW) {
            throw new IllegalStateException("Teacher backing version conflict");
          }
          ResourceChangedSignals.credits(jdbc, context.checkpoint().scope().courseCohortId());
        });
  }

  private String lockReplacement(Change change) {
    var scope = change.context().checkpoint().scope();
    var source = jdbc.queryForList("select responsible_user_id,backing_policy_id from llm.credit_funding_sources"
        + " where id=? and course_cohort_id=? and organization_id=? and kind='TEACHER' and approval='APPROVED'",
        change.source(), scope.courseCohortId(), scope.organizationId());
    if (source.isEmpty()) {
      throw new IllegalStateException("Unknown teacher source");
    }
    var row = source.getFirst();
    var matching = jdbc.queryForList("select id from llm.provider_credentials where id=? and scope='USER' and state='ACTIVE'"
        + " and owner_user_id=? and credit_backing_policy_id is not distinct from ?::uuid for share", UUID.class,
        change.credential(), row.get("responsible_user_id"), row.get("backing_policy_id"));
    if (matching.isEmpty()) {
      throw new IllegalStateException("Replacement must preserve verified ownership and economic group");
    }
    String revision = credentials.get(change.credential()).map(CredentialRevision::of).orElseThrow();
    if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credential_economic_availability"
        + " where credential_id=? and configuration_revision=? and state='SUSPENDED'"
        + " and (suspended_until is null or suspended_until>clock_timestamp()))", Boolean.class, change.credential(), revision))) {
      throw new IllegalStateException("Replacement credential is operationally unavailable");
    }
    return revision;
  }

  @Override
  public UUID substitute(Substitution substitution) {
    return journal.execute(substitution.context(), "funding.backing.substitute", Map.of("source", substitution.source().toString(),
        "amount", substitution.amountUsd().toPlainString(), "source_version", Long.toString(substitution.sourceVersion()),
        "cohort_version", Long.toString(substitution.cohortVersion())), command -> {
          journal.lockManaged(substitution.context(), substitution.cohortVersion());
          new CreditBackingSubstitution(jdbc).apply(substitution, command);
        });
  }
}
