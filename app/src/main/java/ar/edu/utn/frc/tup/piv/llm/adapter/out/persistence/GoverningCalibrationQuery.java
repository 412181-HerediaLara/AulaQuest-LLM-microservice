package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Elige la corrida que rige la evaluación de un desafío: su asignación, si
 * está aprobada o congelada (aunque venza); si no, la activa del curso.
 * Rúbrica, instrucciones y skills salen de ella, y es la que se congela.
 * Nunca cae a la institucional: eso lo decide quien llama. */
final class GoverningCalibrationQuery {
  /** Estado de una calibración aprobada. */
  private static final String PASSED = "PASSED";
  /** Columna de la marca de instrucciones docentes. */
  private static final String TEACHER_PROMPT_COLUMN = "teacher_prompt_calibrated";
  /** Columnas de la corrida que interesan a quien evalúa. */
  private static final String RUN_COLUMNS = "r.id, r.rubric_version_id, r.teacher_prompt_calibrated,"
      + " r.profile_snapshot_id is not null as has_profile,"
      + " (r.inference_policy -> 'profile')::text as evaluation_profile";
  /** Columna que dice si el desafío está congelado con la corrida. */
  private static final String FROZEN_COLUMN = "frozen";
  /** Columna con el perfil de evaluación guardado en la corrida, como JSON. */
  private static final String EVALUATION_PROFILE_COLUMN = "evaluation_profile";

  private GoverningCalibrationQuery() { }

  /** @param jdbc acceso a la base del servicio
   * @param challengeId desafío del intento, o null si es de curso
   * @param courseCohortId curso/cohorte del intento
   * @return la corrida que rige, o vacío si el curso no tiene calibración */
  static Optional<Governing> find(JdbcTemplate jdbc, UUID challengeId, UUID courseCohortId) {
    if (challengeId != null) {
      Optional<Governing> assigned = jdbc.query(
          "select " + RUN_COLUMNS + ", a.locked_at is not null as frozen"
              + " from llm.challenge_calibration_assignments a"
              + " join llm.calibration_runs r on r.id = a.calibration_run_id"
              + " where a.challenge_id = ? and a.course_id = ?"
              + " and (r.state::text = ? or a.locked_at is not null)",
          (rs, row) -> new Governing(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
              rs.getBoolean(TEACHER_PROMPT_COLUMN), rs.getBoolean("has_profile"),
              rs.getBoolean(FROZEN_COLUMN), rs.getString(EVALUATION_PROFILE_COLUMN)),
          challengeId, courseCohortId, PASSED).stream().findFirst();
      if (assigned.isPresent()) {
        return assigned;
      }
    }
    return jdbc.query(
        "select " + RUN_COLUMNS + " from llm.active_calibrations a"
            + " join llm.calibration_runs r on r.id = a.calibration_run_id"
            + " where a.course_id = ? and r.state::text = ?",
        (rs, row) -> new Governing(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
            rs.getBoolean(TEACHER_PROMPT_COLUMN), rs.getBoolean("has_profile"), false,
            rs.getString(EVALUATION_PROFILE_COLUMN)),
        courseCohortId, PASSED).stream().findFirst();
  }

  // Componentes: corrida que rige, su rúbrica, si se calibró con las
  // instrucciones docentes, si tiene la foto de skills, si rige porque el
  // desafío está congelado con ella y el JSON de inference_policy.profile
  // (nulo si no lo guardó). `//` y no Javadoc: PMD CommentSize.
  record Governing(UUID runId, UUID rubricVersionId, boolean teacherPrompt, boolean hasProfile,
      boolean frozen, String evaluationProfile) { }
}
