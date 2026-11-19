package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationSummary;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lectura docente de evaluaciones publicadas y diferidas de un curso (US #4998). */
@Repository
public class TeacherEvaluationQueryAdapter implements TeacherEvaluationQueryPort {
  /** Señales de la marca de revisión de un intento del alias dado, separadas
   * por comas; nulo si no está marcado. Exige la misma cohorte que la fila. */
  private static final String REVIEW_SIGNALS =
      ", (select array_to_string(f.signals, ',') from llm.evaluation_review_flags f"
          + " where f.attempt_id = %1$s.attempt_id and f.course_cohort_id = %1$s.course_cohort_id"
          + " and f.organization_id is not distinct from coalesce(?::uuid, f.organization_id))"
          + " as review_signals";

  /** Intentos publicados del curso; el filtro de puntaje se agrega después. */
  private static final String PUBLISHED_ROWS =
      "select p.attempt_id, p.learner_id, 'PUBLISHED' as state, p.created_at as evaluated_at,"
          + " p.score::int as score, p.confidence, null::int as retry_count,"
          + " null::varchar as last_reason, (p.calibration_run_id is null) as uncalibrated"
          + REVIEW_SIGNALS.formatted("p")
          + " from llm.published_evaluations p"
          + " where p.course_cohort_id = ? and p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)";

  /** Solo los intentos cuya duda de la IA está en el estado pedido. */
  private static final String WITH_DOUBT =
      " and exists (select 1 from llm.evaluation_doubts x where x.attempt_id = p.attempt_id"
          + " and x.organization_id is not distinct from p.organization_id and x.state = ?)";

  /** Qué es un intento sin nota en un curso: diferido, no completado y sin
   * evaluación publicada. Lo comparte el conteo del bloqueo de cierre de curso
   * (US #4996) para que los dos números no puedan desalinearse. */
  static final String UNSCORED_DEFERRED =
      " from llm.deferred_evaluations d where d.course_cohort_id = ? and d.organization_id"
          + " is not distinct from coalesce(?::uuid, d.organization_id)"
          + " and d.state <> 'COMPLETED' and not exists (select 1 from llm.published_evaluations x"
          + " where x.attempt_id = d.attempt_id and x.organization_id is not distinct from d.organization_id)";

  /** Intentos diferidos del curso que todavía no tienen nota publicada. */
  private static final String DEFERRED_ROWS =
      "select d.attempt_id, d.learner_id, d.state, d.created_at as evaluated_at,"
          + " null::int as score, null::numeric as confidence, d.retry_count, d.last_reason,"
          + " false as uncalibrated"
          + REVIEW_SIGNALS.formatted("d")
          + UNSCORED_DEFERRED;

  /** Cabecera de una evaluación publicada del curso. */
  private static final String PUBLISHED_DETAIL =
      "select p.id, p.attempt_id, p.course_cohort_id, p.learner_id, p.created_at,"
          + " p.evaluated_content_hash, p.score::int as score, p.confidence, p.request_id,"
          + " p.traceparent, p.rubric_version_id, p.rubric_kind, p.provider, p.model_version_id,"
          + " p.prompt_version, p.policy_version, (p.calibration_run_id is null) as uncalibrated"
          + " from llm.published_evaluations p"
          + " where p.attempt_id = ? and p.course_cohort_id = ? and p.organization_id"
          + " is not distinct from coalesce(?::uuid, p.organization_id)";

  /** Cabecera de un intento diferido del curso que todavía no tiene nota. */
  private static final String DEFERRED_DETAIL =
      "select d.attempt_id, d.course_cohort_id, d.learner_id, d.created_at, d.state,"
          + " d.retry_count, d.last_reason, d.incident_id from llm.deferred_evaluations d"
          + " where d.attempt_id = ? and d.course_cohort_id = ? and d.organization_id"
          + " is not distinct from coalesce(?::uuid, d.organization_id)"
          + " and d.state <> 'COMPLETED'";

  /** Dimensiones con su justificación, en el orden de la rúbrica. */
  private static final String DIMENSIONS =
      "select d.dimension_key, d.label, d.weight, d.score, j.justification"
          + " from llm.published_evaluation_dimensions d"
          + " left join llm.published_evaluation_justifications j"
          + " on j.evaluation_id = d.evaluation_id and j.dimension_key = d.dimension_key"
          + " where d.evaluation_id = ? order by d.display_order";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Lee la transcripción guardada como JSON. */
  private final ObjectMapper mapper;

  /** Correcciones docentes de la evaluación. */
  private final EvaluationCorrectionPort corrections;
  /** Contexto de organización validado para lecturas tenant-owned. */
  private final OrganizationScopeContext organizationScope;

  /** @param jdbcParam acceso JDBC
   * @param mapperParam lector de JSON
   * @param correctionsParam correcciones docentes
   * @param organizationScopeParam contexto de organización de la operación */
  @Autowired
  public TeacherEvaluationQueryAdapter(
      JdbcTemplate jdbcParam,
      ObjectMapper mapperParam,
      EvaluationCorrectionPort correctionsParam,
      OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.corrections = correctionsParam;
    this.organizationScope = organizationScopeParam;
  }

  /** {@inheritDoc} */
  @Override
  public TeacherEvaluationPage list(
      UUID courseId, Criteria criteria, int page, int size) {
    var state = criteria.state();
    var minScore = criteria.minScore();
    var maxScore = criteria.maxScore();
    var doubtState = criteria.doubtState();
    // Solo lo publicado puede dudar: un intento diferido todavía no.
    boolean scored = minScore != null || maxScore != null || doubtState != null;
    UUID organizationId = organizationScope.organizationFilter();
    List<Object> params = new ArrayList<>();
    List<String> parts = new ArrayList<>();
    if (state == null || state == TeacherEvaluationState.PUBLISHED) {
      parts.add(publishedRows(courseId, criteria, params, organizationId));
    }
    if (!scored && state != TeacherEvaluationState.PUBLISHED) {
      parts.add(deferredRows(courseId, state, params, organizationId));
    }
    if (parts.isEmpty()) {
      return new TeacherEvaluationPage(List.of(), 0, page, size);
    }
    String union = "(" + String.join(") union all (", parts) + ")";
    Integer total =
        jdbc.queryForObject("select count(*) from (" + union + ") u", Integer.class, params.toArray());
    List<Object> pageParams = new ArrayList<>(params);
    pageParams.add(size);
    pageParams.add((long) page * size);
    List<TeacherEvaluationSummary> items =
        jdbc.query(
            "select * from ("
                + union
                + ") u order by evaluated_at desc, attempt_id limit ? offset ?",
            (rs, row) -> summary(rs),
            pageParams.toArray());
    return new TeacherEvaluationPage(items, total == null ? 0 : total, page, size);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<TeacherEvaluationDetail> detail(
      UUID courseId, UUID attemptId, int page, int size) {
    Optional<TeacherEvaluationDetail> published = publishedDetail(courseId, attemptId, page, size);
    if (published.isPresent()) {
      return published;
    }
    return jdbc
        .query(
            DEFERRED_DETAIL,
            (rs, row) -> deferredDetail(rs, page, size),
            attemptId,
            courseId,
            organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  private static String publishedRows(
      UUID courseId, Criteria criteria, List<Object> params, UUID organizationId) {
    Integer minScore = criteria.minScore();
    Integer maxScore = criteria.maxScore();
    params.add(organizationId);
    params.add(courseId);
    params.add(organizationId);
    if (minScore != null) {
      params.add(minScore);
    }
    if (maxScore != null) {
      params.add(maxScore);
    }
    if (criteria.doubtState() != null) {
      params.add(criteria.doubtState().name());
    }
    return PUBLISHED_ROWS
        + (minScore == null ? "" : " and p.score >= ?")
        + (maxScore == null ? "" : " and p.score <= ?")
        + (criteria.doubtState() == null ? "" : WITH_DOUBT);
  }

  private static String deferredRows(
      UUID courseId,
      TeacherEvaluationState state,
      List<Object> params,
      UUID organizationId) {
    params.add(organizationId);
    params.add(courseId);
    params.add(organizationId);
    if (state == null) {
      return DEFERRED_ROWS;
    }
    params.add(state.name());
    return DEFERRED_ROWS + " and d.state = ?";
  }

  private static TeacherEvaluationSummary summary(ResultSet rs) throws SQLException {
    return new TeacherEvaluationSummary(
        rs.getObject("attempt_id", UUID.class),
        rs.getObject("learner_id", UUID.class),
        TeacherEvaluationState.valueOf(rs.getString("state")),
        rs.getObject("evaluated_at", OffsetDateTime.class).toInstant(),
        new TeacherEvaluationSummary.Outcome(
            nullableInt(rs, "score"),
            rs.getBigDecimal("confidence"),
            reviewSignals(rs.getString("review_signals")),
            null,
            rs.getBoolean("uncalibrated")),
        new TeacherEvaluationSummary.Deferral(
            nullableInt(rs, "retry_count"), rs.getString("last_reason")));
  }

  private static List<String> reviewSignals(String joined) {
    return joined == null ? List.of() : List.of(joined.split(","));
  }

  private Optional<TeacherEvaluationDetail> publishedDetail(
      UUID courseId, UUID attemptId, int page, int size) {
    return jdbc
        .query(
            PUBLISHED_DETAIL,
            (rs, row) -> publishedDetail(rs, page, size),
            attemptId,
            courseId,
            organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  private TeacherEvaluationDetail publishedDetail(ResultSet rs, int page, int size)
      throws SQLException {
    UUID evaluationId = rs.getObject("id", UUID.class);
    var header =
        new TeacherEvaluationDetail.Header(
            rs.getObject("attempt_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("learner_id", UUID.class),
            TeacherEvaluationState.PUBLISHED,
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getString("evaluated_content_hash"));
    var outcome =
        new TeacherEvaluationDetail.Outcome(
            nullableInt(rs, "score"),
            rs.getBigDecimal("confidence"),
            rs.getString("request_id"),
            rs.getString("traceparent"),
            corrections.findAll(evaluationId),
            new TeacherEvaluationDetail.Review(null, rs.getBoolean("uncalibrated")));
    var versions =
        new TeacherEvaluationDetail.Versions(
            rs.getObject("rubric_version_id", UUID.class),
            rs.getString("rubric_kind"),
            rs.getString("provider"),
            rs.getString("model_version_id"),
            rs.getString("prompt_version"),
            rs.getString("policy_version"));
    return new TeacherEvaluationDetail(
        header,
        outcome,
        versions,
        new TeacherEvaluationDetail.Deferral(null, null, null),
        publishedTranscript(evaluationId, page, size),
        jdbc.query(
            DIMENSIONS,
            (dim, row) ->
                new LearnerEvaluation.Dimension(
                    dim.getString("dimension_key"),
                    dim.getString("label"),
                    dim.getBigDecimal("weight"),
                    dim.getInt("score"),
                    dim.getString("justification")),
            evaluationId));
  }

  private TeacherEvaluationDetail deferredDetail(ResultSet rs, int page, int size)
      throws SQLException {
    UUID attemptId = rs.getObject("attempt_id", UUID.class);
    var header =
        new TeacherEvaluationDetail.Header(
            attemptId,
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("learner_id", UUID.class),
            TeacherEvaluationState.valueOf(rs.getString("state")),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            null);
    return new TeacherEvaluationDetail(
        header,
        new TeacherEvaluationDetail.Outcome(null, null, null, null),
        new TeacherEvaluationDetail.Versions(null, null, null, null, null, null),
        new TeacherEvaluationDetail.Deferral(
            rs.getInt("retry_count"),
            rs.getString("last_reason"),
            rs.getObject("incident_id", UUID.class)),
        deferredTranscript(attemptId, page, size),
        List.of());
  }

  private TeacherEvaluationDetail.Transcript publishedTranscript(
      UUID evaluationId, int page, int size) {
    return transcript(
        "select t.transcript::text from llm.published_evaluation_transcripts t"
            + " join llm.published_evaluations p on p.id = t.evaluation_id"
            + " where t.evaluation_id = ? and p.organization_id is not distinct from coalesce(?::uuid, p.organization_id)",
        evaluationId,
        organizationScope.organizationFilter(),
        page,
        size);
  }

  private TeacherEvaluationDetail.Transcript deferredTranscript(
      UUID attemptId, int page, int size) {
    return transcript(
        "select transcript::text from llm.deferred_evaluations where attempt_id = ? and organization_id"
            + " is not distinct from coalesce(?::uuid, organization_id)",
        attemptId,
        organizationScope.organizationFilter(),
        page,
        size);
  }

  // Pagina la transcripción guardada; vacía si no se guardó (RETRY_EXHAUSTED).
  private TeacherEvaluationDetail.Transcript transcript(
      String sql, UUID id, UUID organizationId, int page, int size) {
    List<String> stored = jdbc.query(sql, (rs, row) -> rs.getString(1), id, organizationId);
    JsonNode all = stored.isEmpty() || stored.get(0) == null ? null : parse(stored.get(0));
    if (all == null || !all.isArray()) {
      return new TeacherEvaluationDetail.Transcript(List.of(), 0, page, size);
    }
    long from = Math.min((long) page * size, all.size());
    long to = Math.min(from + size, all.size());
    List<JsonNode> items = new ArrayList<>();
    for (long i = from; i < to; i++) {
      items.add(all.get((int) i));
    }
    return new TeacherEvaluationDetail.Transcript(items, all.size(), page, size);
  }

  private JsonNode parse(String json) {
    try {
      return mapper.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("La transcripción guardada no es un JSON válido", e);
    }
  }

  private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
    int value = rs.getInt(column);
    return rs.wasNull() ? null : value;
  }
}
