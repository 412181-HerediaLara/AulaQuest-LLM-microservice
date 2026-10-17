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
  private static final String FLOORS = "select a.student_id, a.historical_debit_usd"
      + " + coalesce(sum(o.amount_usd) filter (where o.state <> 'RELEASED'), 0) as floor"
      + " from llm.gateway_economic_accounts a left join llm.gateway_economic_operations o on o.account_id = a.id"
      + " where a.course_cohort_id = ? and a.kind = ? group by a.id, a.student_id, a.historical_debit_usd";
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
    return Map.copyOf(result);
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal course(UUID course) {
    requireTransaction();
    return jdbc.query(FLOORS, (rs, row) -> rs.getBigDecimal("floor"), course, "COURSE")
        .stream().findFirst().orElse(BigDecimal.ZERO);
  }

  private static void requireTransaction() {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("La lectura de mínimos requiere la transacción administrativa");
    }
  }
}
