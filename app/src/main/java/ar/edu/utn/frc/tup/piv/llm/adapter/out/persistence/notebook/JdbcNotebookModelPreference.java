package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookModelPreferencePort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Modelo que eligió el alumno para el cuaderno, en PostgreSQL (V330). */
@Repository
public class JdbcNotebookModelPreference implements NotebookModelPreferencePort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio */
  public JdbcNotebookModelPreference(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> find(UUID organizationId, UUID courseCohortId, UUID studentId) {
    return jdbc.queryForList("select deployment_id from llm.notebook_model_preference where organization_id = ?"
        + " and course_cohort_id = ? and student_id = ?", UUID.class, organizationId, courseCohortId, studentId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void save(UUID organizationId, UUID courseCohortId, UUID studentId, UUID deploymentId) {
    jdbc.update("insert into llm.notebook_model_preference (organization_id, course_cohort_id, student_id,"
        + " deployment_id, updated_at) values (?, ?, ?, ?, now()) on conflict (organization_id, course_cohort_id,"
        + " student_id) do update set deployment_id = excluded.deployment_id, updated_at = excluded.updated_at",
        organizationId, courseCohortId, studentId, deploymentId);
  }

  /** {@inheritDoc} */
  @Override
  public void delete(UUID organizationId, UUID courseCohortId, UUID studentId) {
    jdbc.update("delete from llm.notebook_model_preference where organization_id = ? and course_cohort_id = ?"
        + " and student_id = ?", organizationId, courseCohortId, studentId);
  }
}
