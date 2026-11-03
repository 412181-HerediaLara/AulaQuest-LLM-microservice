package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingAdministrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort.Context;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Internal institutional funding; does not activate cohorts. */
@Component
public final class JdbcFundingAdministration implements FundingAdministrationPort {
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Existing append-only budget projection. */
  private final CourseBudgetPort budgets;
  /** Atomic command journal. */
  private final CreditCommandJournal journal;

  /** @param jdbcParam own database
   * @param manager transaction manager
   * @param budgetsParam canonical projection
   * @param mapper durable serialization */
  public JdbcFundingAdministration(JdbcTemplate jdbcParam, PlatformTransactionManager manager,
      CourseBudgetPort budgetsParam, ObjectMapper mapper) {
    jdbc = jdbcParam;
    budgets = budgetsParam;
    journal = new CreditCommandJournal(jdbc, mapper, manager);
  }

  @Override
  public UUID fixContribution(Contribution contribution) {
    var context = contribution.context();
    return journal.execute(context, "funding.institutional.set", Map.of("amount", contribution.amountUsd().toPlainString(),
        "version", Long.toString(contribution.expectedVersion())), command -> {
          journal.lockManaged(context, contribution.expectedVersion());
          var scope = context.checkpoint().scope();
          UUID course = scope.courseCohortId();
          if (!Boolean.TRUE.equals(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course))) {
            throw new IllegalStateException("Economic checkpoint does not reconcile");
          }
          BigDecimal previous = institutional(course);
          BigDecimal delta = contribution.amountUsd().subtract(previous);
          var budget = budgets.latestBudget(course);
          if (delta.signum() > 0) {
            increase(context, command, FundsAmount.parse(delta.toPlainString()));
          } else if (delta.signum() < 0) {
            withdraw(course, command, delta.negate());
          }
          if (delta.signum() != 0 || budget.isEmpty()) {
            BigDecimal total = FundsAmount.parse(budget.map(value -> value.totalUsd()).orElse(BigDecimal.ZERO)
                .add(delta).toPlainString());
            budgets.appendBudget(course, budget.map(value -> value.version() + 1).orElse(1), total,
                context.checkpoint().evidenceReference(), CallerIdentity.ofUser(context.actor(),
            context.checkpoint().requestId(), context.checkpoint().traceparent()));
            jdbc.update("update llm.credit_economy_cohorts set version=version+1 where course_cohort_id=?", course);
          }
        });
  }

  private BigDecimal institutional(UUID course) {
    return jdbc.queryForObject("select coalesce(sum(p.funding_usd),0) from llm.credit_lot_positions p"
        + " join llm.credit_funding_sources s on s.id=p.source_id"
        + " where p.course_cohort_id=? and s.kind in ('ADMIN','LEGACY_UNKNOWN')", BigDecimal.class, course);
  }

  private void increase(Context context, UUID command, BigDecimal amount) {
    var scope = context.checkpoint().scope();
    UUID source = UUID.randomUUID();
    UUID lot = UUID.randomUUID();
    jdbc.update("insert into llm.credit_funding_sources(id,course_cohort_id,organization_id,kind,responsible_user_id,"
        + "requested_usd,approval,backing,evidence_reference) values (?,?,?,'ADMIN',?,?,'APPROVED','ACTIVE',?)",
        source, scope.courseCohortId(), scope.organizationId(), context.actor(), amount, context.checkpoint().evidenceReference());
    jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,acquisition,fifo_at)"
        + " select ?,course_cohort_id,id,'FREE',funded_at from llm.credit_funding_sources where id=?", lot, source);
    journal.post(command, scope.courseCohortId(), lot, "FUNDING", amount, source);
  }

  private void withdraw(UUID course, UUID command, BigDecimal amount) {
    if (new CreditLotPositions(jdbc).courseAvailable(course).compareTo(amount) < 0) {
      throw new IllegalStateException("Cannot withdraw committed course capacity");
    }
    var lots = jdbc.query("""
        select p.id,p.fifo_at,p.origin_allocation_sequence fifo_sequence,p.origin_funding_sequence funding_sequence,
          greatest(s.signed_free_usd,0) free
        from llm.credit_lot_positions p join llm.credit_source_positions s on s.source_id=p.source_id
        where p.course_cohort_id=? and p.student_id is null and p.cap_id is null
          and s.kind in ('ADMIN','LEGACY_UNKNOWN') and s.backing='ACTIVE' and s.approval='APPROVED'
        """, (rs, row) -> new CreditLotAllocator.Lot(rs.getObject("id", UUID.class),
            rs.getTimestamp("fifo_at").toInstant(), rs.getLong("funding_sequence"), rs.getLong("fifo_sequence"),
            rs.getBigDecimal("free"), true), course);
    for (var fragment : CreditLotAllocator.withdraw(lots, amount)) {
      journal.post(command, course, fragment.lotId(), "FUNDING", fragment.amountUsd().negate(), command);
      journal.post(command, course, fragment.lotId(), "RETIREMENT", fragment.amountUsd(), command);
    }
  }
}
