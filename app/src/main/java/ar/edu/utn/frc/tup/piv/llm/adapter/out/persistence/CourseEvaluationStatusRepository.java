package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ChallengeAssignment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluationStatusPort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read models for the teacher's course-scoped evaluator overview. */
@Repository
public class CourseEvaluationStatusRepository implements CourseEvaluationStatusPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /**
   * @param jdbcParam plantilla JDBC del datasource propio del servicio.
   */
  public CourseEvaluationStatusRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /**
   * Consulta la calibración actualmente activa de un curso.
   *
   * @param courseId curso a consultar.
   * @return la calibración activa, si existe.
   */
  @Override
  public Optional<ActiveCalibration> activeCalibration(UUID courseId) {
    return jdbc
        .query(
            "select course_id, calibration_run_id, activated_at from llm.active_calibrations where"
                + " course_id = ?",
            (rs, row) ->
                new ActiveCalibration(
                    rs.getObject("course_id", UUID.class),
                    rs.getObject("calibration_run_id", UUID.class),
                    rs.getObject("activated_at", OffsetDateTime.class)),
            courseId)
        .stream()
        .findFirst();
  }

  /**
   * Lista las asignaciones de calibración por desafío de un curso.
   *
   * @param courseId curso a consultar.
   * @return las asignaciones del curso, más recientes primero.
   */
  @Override
  public List<ChallengeAssignment> assignments(UUID courseId) {
    return jdbc.query(
        "select challenge_id, calibration_run_id, locked_at from"
            + " llm.challenge_calibration_assignments where course_id = ? order by assigned_at"
            + " desc",
        (rs, row) ->
            new ChallengeAssignment(
                rs.getObject("challenge_id", UUID.class),
                rs.getObject("calibration_run_id", UUID.class),
                rs.getObject("locked_at", OffsetDateTime.class)),
        courseId);
  }
}
