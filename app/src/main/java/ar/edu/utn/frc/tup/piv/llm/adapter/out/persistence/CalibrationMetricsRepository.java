package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC repository for hierarchical calibration metrics. */
@Repository
public class CalibrationMetricsRepository implements CalibrationMetricsPort {
  /** Lector de las repeticiones guardadas. */
  private static final ObjectMapper JSON = new ObjectMapper();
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
            + "(r.model_scores->>e.key)::numeric as model_score,e.value::numeric as absolute_error,"
            + "r.repetition_scores::text as repetition_scores,"
            + "(r.output_artifact->'team')::text as team"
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
                resultSet.getBigDecimal("absolute_error"),
                readRepetitions(resultSet.getString("repetition_scores")),
                readTeam(resultSet.getString("team"), resultSet.getString("dimension"))),
        runId);
  }

  // Lo que el equipo leyó en esa dimensión; nulo si el caso no usó equipo.
  private static ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome readTeam(
      String stored, String dimension) {
    if (stored == null) {
      return null;
    }
    try {
      for (JsonNode node : JSON.readTree(stored).path("outcomes")) {
        if (dimension.equals(node.path("dimension").asText())) {
          return JSON.treeToValue(node,
              ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome.class);
        }
      }
      return null;
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("team inválido", e);
    }
  }

  /** @param runId corrida de calibración
   * @return el equipo que certificó la corrida; vacío si no usó equipo */
  @Override
  public java.util.Optional<ar.edu.utn.frc.tup.piv.llm.domain.calibration.TeamSummary> findTeam(UUID runId) {
    return jdbcTemplate.query("select (r.inference_policy->'team')::text as team, d.model_id as model "
        + "from llm.calibration_runs r left join llm.model_deployments d on d.id=r.model_deployment_id "
        + "where r.id=? and r.inference_policy->'team' is not null", (rs, row) -> teamSummary(rs.getString("team"),
            rs.getString("model")), runId).stream().findFirst();
  }

  /** @param runId corrida de calibración
   * @return el efecto sin los casos de origen de las reglas nuevas; vacío si no se midió */
  @Override
  public java.util.Optional<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Result> findNewCasesEffect(
      UUID runId) {
    return jdbcTemplate.query("select (inference_policy->'effect'->'newCases')::text as effect"
        + " from llm.calibration_runs where id=? and inference_policy->'effect'->'newCases' is not null",
        (rs, row) -> CalibrationEffectRepository.readEffect(rs.getString("effect")), runId).stream()
        .filter(java.util.Objects::nonNull).findFirst();
  }

  /** @param runId corrida de calibración
   * @return el efecto del paquete docente medido en la corrida; vacío si no se midió */
  @Override
  public java.util.Optional<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Result> findEffect(UUID runId) {
    return jdbcTemplate.query("select (inference_policy->'effect')::text as effect from llm.calibration_runs"
        + " where id=? and inference_policy->'effect' is not null",
        (rs, row) -> CalibrationEffectRepository.readEffect(rs.getString("effect")), runId).stream()
        .filter(java.util.Objects::nonNull).findFirst();
  }

  private static ar.edu.utn.frc.tup.piv.llm.domain.calibration.TeamSummary teamSummary(String stored, String modelA) {
    try {
      JsonNode team = JSON.readTree(stored);
      Map<String, String> models = new LinkedHashMap<>();
      if (modelA != null) {
        models.put("a", modelA);
      }
      team.path("members").fields().forEachRemaining(member -> {
        String model = member.getValue().path("model").asText(null);
        if (model != null) {
          models.put(member.getKey(), model);
        }
      });
      List<String> missing = new ArrayList<>();
      team.path("missing").forEach(node -> missing.add(node.asText()));
      return new ar.edu.utn.frc.tup.piv.llm.domain.calibration.TeamSummary(team.path("complete").asBoolean(),
          missing, team.path("doubtfulCases").asInt(), models);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("team inválido", e);
    }
  }

  private static List<Map<String, Integer>> readRepetitions(String value) {
    if (value == null) {
      return List.of();
    }
    try {
      List<Map<String, Integer>> repetitions = new ArrayList<>();
      for (JsonNode node : JSON.readTree(value)) {
        repetitions.add(readScores(node));
      }
      return repetitions;
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("repetition_scores inválido", e);
    }
  }

  private static Map<String, Integer> readScores(JsonNode node) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    node.fields().forEachRemaining(field -> scores.put(field.getKey(), field.getValue().asInt()));
    return scores;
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
