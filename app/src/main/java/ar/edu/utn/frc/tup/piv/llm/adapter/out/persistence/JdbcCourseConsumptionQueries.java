package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseStudentUsageQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** No une con credenciales: una key GLOBAL también genera consumo de su cohorte. */
@Repository
public class JdbcCourseConsumptionQueries implements CourseConsumptionQueryPort {
  /** SUM ignora NULL: subtotal conocido, no gasto exacto. */
  private static final String MEASURES = "count(*) calls, coalesce(sum(input_tokens),0) tokens_in,"
      + " coalesce(sum(output_tokens),0) tokens_out, coalesce(sum(cost_usd),0) cost_usd,"
      + " count(*) filter (where outcome not in ('OK','VALID')) errors, coalesce(avg(latency_ms),0) avg_latency";
  /** Cliente con parámetros, sin concatenar filtros al SQL. */
  private final NamedParameterJdbcTemplate jdbc;

  /** @param jdbcParam base propia de LLM */
  public JdbcCourseConsumptionQueries(JdbcTemplate jdbcParam) {
    jdbc = new NamedParameterJdbcTemplate(jdbcParam);
  }

  /** {@inheritDoc} */
  @Override
  public List<ProviderConsumption> byProvider(CourseConsumptionQuery query) {
    return jdbc.query("select provider," + MEASURES + scope(query) + " group by provider order by cost_usd desc,provider",
        params(query), (rs, row) -> new ProviderConsumption(rs.getString("provider"), totals(rs)));
  }

  /** {@inheritDoc} */
  @Override
  public List<DomainConsumption> byDomain(CourseConsumptionQuery query) {
    return jdbc.query("select domain," + MEASURES + scope(query) + " group by domain order by cost_usd desc,domain",
        params(query), (rs, row) -> new DomainConsumption(rs.getString("domain"), totals(rs),
            rs.getLong("errors"), rs.getDouble("avg_latency")));
  }

  /** {@inheritDoc} */
  @Override
  public List<PeriodConsumption> timeseries(CourseConsumptionQuery query, Granularity granularity) {
    return jdbc.query("select date_trunc(:granularity,occurred_at at time zone 'UTC')::date period_start," + MEASURES
        + scope(query) + " group by period_start order by period_start",
        params(query).addValue("granularity", granularity.wire()),
        (rs, row) -> new PeriodConsumption(rs.getObject("period_start", LocalDate.class), totals(rs)));
  }

  /** {@inheritDoc} */
  @Override
  public ConsumptionTotals personalKeys(CourseConsumptionQuery query) {
    return jdbc.queryForObject("select " + MEASURES + filters(query) + " and credential_scope='USER'",
        params(query), (rs, row) -> totals(rs));
  }

  /** {@inheritDoc} */
  @Override
  public List<StudentUsage> students(CourseStudentUsageQuery query) {
    // size + 1 resuelve has_more; el total va aparte en studentCount.
    return jdbc.query("select user_id student_id, count(*) calls, coalesce(sum(input_tokens),0) tokens_in,"
        + " coalesce(sum(output_tokens),0) tokens_out, max(occurred_at) last_used_at"
        + studentScope(query)
        + " group by user_id order by last_used_at desc, user_id asc limit :limit offset :offset",
        studentParams(query).addValue("limit", query.size() + 1).addValue("offset", query.offset()),
        (rs, row) -> new StudentUsage(rs.getObject("student_id", UUID.class), rs.getLong("calls"),
            rs.getLong("tokens_in"), rs.getLong("tokens_out"),
            rs.getTimestamp("last_used_at").toInstant()));
  }

  /** {@inheritDoc} */
  @Override
  public long studentCount(CourseStudentUsageQuery query) {
    Long total = jdbc.queryForObject("select count(distinct user_id)" + studentScope(query),
        studentParams(query), Long.class);
    return total == null ? 0 : total;
  }

  private static String studentScope(CourseStudentUsageQuery query) {
    return " from llm.ai_call_log where course_cohort_id=:course and occurred_at>=:from and occurred_at<:until"
        + " and user_id is not null and domain=:domain"
        + " and (credential_scope is null or credential_scope not in ('USER', 'STUDENT'))"
        + " and not student_key_turn"
        + (query.filter().includeNonAi() ? "" : " and (course_ai_enabled is null or course_ai_enabled)");
  }

  private static MapSqlParameterSource studentParams(CourseStudentUsageQuery query) {
    return new MapSqlParameterSource().addValue("course", query.courseCohortId())
        .addValue("from", Timestamp.from(query.filter().fromInstant()))
        .addValue("until", Timestamp.from(query.filter().toExclusiveInstant()))
        .addValue("domain", AiCallDomain.TUTOR.wire());
  }

  // Lo de la plataforma: las keys personales van aparte (2026-10-21), las de los
  // alumnos (STUDENT) no gastan créditos de la plataforma y tampoco las llamadas
  // auxiliares de un turno con la key del alumno (student_key_turn).
  private static String scope(CourseConsumptionQuery query) {
    return filters(query) + " and (credential_scope is null or credential_scope not in ('USER', 'STUDENT'))"
        + " and not student_key_turn";
  }

  private static String filters(CourseConsumptionQuery query) {
    return " from llm.ai_call_log where course_cohort_id=:course and occurred_at>=:from and occurred_at<:until"
        + (query.filter().includeNonAi() ? "" : " and (course_ai_enabled is null or course_ai_enabled)")
        + (query.provider() == null ? "" : " and provider=:provider")
        + (query.domain() == null ? "" : " and domain=:domain");
  }

  private static MapSqlParameterSource params(CourseConsumptionQuery query) {
    return new MapSqlParameterSource().addValue("course", query.courseCohortId())
        .addValue("from", Timestamp.from(query.filter().fromInstant()))
        .addValue("until", Timestamp.from(query.filter().toExclusiveInstant()))
        .addValue("provider", query.provider()).addValue("domain", query.domain() == null ? null : query.domain().wire());
  }

  private static ConsumptionTotals totals(ResultSet rs) throws SQLException {
    return new ConsumptionTotals(rs.getLong("calls"), rs.getLong("tokens_in"),
        rs.getLong("tokens_out"), rs.getBigDecimal("cost_usd"));
  }
}
