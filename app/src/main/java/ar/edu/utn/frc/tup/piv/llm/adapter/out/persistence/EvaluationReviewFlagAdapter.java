package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Guarda la marca de revisión en {@code llm.evaluation_review_flags} (V81),
 * que es append-only: una fila por intento y la primera es la que queda. */
@Repository
public class EvaluationReviewFlagAdapter implements EvaluationReviewFlagPort {
  /** Las señales viajan como texto separado por comas: son nombres fijos. */
  private static final String INSERT =
      "insert into llm.evaluation_review_flags (attempt_id, course_cohort_id, signals)"
          + " values (?, ?, string_to_array(?, ',')) on conflict (attempt_id) do nothing";

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource */
  public EvaluationReviewFlagAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param attemptId intento marcado
   * @param courseCohortId cohorte del intento
   * @param signals nombres de las señales detectadas; nunca vacío */
  @Override
  public void flag(UUID attemptId, UUID courseCohortId, List<String> signals) {
    jdbc.update(INSERT, attemptId, courseCohortId, String.join(",", signals));
  }
}
