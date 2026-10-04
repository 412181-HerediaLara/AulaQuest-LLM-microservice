package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link AgentEnablementPort} sobre {@code llm.course_agent_settings} (V64). */
@Repository
public class CourseAgentSettingsRepository implements AgentEnablementPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public CourseAgentSettingsRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Un curso sin fila no tiene el agente habilitado.
   * @param courseCohortId curso-cohorte de la mención
   * @return el valor de {@code enabled}, o {@code false} sin fila */
  @Override
  public boolean isEnabled(UUID courseCohortId) {
    if (courseCohortId == null) {
      return false;
    }
    return jdbc.query(
            "select enabled from llm.course_agent_settings where course_cohort_id = ?",
            (rs, row) -> rs.getBoolean("enabled"),
            courseCohortId)
        .stream()
        .findFirst()
        .orElse(false);
  }

  /** Habilita o deshabilita el agente en un curso (carga administrativa y tests).
   * @param courseCohortId curso-cohorte
   * @param enabled si el agente queda habilitado
   * @param updatedBy quién hizo el cambio */
  public void save(UUID courseCohortId, boolean enabled, String updatedBy) {
    jdbc.update(
        "insert into llm.course_agent_settings (course_cohort_id, enabled, updated_by)"
            + " values (?, ?, ?) on conflict (course_cohort_id) do update"
            + " set enabled = excluded.enabled, updated_by = excluded.updated_by,"
            + " updated_at = now()",
        courseCohortId,
        enabled,
        updatedBy);
  }
}
