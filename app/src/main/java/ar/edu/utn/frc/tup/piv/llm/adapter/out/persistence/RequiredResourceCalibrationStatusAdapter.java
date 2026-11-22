package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResourceState;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reads only calibration records owned by llm-service and maps them to the
 * contract states of Fase 6. */
@Repository
public class RequiredResourceCalibrationStatusAdapter implements RequiredResourceCalibrationPort {
  /** Access to the service-owned schema. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam service database */
  public RequiredResourceCalibrationStatusAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CalibrationStatus> status(RequiredResource resource) {
    if (resource.resourceType() == RequiredResource.ResourceType.COURSE) {
      return courseStatus(resource.courseCohortId());
    }
    return challengeStatus(resource.externalResourceId(), resource.courseCohortId());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CalibrationStatus> courseStatus(UUID courseCohortId) {
    return query(
        "select r.id, r.state::text from llm.active_calibrations a"
            + " join llm.calibration_runs r on r.id = a.calibration_run_id"
            + " where a.course_id = ?",
        courseCohortId);
  }

  /** {@inheritDoc}
   * The state comes from the run that governs the evaluation of the challenge
   * ({@link GoverningCalibrationQuery}); with none, from the course status. */
  @Override
  public Optional<CalibrationStatus> challengeStatus(UUID challengeId, UUID courseCohortId) {
    return GoverningCalibrationQuery.find(jdbc, challengeId, courseCohortId)
        .flatMap(
            governing ->
                governingRun(
                    "select r.id, r.state::text from llm.calibration_runs r where r.id = ?",
                    governing.frozen(),
                    governing.runId()))
        .or(() -> courseStatus(courseCohortId));
  }

  private Optional<CalibrationStatus> query(String sql, Object... args) {
    return governingRun(sql, false, args);
  }

  /** @param sql query returning run id and state
   * @param frozen the run governs because the challenge is frozen with it: an
   *     expired run is still the one evaluating it (D-11), so it counts as current
   * @param args query arguments
   * @return the contract status of the run, if any */
  private Optional<CalibrationStatus> governingRun(String sql, boolean frozen, Object... args) {
    return jdbc
        .query(
            sql,
            (rs, row) ->
                new CalibrationStatus(
                    contractState(rs.getString(2), frozen), rs.getObject(1, UUID.class)),
            args)
        .stream()
        .findFirst();
  }

  private static String contractState(String databaseState, boolean frozen) {
    return switch (databaseState) {
      case "PASSED" -> RequiredResourceState.ACTIVE.name();
      case "QUEUED", "RUNNING" -> RequiredResourceState.RUNNING.name();
      case "FAILED", "CANCELLED" -> RequiredResourceState.FAILED.name();
      default -> frozen && "EXPIRED".equals(databaseState)
          ? RequiredResourceState.ACTIVE.name()
          : RequiredResourceState.NO_CALIBRATION.name();
    };
  }
}
