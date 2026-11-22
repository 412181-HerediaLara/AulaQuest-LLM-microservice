package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookKeyPreferencePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Con qué key eligió el alumno que le responda el cuaderno, en PostgreSQL (V328). */
@Repository
public class JdbcNotebookKeyPreference implements NotebookKeyPreferencePort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio */
  public JdbcNotebookKeyPreference(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookKeySource> find(UUID organizationId, UUID courseCohortId, UUID studentId) {
    return jdbc.queryForList("select key_source from llm.notebook_key_preference where organization_id = ?"
        + " and course_cohort_id = ? and student_id = ?", String.class, organizationId, courseCohortId, studentId)
        .stream().findFirst().map(NotebookKeySource::valueOf);
  }

  /** {@inheritDoc} */
  @Override
  public void save(UUID organizationId, UUID courseCohortId, UUID studentId, NotebookKeySource source) {
    jdbc.update("insert into llm.notebook_key_preference (organization_id, course_cohort_id, student_id,"
        + " key_source, updated_at) values (?, ?, ?, ?, now()) on conflict (organization_id, course_cohort_id,"
        + " student_id) do update set key_source = excluded.key_source, updated_at = excluded.updated_at",
        organizationId, courseCohortId, studentId, source.name());
  }
}
