package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ApprovedEvaluatorPromptPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Instrucciones docentes con que se corrige un intento: las mismas que lee
 * la calibración (prompt detallado aprobado o, si no hay, el prompt crudo),
 * para que se corrija con lo que se calibró. */
@Repository
public class JdbcEvaluatorTeacherPromptStore implements ApprovedEvaluatorPromptPort {
  /** Misma precedencia que {@code CalibrationRunRepository.execution}. */
  private static final String SQL = "select coalesce(detailed_prompt, user_prompt) as prompt"
      + " from llm.rubric_version_v2 where id = ?";

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base propia del servicio */
  public JdbcEvaluatorTeacherPromptStore(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<String> approvedPromptOf(UUID rubricVersionId) {
    return jdbc.query(SQL, (rs, row) -> rs.getString("prompt"), rubricVersionId).stream()
        .filter(prompt -> prompt != null && !prompt.isBlank())
        .findFirst();
  }
}
