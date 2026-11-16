package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyModePort;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Lectura puntual por clave primaria del modo de la cohorte, fuera de
 * transacción: el gateway la usa antes de admitir un despacho. */
@Component
public final class JdbcCreditEconomyModes implements CreditEconomyModePort {
  /** Base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam base propia del servicio */
  public JdbcCreditEconomyModes(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  @Override
  public boolean managed(UUID courseCohortId) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and mode='MANAGED')", Boolean.class, courseCohortId));
  }
}
