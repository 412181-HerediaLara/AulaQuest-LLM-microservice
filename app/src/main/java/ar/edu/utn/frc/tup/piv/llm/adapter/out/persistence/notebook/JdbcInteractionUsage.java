package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import java.sql.Date;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Interacciones del cuaderno por alumno, curso, período y carril
 * en PostgreSQL (V294). */
@Repository
public class JdbcInteractionUsage implements InteractionUsagePort {
  /** Clave de la fila, sin la organización. */
  private static final String KEY = " where course_cohort_id = ? and learner_id = ? and period = ?"
      + " and period_start = ? and lane = ?";
  /** Filtro del dueño: organización y clave. */
  private static final String OWNER = KEY + " and organization_id = ?";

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
  public boolean consume(Slot slot, int limit) {
    UUID organization = organizations.organizationForWrite();
    // Una sola sentencia: dos preguntas a la vez nunca pasan juntas el límite.
    boolean granted = !jdbc.queryForList("insert into llm.agent_chat_interaction_usage (course_cohort_id,"
        + " learner_id, period, period_start, lane, organization_id, used, updated_at)"
        + " values (?, ?, ?, ?, ?, ?, 1, now())"
        + " on conflict (course_cohort_id, learner_id, period, period_start, lane) do update"
        + " set used = llm.agent_chat_interaction_usage.used + 1, updated_at = now()"
        + " where llm.agent_chat_interaction_usage.used < ?"
        + " and llm.agent_chat_interaction_usage.organization_id = excluded.organization_id returning used",
        Integer.class, slot.courseCohortId(), slot.learnerId(), slot.period(), Date.valueOf(slot.periodStart()),
        slot.lane().name(), organization, limit).isEmpty();
    if (!granted) {
      requireSameOrganization(slot, organization);
    }
    return granted;
  }

  /** {@inheritDoc} */
  @Override
  public void release(Slot slot) {
    jdbc.update("update llm.agent_chat_interaction_usage set used = greatest(used - 1, 0), updated_at = now()"
        + OWNER, slot.courseCohortId(), slot.learnerId(), slot.period(), Date.valueOf(slot.periodStart()),
        slot.lane().name(), organizations.organizationFilter());
  }

  /** {@inheritDoc} */
  @Override
  public int used(Slot slot) {
    return jdbc.queryForList("select used from llm.agent_chat_interaction_usage" + OWNER, Integer.class,
        slot.courseCohortId(), slot.learnerId(), slot.period(), Date.valueOf(slot.periodStart()),
        slot.lane().name(), organizations.organizationFilter()).stream().findFirst().orElse(0);
  }

  // Sin fila devuelta hay dos causas: el límite o una fila de otra organización.
  private void requireSameOrganization(Slot slot, UUID organization) {
    boolean foreign = jdbc.queryForList("select organization_id from llm.agent_chat_interaction_usage" + KEY,
        UUID.class, slot.courseCohortId(), slot.learnerId(), slot.period(), Date.valueOf(slot.periodStart()),
        slot.lane().name())
        .stream().anyMatch(owner -> !organization.equals(owner));
    if (foreign) {
      throw new OrganizationScopeUnavailableException();
    }
  }
}
