package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Source-aware commitments read inside the canonical writer's cohort transaction. */
final class CreditCommitments {
  /** Existing provenance projections, never another balance authority. */
  private final JdbcTemplate jdbc;

  CreditCommitments(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  boolean managed(UUID course) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and mode='MANAGED')", Boolean.class, course));
  }

  BigDecimal market(UUID course) {
    // An order retains a fragment of its cap.
    // Its reservation is not another cap allocation.
    return jdbc.queryForObject("select coalesce(sum(allocated_usd),0) from llm.credit_lot_positions"
        + " where course_cohort_id=? and cap_id is not null", BigDecimal.class, course);
  }

  BigDecimal excess(UUID course) {
    return jdbc.queryForObject("select coalesce(sum(student_excess_usd),0) from llm.credit_source_positions"
        + " where course_cohort_id=?", BigDecimal.class, course);
  }

  Map<UUID, BigDecimal> studentExcess(UUID course) {
    Map<UUID, BigDecimal> result = new LinkedHashMap<>();
    jdbc.query("""
        select student_id,sum(greatest(committed-allocated,0)) amount from (
          select student_id,source_id,sum(allocated_usd) allocated,
            sum(consumed_usd+consumption_coverage_usd+reserved_usd+reservation_coverage_usd
              +case when acquisition in ('DIRECT_PURCHASE','AUCTION') then greatest(allocated_usd-consumed_usd
                -consumption_coverage_usd-reserved_usd-reservation_coverage_usd,0) else 0 end) committed
          from llm.credit_lot_positions where course_cohort_id=? and student_id is not null
          group by student_id,source_id) p group by student_id
        """, rs -> {
          result.put(rs.getObject("student_id", UUID.class), rs.getBigDecimal("amount"));
        }, course);
    return Map.copyOf(result);
  }

  Map<UUID, BigDecimal> protectedFree(UUID course) {
    Map<UUID, BigDecimal> result = new LinkedHashMap<>();
    jdbc.query("""
        select student_id,sum(greatest(allocated_usd-consumed_usd-consumption_coverage_usd
          -reserved_usd-reservation_coverage_usd,0)) amount from llm.credit_lot_positions
        where course_cohort_id=? and student_id is not null and acquisition in ('DIRECT_PURCHASE','AUCTION')
        group by student_id
        """, rs -> {
          result.put(rs.getObject("student_id", UUID.class), rs.getBigDecimal("amount"));
        }, course);
    return Map.copyOf(result);
  }

  BigDecimal distributable(UUID course) {
    // Keep negative source positions. A positive lot cannot hide
    // another source's uncovered obligation.
    return jdbc.queryForObject("select greatest(coalesce(sum(case when backing='ACTIVE' and approval='APPROVED'"
        + " then greatest(signed_free_usd,0) else 0 end + least(signed_free_usd,0)),0),0)"
        + " from llm.credit_source_positions where course_cohort_id=?", BigDecimal.class, course);
  }
}
