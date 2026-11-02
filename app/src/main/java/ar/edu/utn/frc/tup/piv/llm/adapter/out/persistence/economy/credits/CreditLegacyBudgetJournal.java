package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.EconomicContractUpgradeRequired;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Financial command boundary. */
public final class CreditLegacyBudgetJournal {
  /** Canonical writer's transaction. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam canonical projection database */
  public CreditLegacyBudgetJournal(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  /** @param course locked cohort
   * @param total historical absolute total
   * @param reference canonical budget version
   * @param reason audited reason
   * @param actor actual human */
  public void change(UUID course, BigDecimal total, UUID reference, String reason, CallerIdentity actor) {
    if (!new CreditAllocationJournal(jdbc).managed(course)) {
      CreditRecording.bindTracking(jdbc, actor);
      return;
    }
    BigDecimal current = jdbc.queryForObject("select coalesce(sum(funding_usd),0) from llm.credit_lot_positions"
        + " where course_cohort_id=?", BigDecimal.class, course);
    BigDecimal delta = total.subtract(current);
    if (delta.signum() == 0) {
      return;
    }
    if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_funding_sources"
        + " where course_cohort_id=? and approval='APPROVED' and kind='TEACHER')", Boolean.class, course))) {
      throw new EconomicContractUpgradeRequired();
    }
    var recording = new CreditRecording(jdbc, course, "credits.legacy.budget", actor.requestId(), actor.traceparent(), actor);
    if (delta.signum() > 0) {
      UUID source = UUID.randomUUID();
      UUID lot = UUID.randomUUID();
      jdbc.update("insert into llm.credit_funding_sources(id,course_cohort_id,organization_id,kind,responsible_user_id,"
          + "requested_usd,approval,backing,evidence_reference) select ?,course_cohort_id,organization_id,'ADMIN',?,?,"
          + "'APPROVED','ACTIVE',? from llm.credit_economy_cohorts where course_cohort_id=?",
          source, actor.delegatedUserId(), delta, reason == null ? reference.toString() : reason, course);
      jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,acquisition,fifo_at)"
          + " select ?,course_cohort_id,id,'FREE',funded_at from llm.credit_funding_sources where id=?", lot, source);
      recording.post(lot, "FUNDING", delta, "BUDGET", reference, null);
    } else {
      var positions = new CreditLotPositions(jdbc);
      if (positions.courseAvailable(course).compareTo(delta.negate()) < 0) {
        throw new IllegalStateException("Cannot withdraw committed course capacity");
      }
      for (var fragment : CreditLotAllocator.withdraw(positions.course(course), delta.negate())) {
        recording.post(fragment.lotId(), "FUNDING", fragment.amountUsd().negate(), "BUDGET", reference, null);
        recording.post(fragment.lotId(), "RETIREMENT", fragment.amountUsd(), "BUDGET", reference, null);
      }
    }
  }
}
