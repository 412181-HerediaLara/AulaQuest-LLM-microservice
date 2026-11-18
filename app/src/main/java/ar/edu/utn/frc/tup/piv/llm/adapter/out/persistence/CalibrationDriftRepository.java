package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Estado y ventana de la deriva del evaluador por corrida (V3). */
@Repository
public class CalibrationDriftRepository implements CalibrationDriftPort {
  /** Forma de las dimensiones guardadas. */
  private static final TypeReference<Map<String, Integer>> SCORE_MAP = new TypeReference<>() { };

  /** Corrida y organización de una evaluación publicada. */
  private static final String RUN_OF =
      "select calibration_run_id, course_cohort_id, organization_id from llm.published_evaluations"
          + " where id = ? and calibration_run_id is not null and organization_id is not null";

  /** Crea el estado de la corrida la primera vez. */
  private static final String ENSURE_STATE =
      "insert into llm.calibration_drift_state (calibration_run_id, course_cohort_id, organization_id)"
          + " values (?, ?, ?) on conflict (calibration_run_id) do nothing";

  /** Toma el estado con candado hasta el fin de la transacción. */
  private static final String LOCK_STATE =
      "select alerted, emissions from llm.calibration_drift_state where calibration_run_id = ? for update";

  /** Últimas correcciones de la corrida con la nota original de la IA. */
  private static final String RECENT_SQL =
      "select c.outcome, p.score as ai_final, c.new_score, c.new_dimensions::text as new_dimensions,"
          + " (select coalesce(jsonb_object_agg(d.dimension_key, d.score), '{}'::jsonb)::text"
          + "    from llm.published_evaluation_dimensions d where d.evaluation_id = p.id) as ai_dimensions"
          + " from llm.evaluation_corrections c join llm.published_evaluations p on p.id = c.evaluation_id"
          + " where p.calibration_run_id = ? and p.course_cohort_id = ?"
          + " order by c.created_at desc, c.id desc limit ?";

  /** Guarda el estado tras medir. */
  private static final String SAVE_SQL =
      "update llm.calibration_drift_state set alerted = ?, emissions = ?, sample_count = ?,"
          + " alerted_at = case when ? then now() else alerted_at end, updated_at = now()"
          + " where calibration_run_id = ?";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Lector de las dimensiones guardadas. */
  private final ObjectMapper mapper;

  /** @param jdbcParam acceso JDBC
   * @param mapperParam lector de JSON */
  public CalibrationDriftRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<RunContext> runOf(UUID evaluationId) {
    return jdbc.query(RUN_OF,
            (rs, row) -> new RunContext(rs.getObject("calibration_run_id", UUID.class),
                rs.getObject("course_cohort_id", UUID.class), rs.getObject("organization_id", UUID.class)),
            evaluationId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public DriftState lockState(RunContext run) {
    jdbc.update(ENSURE_STATE, run.runId(), run.courseId(), run.organizationId());
    return jdbc.queryForObject(LOCK_STATE,
        (rs, row) -> new DriftState(rs.getBoolean("alerted"), rs.getInt("emissions")), run.runId());
  }

  /** {@inheritDoc} */
  @Override
  public List<Observation> recent(UUID runId, UUID courseId, int limit) {
    return jdbc.query(RECENT_SQL, (rs, row) -> observation(rs), runId, courseId, limit);
  }

  /** {@inheritDoc} */
  @Override
  public void save(UUID runId, DriftState state, int sampleCount) {
    jdbc.update(SAVE_SQL, state.alerted(), state.emissions(), sampleCount, state.alerted(), runId);
  }

  private Observation observation(ResultSet rs) throws SQLException {
    return new Observation(
        "UPHELD".equals(rs.getString("outcome")),
        rs.getInt("ai_final"),
        scores(rs.getString("ai_dimensions")),
        rs.getInt("new_score"),
        teacherScores(rs.getString("new_dimensions")));
  }

  private Map<String, Integer> scores(String json) {
    try {
      return mapper.readValue(json, SCORE_MAP);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Dimensiones guardadas ilegibles", e);
    }
  }

  /** Las dimensiones del docente se guardan como [{key, score}].
   * @param json dimensiones guardadas
   * @return puntaje por dimensión */
  private Map<String, Integer> teacherScores(String json) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    try {
      for (JsonNode item : mapper.readTree(json)) {
        scores.put(item.get("key").asText(), item.get("score").asInt());
      }
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Dimensiones guardadas ilegibles", e);
    }
    return scores;
  }
}
