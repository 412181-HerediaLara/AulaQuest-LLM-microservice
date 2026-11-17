package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyModePort;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Lectura puntual por clave primaria del modo de la cohorte, fuera de
 * transacción: el gateway la usa antes de admitir un despacho. Ningún
 * comando vuelve una cohorte de MANAGED a TRACKING, así que un MANAGED
 * leído queda en memoria: no se relee ni depende de la base después. */
@Component
public final class JdbcCreditEconomyModes implements CreditEconomyModePort {
  /** Base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Cohortes ya leídas en MANAGED durante la vida del proceso. */
  private final Set<UUID> managedCohorts = ConcurrentHashMap.newKeySet();

  /** @param jdbcParam base propia del servicio */
  public JdbcCreditEconomyModes(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  @Override
  public boolean managed(UUID courseCohortId) {
    if (managedCohorts.contains(courseCohortId)) {
      return true;
    }
    boolean managed = Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and mode='MANAGED')", Boolean.class, courseCohortId));
    if (managed) {
      managedCohorts.add(courseCohortId);
    }
    return managed;
  }
}
