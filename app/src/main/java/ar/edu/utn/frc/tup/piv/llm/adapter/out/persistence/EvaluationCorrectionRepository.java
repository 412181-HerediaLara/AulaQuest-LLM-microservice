package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Correcciones docentes de evaluaciones publicadas, append-only (US #4424). */
@Repository
public class EvaluationCorrectionRepository implements EvaluationCorrectionPort {
  /** Candado de la evaluación; no dispara el trigger de solo inserción. */
  private static final String LOCK_SQL =
      "select id from llm.published_evaluations where id = ? and organization_id = ? for update";

  /** Inserta la corrección; una apelación ya resuelta no inserta nada.
   * Usa el reloj de la base y no el inicio de la transacción, para ordenar
   * las correcciones concurrentes como tomaron el candado. */
  private static final String INSERT_SQL =
      "insert into llm.evaluation_corrections (id, evaluation_id, appeal_id, attempt_id,"
          + " course_cohort_id, teacher_id, origin, outcome, previous_score, new_score,"
          + " previous_dimensions, new_dimensions, reason, created_at)"
          + " select ?, p.id, ?, ?, p.course_cohort_id, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?,"
          + " clock_timestamp() from llm.published_evaluations p"
          + " where p.id = ? and p.organization_id = ? and p.attempt_id = ?"
          + " and p.course_cohort_id = ? and p.learner_id = ?"
          + " on conflict (appeal_id) where appeal_id is not null do nothing";

  /** Columnas de una corrección junto con el alumno de su evaluación. */
  private static final String SELECT =
      "select c.id, c.evaluation_id, c.appeal_id, c.attempt_id, c.course_cohort_id,"
          + " p.learner_id, c.teacher_id, c.origin, c.outcome, c.previous_score, c.new_score,"
          + " c.previous_dimensions::text as previous_dimensions,"
          + " c.new_dimensions::text as new_dimensions, c.reason, c.created_at"
          + " from llm.evaluation_corrections c"
          + " join llm.published_evaluations p on p.id = c.evaluation_id"
          + " where c.evaluation_id = ? and p.organization_id = ?";

  /** Nota de la última corrección que cambió la nota. */
  private static final String CURRENT_SCORE =
      "select c.new_score from llm.evaluation_corrections c"
          + " join llm.published_evaluations p on p.id = c.evaluation_id"
          + " where c.evaluation_id = ? and p.organization_id = ?"
          + " and c.outcome = 'CORRECTED' order by c.created_at desc, c.id desc limit 1";

  /** Clave de la dimensión dentro del JSON guardado. */
  private static final String KEY = "key";

  /** Puntaje de la dimensión dentro del JSON guardado. */
  private static final String SCORE = "score";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Contexto de organización validado para la operación. */
  private final OrganizationScopeContext organizationScope;

  /** Serializa y lee las dimensiones guardadas como JSON. */
  private final ObjectMapper mapper;

  /** @param jdbcParam acceso JDBC
   * @param mapperParam lector y escritor de JSON */
  public EvaluationCorrectionRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this(jdbcParam, mapperParam, new OrganizationScopeContext("off"));
  }

  /** @param jdbcParam acceso JDBC
   * @param mapperParam lector y escritor de JSON
   * @param organizationScopeParam contexto de organización de la operación */
  @Autowired
  public EvaluationCorrectionRepository(
      JdbcTemplate jdbcParam,
      ObjectMapper mapperParam,
      OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.organizationScope = organizationScopeParam;
  }

  /** {@inheritDoc} */
  @Override
  public void lock(UUID evaluationId) {
    jdbc.query(
        LOCK_SQL,
        (rs, row) -> rs.getObject(1),
        evaluationId,
        organizationScope.requireOrganizationId());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<EvaluationCorrection> insert(EvaluationCorrection correction) {
    var target = correction.target();
    var decision = correction.decision();
    int inserted =
        jdbc.update(
            INSERT_SQL,
            correction.id(),
            decision.appealId(),
            target.attemptId(),
            decision.teacherId(),
            decision.origin().name(),
            decision.outcome().name(),
            correction.previous().score(),
            correction.next().score(),
            toJson(correction.previous().dimensions()),
            toJson(correction.next().dimensions()),
            decision.reason(),
            target.evaluationId(),
            organizationScope.requireOrganizationId(),
            target.attemptId(),
            target.courseCohortId(),
            target.learnerId());
    if (inserted == 0) {
      return Optional.empty();
    }
    return findAll(target.evaluationId()).stream()
        .filter(found -> found.id().equals(correction.id()))
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<EvaluationCorrection> findLatest(UUID evaluationId) {
    return jdbc
        .query(
            SELECT + " order by c.created_at desc, c.id desc limit 1",
            (rs, row) -> map(rs),
            evaluationId,
            organizationScope.requireOrganizationId())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<EvaluationCorrection> findAll(UUID evaluationId) {
    return jdbc.query(
        SELECT + " order by c.created_at, c.id",
        (rs, row) -> map(rs),
        evaluationId,
        organizationScope.requireOrganizationId());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Integer> findCurrentScore(UUID evaluationId) {
    return jdbc.query(
            CURRENT_SCORE,
            (rs, row) -> rs.getInt(1),
            evaluationId,
            organizationScope.requireOrganizationId())
        .stream()
        .findFirst();
  }

  private EvaluationCorrection map(ResultSet rs) throws SQLException {
    return new EvaluationCorrection(
        rs.getObject("id", UUID.class),
        new EvaluationCorrection.Target(
            rs.getObject("evaluation_id", UUID.class),
            rs.getObject("attempt_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("learner_id", UUID.class)),
        new EvaluationCorrection.Decision(
            rs.getObject("appeal_id", UUID.class),
            rs.getObject("teacher_id", UUID.class),
            CorrectionOrigin.valueOf(rs.getString("origin")),
            CorrectionOutcome.valueOf(rs.getString("outcome")),
            rs.getString("reason")),
        new ScoreSnapshot(rs.getInt("previous_score"), fromJson(rs.getString("previous_dimensions"))),
        new ScoreSnapshot(rs.getInt("new_score"), fromJson(rs.getString("new_dimensions"))),
        rs.getTimestamp("created_at").toInstant());
  }

  private String toJson(Map<String, Integer> dimensions) {
    ArrayNode array = mapper.createArrayNode();
    dimensions.forEach((key, score) -> array.addObject().put(KEY, key).put(SCORE, score));
    try {
      return mapper.writeValueAsString(array);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudieron serializar las dimensiones", e);
    }
  }

  private Map<String, Integer> fromJson(String json) {
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    try {
      for (JsonNode item : mapper.readTree(json)) {
        dimensions.put(item.get(KEY).asText(), item.get(SCORE).asInt());
      }
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Dimensiones guardadas ilegibles", e);
    }
    return dimensions;
  }
}
