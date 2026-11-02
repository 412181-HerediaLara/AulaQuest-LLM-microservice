package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Shared quota calculation; callers acquire policy locks before cohort locks. */
final class CreditFundingPolicies {
  /** Own database. */
  private final JdbcTemplate jdbc;

  CreditFundingPolicies(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  BigDecimal used(UUID policy, String kind, UUID subject) {
    return jdbc.queryForObject("""
        select coalesce(sum(greatest(s.requested_usd-coalesce((
          select sum(p.delta_usd) from llm.credit_postings p join llm.credit_lots l on l.id=p.lot_id
          where l.source_id=s.id and p.dimension='RETIREMENT'),0),0)),0)
        from llm.credit_funding_sources s
        where s.kind='TEACHER' and s.approval in ('PENDING','APPROVED')
          and s.organization_id=(select organization_id from llm.credit_funding_policies where id=?)
          and ((?='COHORT' and s.course_cohort_id=?) or (?='BACKING_GROUP' and s.backing_policy_id=?))
        """, BigDecimal.class, policy, kind, subject, kind, policy);
  }
}
