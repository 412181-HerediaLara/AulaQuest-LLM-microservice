package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ManagedCreditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Transitions and reconciles the canonical ledger in one cohort transaction. */
@Component
public final class JdbcManagedCredits implements ManagedCreditPort {
  /** Canonical persistence. */
  private final JdbcTemplate jdbc;
  /** Durable administrative commands. */
  private final CreditCommandJournal journal;

  /** @param jdbcParam canonical persistence
   * @param manager transaction manager
   * @param mapper journal serialization */
  public JdbcManagedCredits(JdbcTemplate jdbcParam, PlatformTransactionManager manager, ObjectMapper mapper) {
    jdbc = jdbcParam;
    journal = new CreditCommandJournal(jdbc, mapper, manager);
  }

  @Override
  public UUID activate(Activation activation) {
    var context = activation.context();
    return journal.execute(context, "credits.managed.activate", Map.of("checkpoint", activation.checkpoint(),
        "frontend", activation.frontend(), "reason", activation.reason(), "version", Long.toString(activation.version())),
        command -> {
          // Same cohort advisory lock as inference reservations in EconomicSql.
          journal.lockCohort(context, activation.version(), false);
          var scope = context.checkpoint().scope();
          UUID course = scope.courseCohortId();
          if (!ready(activation)) {
            throw new IllegalStateException("Credit checkpoint or financial backing is not ready");
          }
          int updated = jdbc.update("update llm.credit_economy_cohorts set mode='MANAGED', transition_reference=?,version=version+1"
              + " where course_cohort_id=? and organization_id=? and mode='TRACKING' and checkpoint_reference=?",
              context.checkpoint().evidenceReference(), course, scope.organizationId(), activation.checkpoint());
          if (updated == 0) {
            throw new IllegalStateException("Tracking checkpoint does not match");
          }
          ResourceChangedSignals.credits(jdbc, course);
          var ledger = new CreditLedgerJournal(jdbc);
          ledger.begin();
          ledger.prepare(course);
          if (!Boolean.TRUE.equals(jdbc.queryForObject("select llm.credit_facts_match(?)", Boolean.class, course))) {
            throw new IllegalStateException("Canonical facts do not reconcile");
          }
        });
  }

  private boolean ready(Activation activation) {
    if (activation.frontend().isBlank() || activation.reason().isBlank()) {
      throw new IllegalArgumentException("Writer compatibility evidence and reason are required");
    }
    var state = readiness(activation.context().checkpoint().scope());
    return state.reconciled() && state.backed() && state.drained();
  }

  @Override
  public Readiness readiness(Scope scope) {
    return jdbc.query("""
        select mode,version,(llm.credit_positions_match(c.course_cohort_id)
          and (not c.attribution_ready or llm.credit_facts_match(c.course_cohort_id))) as reconciled, exists (
          select 1 from llm.credit_source_positions where course_cohort_id=c.course_cohort_id and approval='APPROVED'
            and backing='ACTIVE' and funding_usd>0
        ) and not exists (
          select 1 from llm.credit_source_positions where course_cohort_id=c.course_cohort_id
            and (signed_free_usd<0 or funding_usd>0 and (approval<>'APPROVED' or backing<>'ACTIVE'))
        ) as backed, not exists (
          select 1 from llm.gateway_economic_account_usage where course_cohort_id=c.course_cohort_id and reserved_usd>0
        ) as drained
        from llm.credit_economy_cohorts c where c.course_cohort_id=? and c.organization_id=?
        """, (rs, row) -> new Readiness(rs.getString("mode"), rs.getLong("version"), rs.getBoolean("reconciled"),
        rs.getBoolean("backed"), rs.getBoolean("drained")), scope.courseCohortId(), scope.organizationId()).stream().findFirst()
        .orElseThrow(NoSuchElementException::new);
  }
}
