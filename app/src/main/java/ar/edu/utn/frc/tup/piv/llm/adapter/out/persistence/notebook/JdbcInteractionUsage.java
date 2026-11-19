package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.Date;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Interacciones del cuaderno por alumno, curso y período en PostgreSQL (V294). */
@Repository
public class JdbcInteractionUsage implements InteractionUsagePort {
  /** Filtro del dueño: organización, curso, alumno y período. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ? and learner_id = ?"
      + " and period_start = ?";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcInteractionUsage(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean consume(UUID courseCohortId, UUID learnerId, LocalDate periodStart, int limit) {
    // Una sola sentencia: dos preguntas a la vez nunca pasan juntas el límite.
    return !jdbc.queryForList("insert into llm.agent_chat_interaction_usage (course_cohort_id, learner_id,"
        + " period_start, organization_id, used, updated_at) values (?, ?, ?, ?, 1, now())"
        + " on conflict (course_cohort_id, learner_id, period_start) do update"
        + " set used = llm.agent_chat_interaction_usage.used + 1, updated_at = now()"
        + " where llm.agent_chat_interaction_usage.used < ?"
        + " and llm.agent_chat_interaction_usage.organization_id = excluded.organization_id returning used",
        Integer.class, courseCohortId, learnerId, Date.valueOf(periodStart), organizations.organizationForWrite(),
        limit).isEmpty();
  }

  /** {@inheritDoc} */
  @Override
  public void release(UUID courseCohortId, UUID learnerId, LocalDate periodStart) {
    jdbc.update("update llm.agent_chat_interaction_usage set used = greatest(used - 1, 0), updated_at = now()"
        + OWNER, organizations.organizationFilter(), courseCohortId, learnerId, Date.valueOf(periodStart));
  }

  /** {@inheritDoc} */
  @Override
  public int used(UUID courseCohortId, UUID learnerId, LocalDate periodStart) {
    return jdbc.queryForList("select used from llm.agent_chat_interaction_usage" + OWNER, Integer.class,
        organizations.organizationFilter(), courseCohortId, learnerId, Date.valueOf(periodStart))
        .stream().findFirst().orElse(0);
  }
}
