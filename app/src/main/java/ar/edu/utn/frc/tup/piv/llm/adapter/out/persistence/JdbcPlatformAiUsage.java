package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformAiUsagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PlatformAuthoringScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cuenta los trabajos del asistente a nombre de la plataforma. */
@Repository
public class JdbcPlatformAiUsage implements PlatformAiUsagePort {
  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base propia del servicio */
  public JdbcPlatformAiUsage(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public int jobsThisMonth() {
    Integer count = jdbc.queryForObject(
        "select count(*) from llm.evaluator_authoring_jobs where course_cohort_id = ?"
            + " and created_at >= date_trunc('month', now())",
        Integer.class, PlatformAuthoringScope.ID);
    return count == null ? 0 : count;
  }
}
