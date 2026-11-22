package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDoubtView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Dudas de la IA sobre una nota (evaluador sostenible, R1). Resolver es un
 * UPDATE condicionado a que siga abierta: con dos resolutores, un ganador. */
@Repository
public class EvaluationDoubtRepository implements EvaluationDoubtPort {
  /** Forma de las repeticiones guardadas en JSONB. */
  private static final TypeReference<List<Map<String, Object>>> REPETITIONS_TYPE =
      new TypeReference<>() { };

  /** Forma de la evidencia del equipo guardada en JSONB. */
  private static final TypeReference<Map<String, Object>> TEAM_TYPE = new TypeReference<>() { };

  /** Inserta la duda solo si la evaluación existe en la misma organización. */
  private static final String INSERT_SQL =
      """
      INSERT INTO llm.evaluation_doubts (
        attempt_id, evaluation_id, organization_id, course_cohort_id, challenge_id,
        calibration_run_id, state, repetitions, disagreeing_dimensions, release_due_at,
        resolved_at, resolved_by, correction_id, created_at, team)
      SELECT ?, p.id, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?::jsonb
      FROM llm.published_evaluations p
      WHERE p.id = ? AND p.organization_id = ?
      ON CONFLICT DO NOTHING
      """;

  /** Columnas de una duda, con las repeticiones como texto. */
  private static final String COLUMNS =
      "attempt_id, evaluation_id, organization_id, course_cohort_id, challenge_id,"
          + " calibration_run_id, state, repetitions::text AS repetitions,"
          + " disagreeing_dimensions, release_due_at, resolved_at, resolved_by, correction_id,"
          + " created_at, team::text AS team";

  /** Lectura de las dudas con todas sus columnas. */
  private static final String SELECT_DOUBTS =
      "SELECT " + COLUMNS + " FROM llm.evaluation_doubts";

  /** Duda de un intento dentro de la organización activa. */
  private static final String SELECT_BY_ATTEMPT =
      SELECT_DOUBTS + " WHERE attempt_id = ? AND organization_id = ?";

  /** La misma lectura, con el lock de fila. */
  private static final String LOCK_BY_ATTEMPT = SELECT_BY_ATTEMPT + " FOR UPDATE";

  /** Abierta y vencida a un instante. */
  private static final String OPEN_AND_DUE =
      " WHERE state = 'UNDER_REVIEW' AND release_due_at <= ?";

  /** Toma las vencidas más antiguas que nadie más tiene bloqueadas. */
  private static final String LOCK_DUE_SQL = SELECT_DOUBTS + OPEN_AND_DUE
      + " ORDER BY release_due_at, attempt_id LIMIT ? FOR UPDATE SKIP LOCKED";

  /** Intentos con duda vencida, sin bloquear, sin los excluidos. */
  private static final String DUE_IDS_SQL =
      "SELECT attempt_id FROM llm.evaluation_doubts" + OPEN_AND_DUE
          + " AND NOT (attempt_id = ANY(?)) ORDER BY release_due_at, attempt_id LIMIT ?";

  /** Una duda abierta y vencida, con lock que salta a la tomada. */
  private static final String LOCK_DUE_BY_ATTEMPT_SQL =
      SELECT_DOUBTS + OPEN_AND_DUE + " AND attempt_id = ? FOR UPDATE SKIP LOCKED";

  /** Dudas abiertas vencidas a un instante. */
  private static final String COUNT_DUE_SQL =
      "SELECT count(*) FROM llm.evaluation_doubts" + OPEN_AND_DUE;

  /** Dudas de varios intentos, con la evidencia del equipo (V318) en COLUMNS. */
  private static final String SELECT_VIEWS =
      SELECT_DOUBTS + " WHERE attempt_id = ANY(?) AND organization_id = ?";

  /** Resuelve solo si la duda sigue abierta: un único ganador. */
  private static final String RESOLVE_SQL =
      "UPDATE llm.evaluation_doubts SET state = ?, resolved_at = ?, resolved_by = ?,"
          + " correction_id = ? WHERE attempt_id = ? AND state = 'UNDER_REVIEW'"
          + " AND organization_id = ?";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializa y lee las repeticiones. */
  private final ObjectMapper json;
  /** Contexto de organización validado para la operación. */
  private final OrganizationScopeContext organizationScope;

  /** @param jdbcParam acceso JDBC
   * @param jsonParam serializador de las repeticiones
   * @param organizationScopeParam contexto de organización de la operación */
  public EvaluationDoubtRepository(
      JdbcTemplate jdbcParam, ObjectMapper jsonParam, OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
    this.organizationScope = organizationScopeParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean insert(EvaluationDoubt doubt) {
    EvaluationDoubt.Scope scope = doubt.scope();
    EvaluationDoubt.Resolution resolution = doubt.resolution();
    return jdbc.update(
            INSERT_SQL,
            ps -> {
              int i = 1;
              ps.setObject(i++, doubt.attemptId());
              ps.setObject(i++, scope.organizationId());
              ps.setObject(i++, scope.courseCohortId());
              ps.setObject(i++, scope.challengeId());
              ps.setObject(i++, scope.calibrationRunId());
              ps.setString(i++, doubt.state().name());
              ps.setString(i++, repetitionsJson(doubt));
              ps.setArray(
                  i++,
                  ps.getConnection().createArrayOf(
                      "text", doubt.disagreeingDimensions().toArray(String[]::new)));
              ps.setTimestamp(i++, Timestamp.from(doubt.releaseDueAt()));
              ps.setTimestamp(i++, resolution == null ? null : Timestamp.from(resolution.resolvedAt()));
              ps.setObject(i++, resolution == null ? null : resolution.resolvedBy());
              ps.setObject(i++, resolution == null ? null : resolution.correctionId());
              ps.setTimestamp(i++, Timestamp.from(doubt.createdAt()));
              ps.setString(i++, teamJson(doubt));
              ps.setObject(i++, doubt.evaluationId());
              ps.setObject(i, scope.organizationId());
            })
        > 0;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<EvaluationDoubt> findByAttempt(UUID attemptId) {
    return jdbc.query(
            SELECT_BY_ATTEMPT, (rs, row) -> map(rs), attemptId, organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean isUnderReview(UUID attemptId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM llm.evaluation_doubts"
                + " WHERE attempt_id = ? AND state = 'UNDER_REVIEW')",
            Boolean.class,
            attemptId));
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, AiDoubtView> viewsByAttempts(Collection<UUID> attemptIds) {
    if (attemptIds.isEmpty()) {
      return Map.of();
    }
    Map<UUID, AiDoubtView> views = new LinkedHashMap<>();
    jdbc.query(
        SELECT_VIEWS,
        rs -> {
          EvaluationDoubt doubt = map(rs);
          views.put(doubt.attemptId(), AiDoubtView.of(doubt, teamNode(doubt)));
        },
        (Object) attemptIds.toArray(UUID[]::new),
        organizationScope.organizationFilter());
    return views;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<EvaluationDoubt> lockByAttempt(UUID attemptId) {
    return jdbc.query(
            LOCK_BY_ATTEMPT, (rs, row) -> map(rs), attemptId, organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public List<EvaluationDoubt> lockDue(Instant now, int limit) {
    return jdbc.query(LOCK_DUE_SQL, (rs, row) -> map(rs), Timestamp.from(now), limit);
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> dueAttemptIds(Instant now, Collection<UUID> excluded, int limit) {
    return jdbc.query(
        DUE_IDS_SQL,
        (rs, row) -> rs.getObject("attempt_id", UUID.class),
        Timestamp.from(now),
        (Object) excluded.toArray(UUID[]::new),
        limit);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<EvaluationDoubt> lockDueByAttempt(UUID attemptId, Instant now) {
    return jdbc.query(LOCK_DUE_BY_ATTEMPT_SQL, (rs, row) -> map(rs), Timestamp.from(now), attemptId)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public long countDueBefore(Instant dueBefore) {
    Long count = jdbc.queryForObject(COUNT_DUE_SQL, Long.class, Timestamp.from(dueBefore));
    return count == null ? 0 : count;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<EvaluationDoubt> resolve(
      EvaluationDoubt current, EvaluationDoubtState target, EvaluationDoubt.Resolution resolution) {
    EvaluationDoubt resolved = current.resolve(target, resolution);
    int updated =
        jdbc.update(
            RESOLVE_SQL,
            target.name(),
            Timestamp.from(resolution.resolvedAt()),
            resolution.resolvedBy(),
            resolution.correctionId(),
            current.attemptId(),
            current.scope().organizationId());
    return updated > 0 ? Optional.of(resolved) : Optional.empty();
  }

  // La evidencia del equipo como la lee el contrato, o nulo.
  private JsonNode teamNode(EvaluationDoubt doubt) {
    return doubt.team() == null ? null : json.valueToTree(TeamJson.write(doubt.team()));
  }

  private String repetitionsJson(EvaluationDoubt doubt) {
    List<Map<String, Object>> rows =
        doubt.repetitions().stream()
            .map(r -> Map.<String, Object>of("final_score", r.finalScore(), "dimensions", r.dimensions()))
            .toList();
    try {
      return json.writeValueAsString(rows);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Cannot serialize the repetitions of a doubt", exception);
    }
  }

  private String teamJson(EvaluationDoubt doubt) {
    if (doubt.team() == null) {
      return null;
    }
    try {
      return json.writeValueAsString(TeamJson.write(doubt.team()));
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Cannot serialize the team evidence of a doubt", exception);
    }
  }

  private DoubtTeamEvidence parseTeam(String text) {
    if (text == null) {
      return null;
    }
    try {
      return TeamJson.read(json.readValue(text, TEAM_TYPE));
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Stored team evidence of a doubt is not valid JSON", exception);
    }
  }

  private List<EvaluationDoubt.Repetition> parseRepetitions(String text) {
    try {
      return json.readValue(text, REPETITIONS_TYPE).stream()
          .map(row -> new EvaluationDoubt.Repetition(
              ((Number) row.get("final_score")).intValue(), dimensionScores(row.get("dimensions"))))
          .toList();
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Stored repetitions of a doubt are not valid JSON", exception);
    }
  }

  private static Map<String, Integer> dimensionScores(Object raw) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    if (raw instanceof Map<?, ?> map) {
      map.forEach((key, value) -> scores.put(String.valueOf(key), ((Number) value).intValue()));
    }
    return scores;
  }

  private EvaluationDoubt map(ResultSet rs) throws SQLException {
    EvaluationDoubtState state = EvaluationDoubtState.valueOf(rs.getString("state"));
    Timestamp resolvedAt = rs.getTimestamp("resolved_at");
    EvaluationDoubt.Resolution resolution =
        resolvedAt == null
            ? null
            : new EvaluationDoubt.Resolution(
                resolvedAt.toInstant(),
                rs.getObject("resolved_by", UUID.class),
                rs.getObject("correction_id", UUID.class));
    return new EvaluationDoubt(
        new EvaluationDoubt.Identity(
            rs.getObject("attempt_id", UUID.class), rs.getObject("evaluation_id", UUID.class)),
        new EvaluationDoubt.Scope(
            rs.getObject("organization_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("challenge_id", UUID.class),
            rs.getObject("calibration_run_id", UUID.class)),
        new EvaluationDoubt.Evidence(
            parseRepetitions(rs.getString("repetitions")),
            Arrays.asList((String[]) rs.getArray("disagreeing_dimensions").getArray()),
            parseTeam(rs.getString("team"))),
        new EvaluationDoubt.Timing(
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("release_due_at").toInstant()),
        state,
        resolution);
  }
}
