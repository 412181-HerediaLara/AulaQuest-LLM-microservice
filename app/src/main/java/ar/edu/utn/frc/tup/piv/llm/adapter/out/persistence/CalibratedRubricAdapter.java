package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lee la rúbrica de la calibración vigente: la asignada al desafío y, si no
 * hay, la activa del curso. */
@Repository
public class CalibratedRubricAdapter implements CalibratedRubricPort {
  /** Estado de una calibración aprobada. */
  private static final String PASSED = "PASSED";
  /** Marca de la corrida calibrada con las instrucciones docentes. */
  private static final String TEACHER_PROMPT_COLUMN = "teacher_prompt_calibrated";
  /** Acceso al esquema propio del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam base de datos del servicio */
  public CalibratedRubricAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> rubricVersionOf(UUID challengeId, UUID courseCohortId) {
    return current(challengeId, courseCohortId).map(Run::rubricVersionId);
  }

  /** {@inheritDoc} */
  @Override
  public boolean usesTeacherPrompt(UUID challengeId, UUID courseCohortId) {
    return current(challengeId, courseCohortId).map(Run::teacherPrompt).orElse(false);
  }

  private Optional<Run> current(UUID challengeId, UUID courseCohortId) {
    if (challengeId != null) {
      // Una asignación manda sobre la del curso: si no está aprobada no se cae
      // a la del curso, que cambiaría la rúbrica con la que se calificó al
      // resto.
      var assigned =
          jdbc.query(
              "select r.state::text, r.rubric_version_id, r.teacher_prompt_calibrated"
                  + " from llm.challenge_calibration_assignments a"
                  + " join llm.calibration_runs r on r.id = a.calibration_run_id"
                  + " where a.challenge_id = ? and a.course_id = ?",
              (rs, row) ->
                  PASSED.equals(rs.getString(1))
                      ? Optional.of(new Run(rs.getObject(2, UUID.class), rs.getBoolean(TEACHER_PROMPT_COLUMN)))
                      : Optional.<Run>empty(),
              challengeId,
              courseCohortId);
      if (!assigned.isEmpty()) {
        return assigned.get(0);
      }
    }
    return jdbc
        .query(
            "select r.rubric_version_id, r.teacher_prompt_calibrated"
                + " from llm.active_calibrations a"
                + " join llm.calibration_runs r on r.id = a.calibration_run_id"
                + " where a.course_id = ? and r.state::text = ?",
            (rs, row) -> new Run(rs.getObject(1, UUID.class), rs.getBoolean(TEACHER_PROMPT_COLUMN)),
            courseCohortId,
            PASSED)
        .stream()
        .findFirst();
  }

  /** @param rubricVersionId rúbrica de la corrida vigente
   * @param teacherPrompt si se calibró con las instrucciones docentes */
  private record Run(UUID rubricVersionId, boolean teacherPrompt) { }
}
