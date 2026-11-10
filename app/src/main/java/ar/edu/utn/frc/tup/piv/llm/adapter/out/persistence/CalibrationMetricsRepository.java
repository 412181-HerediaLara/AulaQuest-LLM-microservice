package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC repository for hierarchical calibration metrics. */
@Repository
public class CalibrationMetricsRepository implements CalibrationMetricsPort {
  /** JDBC access. */
  private final JdbcTemplate jdbcTemplate;

  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /**
   * @param jdbcParam JDBC access
   * @param organizationsParam organización del pedido
   */
  public CalibrationMetricsRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbcTemplate = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** @param metric metric to persist */
  @Override
  public void record(CalibrationMetric metric) {
    jdbcTemplate.update(
        "insert into llm.calibration_subcriterion_metrics"
            + "(calibration_run_id,golden_set_case_id,subcriterion_id,human_score,model_score,"
            + "absolute_error,threshold) values (?,?,?,?,?,?,?) on conflict"
            + " (calibration_run_id,golden_set_case_id,subcriterion_id) do update set"
            + " human_score=excluded.human_score,model_score=excluded.model_score,"
            + " absolute_error=excluded.absolute_error,threshold=excluded.threshold",
        metric.runId(),
        metric.caseId(),
        metric.subcriterionId(),
        metric.humanScore(),
        metric.modelScore(),
        metric.absoluteError(),
        metric.threshold());
  }

  /** @param runId calibration run @return metrics for the run */
  @Override
  public List<CalibrationMetric> findByRun(UUID runId) {
    return jdbcTemplate.query(
        "select calibration_run_id,golden_set_case_id,subcriterion_id,human_score,model_score,"
            + "absolute_error,threshold from llm.calibration_subcriterion_metrics"
            + " where calibration_run_id=? order by golden_set_case_id,subcriterion_id",
        (resultSet, rowNumber) ->
            new CalibrationMetric(
                resultSet.getObject("calibration_run_id", UUID.class),
                resultSet.getObject("golden_set_case_id", UUID.class),
                resultSet.getObject("subcriterion_id", UUID.class),
                resultSet.getBigDecimal("human_score"),
                resultSet.getBigDecimal("model_score"),
                resultSet.getBigDecimal("absolute_error"),
                resultSet.getBigDecimal("threshold")),
        runId);
  }

  /** @param runId calibration run
   * @return errors per dimension and case, in case order */
  @Override
  public List<CalibrationMetricsPort.DimensionError> findDimensionsByRun(UUID runId) {
    return jdbcTemplate.query(
        "select r.calibration_run_id,r.golden_set_case_id,e.key as dimension,"
            + "(g.reference_scores->>e.key)::numeric as human_score,"
            + "(r.model_scores->>e.key)::numeric as model_score,e.value::numeric as absolute_error"
            + " from llm.calibration_case_results r"
            + " join llm.golden_set_cases g on g.id=r.golden_set_case_id,"
            + " jsonb_each_text(r.dimension_errors) e"
            + " where r.calibration_run_id=? and g.reference_scores->>e.key is not null"
            + " and r.model_scores->>e.key is not null order by g.case_order,e.key",
        (resultSet, rowNumber) ->
            new CalibrationMetricsPort.DimensionError(
                resultSet.getObject("calibration_run_id", UUID.class),
                resultSet.getObject("golden_set_case_id", UUID.class),
                resultSet.getString("dimension"),
                resultSet.getBigDecimal("human_score"),
                resultSet.getBigDecimal("model_score"),
                resultSet.getBigDecimal("absolute_error")),
        runId);
  }

  /** @param runId calibration run @return whether it is an institutional run */
  @Override
  public boolean isPlatformRun(UUID runId) {
    return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
        "select exists(select 1 from llm.calibration_runs r where r.id=? and r.stage='PLATFORM' and "
            + "coalesce(r.organization_id,(select c.organization_id from llm.model_deployments d"
            + " join llm.provider_credentials c on c.id=d.credential_id where d.id=r.model_deployment_id))=?)",
        Boolean.class, runId, organizations.organizationFilter()));
  }

  /** @param courseId owning course @param runId calibration run @return whether owned */
  @Override
  public boolean belongsToCourse(UUID courseId, UUID runId) {
    return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
        "select exists(select 1 from llm.calibration_runs where id=? and course_id=?)",
        Boolean.class, runId, courseId));
  }
}
