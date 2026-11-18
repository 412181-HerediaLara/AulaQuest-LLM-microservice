package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Corridas propias de cada desafío ({@code challenge_subcalibration_runs}):
 * cuál rige y a qué desafío pertenece. */
@Repository
public class ChallengeSubcalibrationRepository implements ChallengeSubcalibrationPort {
  /** Acceso al esquema propio del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam base de datos del servicio */
  public ChallengeSubcalibrationRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> activeCourseRun(UUID courseId) {
    return jdbc.query(
            "select a.calibration_run_id from llm.active_calibrations a join llm.calibration_runs r"
                + " on r.id = a.calibration_run_id where a.course_id = ? and r.state = 'PASSED'",
            (rs, row) -> rs.getObject(1, UUID.class), courseId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> challengeOfRun(UUID runId) {
    return jdbc.query(
            "select challenge_id from llm.challenge_subcalibration_runs where calibration_run_id = ?",
            (rs, row) -> rs.getObject(1, UUID.class), runId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void markPassed(UUID runId) {
    jdbc.update("update llm.challenge_subcalibration_runs set state = 'PASSED' where calibration_run_id = ?",
        runId);
  }

  /** {@inheritDoc} */
  @Override
  public boolean govern(UUID courseId, UUID challengeId, UUID runId) {
    // Una vez calificado el primer intento la asignación queda fija (D-11): ni
    // la calibración propia ni volver a heredar la cambian.
    return jdbc.update(
            "insert into llm.challenge_calibration_assignments (challenge_id, course_id,"
                + " calibration_run_id) values (?, ?, ?) on conflict (challenge_id) do update"
                + " set calibration_run_id = excluded.calibration_run_id, assigned_at = now(),"
                + " revision = llm.challenge_calibration_assignments.revision + 1"
                + " where llm.challenge_calibration_assignments.locked_at is null"
                + " and llm.challenge_calibration_assignments.course_id = excluded.course_id",
            challengeId, courseId, runId)
        == 1;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isFrozen(UUID courseId, UUID challengeId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists (select 1 from llm.challenge_calibration_assignments where challenge_id = ?"
            + " and course_id = ? and locked_at is not null)",
        Boolean.class, challengeId, courseId));
  }

  /** {@inheritDoc} */
  @Override
  public void activeSlot(UUID courseId, UUID challengeId, UUID runId) {
    jdbc.update(
        "update llm.challenge_subcalibration_runs set active_slot = false where course_id = ?"
            + " and challenge_id = ? and active_slot",
        courseId, challengeId);
    if (runId != null) {
      jdbc.update(
          "update llm.challenge_subcalibration_runs set active_slot = true, state = 'PASSED'"
              + " where course_id = ? and challenge_id = ? and calibration_run_id = ?",
          courseId, challengeId, runId);
    }
  }
}
