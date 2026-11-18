package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationExpirationPort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Adapts calibration expiration queries to the application port. */
@Component
public final class CalibrationExpirationAdapter implements CalibrationExpirationPort {
  /** Acceso JDBC de solo lectura y expiración de corridas. */
  private final JdbcTemplate jdbc;
  /** Repositorio de corridas de calibración. */
  private final CalibrationRunRepository runs;

  /** @param jdbcParam plantilla JDBC del datasource
   * @param runsParam repositorio de corridas de calibración */
  public CalibrationExpirationAdapter(
      JdbcTemplate jdbcParam, CalibrationRunRepository runsParam) {
    this.jdbc = jdbcParam;
    this.runs = runsParam;
  }

  @Override
  public List<UUID> byRubricFamily(UUID familyId) {
    return jdbc.queryForList("""
        select r.id from llm.calibration_runs r
        join llm.active_calibrations a on a.calibration_run_id = r.id
        join llm.rubric_version_v2 v on v.id = r.rubric_version_id
        where v.family_id = ? and r.state = 'PASSED'
        union
        select r.id from llm.calibration_runs r
        join llm.rubric_version_v2 v on v.id = r.rubric_version_id
        where v.family_id = ? and r.stage = 'PLATFORM' and r.state = 'PASSED'
        """, UUID.class, familyId, familyId);
  }

  @Override
  public List<UUID> byGoldenSetFamily(UUID familyId) {
    return jdbc.queryForList("""
        select r.id from llm.calibration_runs r
        join llm.active_calibrations a on a.calibration_run_id = r.id
        join llm.golden_set_versions v on v.id = r.golden_set_version_id
        where v.family_id = ? and r.state = 'PASSED'
        union
        select r.id from llm.calibration_runs r
        join llm.golden_set_versions v on v.id = r.golden_set_version_id
        where v.family_id = ? and r.stage = 'PLATFORM' and r.state = 'PASSED'
        """, UUID.class, familyId, familyId);
  }

  @Override
  public List<UUID> activeByCourse(UUID courseId) {
    return jdbc.queryForList("""
        select r.id from llm.calibration_runs r
        join llm.active_calibrations a on a.calibration_run_id = r.id
        where a.course_id = ? and r.state = 'PASSED'
        """, UUID.class, courseId);
  }

  @Override
  public void expire(UUID runId, String reason) {
    runs.expire(runId, reason);
  }

  @Override
  public Optional<String> stage(UUID runId) {
    return runs.byId(runId).map(CalibrationRunRepository.Run::stage);
  }

  @Override
  public UUID activeCourse(UUID runId) {
    return jdbc.queryForList(
        "select course_id from llm.active_calibrations where calibration_run_id = ?",
        UUID.class, runId).stream().findFirst().orElse(null);
  }

  @Override
  public UUID activeActivation(UUID courseId, UUID runId) {
    return jdbc.queryForObject("select activation_id from llm.active_calibrations "
        + "where course_id=? and calibration_run_id=?", UUID.class, courseId, runId);
  }

  @Override
  public boolean isPassed(UUID runId) {
    return runs.byId(runId).map(run -> "PASSED".equals(run.state())).orElse(false);
  }

  @Override
  public Optional<ChallengeRun> challengeRun(UUID runId) {
    return jdbc.query("select course_id, challenge_id from llm.challenge_subcalibration_runs "
        + "where calibration_run_id = ?", (rs, row) -> new ChallengeRun(
            rs.getObject("course_id", UUID.class), rs.getObject("challenge_id", UUID.class)), runId)
        .stream().findFirst();
  }

  @Override
  public void releaseChallengeSlot(UUID runId) {
    jdbc.update("update llm.challenge_subcalibration_runs set active_slot = false, state = 'EXPIRED' "
        + "where calibration_run_id = ?", runId);
  }
}
