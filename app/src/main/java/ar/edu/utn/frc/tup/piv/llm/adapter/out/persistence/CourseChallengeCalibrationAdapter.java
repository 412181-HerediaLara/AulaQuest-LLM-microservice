package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseChallengeCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseChallengeCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeGoverning;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lee qué calibración rige a cada desafío del curso, con la regla de
 * {@link GoverningCalibrationQuery}, la misma de la evaluación. */
@Repository
public class CourseChallengeCalibrationAdapter implements CourseChallengeCalibrationPort {
  /** Desafíos registrados y activos, más los sin registro con calibración. */
  private static final String CHALLENGES = """
      select r.external_resource_id as challenge_id
        from llm.calibration_required_resources r
       where r.course_cohort_id = ? and r.resource_type = 'CHALLENGE' and r.source_active
      union
      select x.challenge_id
        from (select challenge_id from llm.challenge_calibration_assignments where course_id = ?
              union
              select challenge_id from llm.challenge_subcalibration_runs where course_id = ?) x
       where not exists (select 1 from llm.calibration_required_resources r
                          where r.course_cohort_id = ? and r.resource_type = 'CHALLENGE'
                            and r.external_resource_id = x.challenge_id)
      order by challenge_id""";

  /** Acceso al esquema propio del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam base de datos del servicio */
  public CourseChallengeCalibrationAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<CourseChallengeCalibration> byCourse(UUID courseId) {
    List<UUID> challenges = jdbc.query(CHALLENGES, (rs, row) -> rs.getObject(1, UUID.class),
        courseId, courseId, courseId, courseId);
    if (challenges.isEmpty()) {
      return List.of();
    }
    Optional<Instant> courseActivatedAt = jdbc.query(
        "select a.activated_at from llm.active_calibrations a join llm.calibration_runs r"
            + " on r.id = a.calibration_run_id where a.course_id = ? and r.state::text = 'PASSED'",
        (rs, row) -> instant(rs.getTimestamp(1)), courseId).stream().findFirst();
    return challenges.stream().map(challenge -> read(courseId, challenge, courseActivatedAt)).toList();
  }

  private CourseChallengeCalibration read(UUID courseId, UUID challengeId, Optional<Instant> courseActivatedAt) {
    var governing = GoverningCalibrationQuery.find(jdbc, challengeId, courseId);
    if (governing.isEmpty()) {
      return new CourseChallengeCalibration(challengeId, ChallengeGoverning.INHERITS, null, null, null, false);
    }
    UUID runId = governing.get().runId();
    String state = jdbc.queryForObject("select state::text from llm.calibration_runs where id = ?",
        String.class, runId);
    Boolean own = jdbc.queryForObject(
        "select exists(select 1 from llm.challenge_subcalibration_runs where challenge_id = ?"
            + " and calibration_run_id = ?)", Boolean.class, challengeId, runId);
    var assignment = jdbc.query(
        "select assigned_at, locked_at from llm.challenge_calibration_assignments"
            + " where challenge_id = ? and course_id = ?",
        (rs, row) -> new Assignment(instant(rs.getTimestamp(1)), instant(rs.getTimestamp(2))),
        challengeId, courseId).stream().findFirst();
    ChallengeGoverning kind = governing.get().frozen() ? ChallengeGoverning.FROZEN
        : Boolean.TRUE.equals(own) ? ChallengeGoverning.OWN : ChallengeGoverning.INHERITS;
    Instant frozenAt = kind == ChallengeGoverning.FROZEN ? assignment.map(Assignment::lockedAt).orElse(null) : null;
    boolean newer = kind != ChallengeGoverning.INHERITS
        && courseActivatedAt.isPresent()
        && assignment.map(a -> courseActivatedAt.get().isAfter(a.assignedAt())).orElse(false);
    return new CourseChallengeCalibration(challengeId, kind, runId, state, frozenAt, newer);
  }

  private static Instant instant(Timestamp value) {
    return value == null ? null : value.toInstant();
  }

  /** @param assignedAt desde cuándo rige la corrida asignada
   * @param lockedAt cuándo se congeló, si se congeló */
  private record Assignment(Instant assignedAt, Instant lockedAt) { }
}
