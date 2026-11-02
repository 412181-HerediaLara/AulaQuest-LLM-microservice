package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.LogicalBalanceFloorPort;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Sin REQUIRES_NEW: participa del lock y transacción de CourseBudgetService. */
@Repository
public class JdbcLogicalBalanceFloorAdapter implements LogicalBalanceFloorPort {
  /** Agregar por cuenta evita multiplicar el histórico. */
  private static final String FLOORS = "select student_id, committed_usd as floor"
      + " from llm.gateway_economic_account_usage where course_cohort_id = ? and kind = ?";
  /** Conexión de la transacción administrativa. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam base propia */
  public JdbcLogicalBalanceFloorAdapter(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, BigDecimal> students(UUID course) {
    requireTransaction();
    Map<UUID, BigDecimal> result = new LinkedHashMap<>();
    jdbc.query(FLOORS, rs -> {
      result.put(rs.getObject("student_id", UUID.class), rs.getBigDecimal("floor"));
    }, course, "STUDENT");
    var commitments = new CreditCommitments(jdbc);
    if (commitments.managed(course)) {
      commitments.protectedFree(course).forEach((student, amount) -> result.merge(student, amount, BigDecimal::add));
    }
    return Map.copyOf(result);
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, BigDecimal> attributionExcess(UUID course) {
    requireTransaction();
    var commitments = new CreditCommitments(jdbc);
    return commitments.managed(course) ? commitments.studentExcess(course) : Map.of();
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal course(UUID course) {
    requireTransaction();
    BigDecimal own = jdbc.query(FLOORS, (rs, row) -> rs.getBigDecimal("floor"), course, "COURSE")
        .stream().findFirst().orElse(BigDecimal.ZERO);
    var commitments = new CreditCommitments(jdbc);
    if (commitments.managed(course)) {
      return own.add(commitments.excess(course)).add(commitments.market(course));
    }
    BigDecimal excess = jdbc.queryForObject("""
        select coalesce(sum(greatest(u.committed_usd - coalesce(s.allocated_usd, 0), 0)), 0)
        from llm.gateway_economic_account_usage u left join lateral (
          select allocated_usd from llm.student_ai_allocation
          where course_cohort_id = u.course_cohort_id and student_id = u.student_id
          order by created_at desc, id desc limit 1) s on true
        where u.course_cohort_id = ? and u.kind = 'STUDENT'
        """, BigDecimal.class, course);
    return own.add(excess);
  }

  private static void requireTransaction() {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("La lectura de mínimos requiere la transacción administrativa");
    }
  }
}
