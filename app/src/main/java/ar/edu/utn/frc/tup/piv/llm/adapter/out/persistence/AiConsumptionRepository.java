package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.LatencyPercentiles;
import ar.edu.utn.frc.tup.piv.llm.application.model.ModelConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Agregaciones de {@code llm.ai_call_log} resueltas en la base.
 * Nunca selecciona usuarios ni cursos: solo cifras agregadas. */
@Repository
public class AiConsumptionRepository implements AiConsumptionQueryPort {
  /** Cifras agregadas que comparten todas las lecturas. */
  private static final String MEASURES =
      "count(*) as calls, coalesce(sum(input_tokens), 0) as tokens_in,"
          + " coalesce(sum(output_tokens), 0) as tokens_out,"
          + " coalesce(sum(cost_usd), 0) as cost_usd,"
          + " count(*) filter (where outcome <> 'OK') as errors,"
          + " coalesce(avg(latency_ms), 0) as avg_latency";

  /** Rango en UTC, ambos extremos ya resueltos por el filtro. */
  private static final String IN_RANGE =
      " from llm.ai_call_log where occurred_at >= ? and occurred_at < ?";

  /** Deja fuera los cursos sin IA; el consumo sin curso no se filtra. */
  private static final String ONLY_AI =
      " and (course_ai_enabled is null or course_ai_enabled)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC */
  public AiConsumptionRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public ConsumptionTotals totals(ConsumptionFilter filter) {
    return jdbc.queryForObject(
        "select " + MEASURES + scope(filter),
        (rs, row) -> totals(rs),
        range(filter));
  }

  /** {@inheritDoc} */
  @Override
  public List<DomainConsumption> byDomain(ConsumptionFilter filter) {
    return jdbc.query(
        "select domain, " + MEASURES + scope(filter)
            + " group by domain order by cost_usd desc, domain",
        (rs, row) ->
            new DomainConsumption(
                rs.getString("domain"),
                totals(rs),
                rs.getLong("errors"),
                rs.getDouble("avg_latency")),
        range(filter));
  }

  /** {@inheritDoc} */
  @Override
  public List<ModelConsumption> byModel(
      ConsumptionFilter filter, AiCallDomain domain) {
    return jdbc.query(
        "select provider, model, " + MEASURES + scope(filter)
            + " and domain = ? group by provider, model"
            + " order by cost_usd desc, provider, model",
        (rs, row) ->
            new ModelConsumption(
                rs.getString("provider"),
                rs.getString("model"),
                totals(rs),
                rs.getLong("errors"),
                rs.getDouble("avg_latency")),
        Timestamp.from(filter.fromInstant()),
        Timestamp.from(filter.toExclusiveInstant()),
        domain.wire());
  }

  /** {@inheritDoc} */
  @Override
  public LatencyPercentiles latency(
      ConsumptionFilter filter, AiCallDomain domain) {
    return jdbc.queryForObject(
        "select coalesce(percentile_cont(0.5) within group"
            + " (order by latency_ms), 0) as p50,"
            + " coalesce(percentile_cont(0.95) within group"
            + " (order by latency_ms), 0) as p95"
            + scope(filter) + " and domain = ?",
        (rs, row) ->
            new LatencyPercentiles(
                Math.round(rs.getDouble("p50")), Math.round(rs.getDouble("p95"))),
        Timestamp.from(filter.fromInstant()),
        Timestamp.from(filter.toExclusiveInstant()),
        domain.wire());
  }

  /** {@inheritDoc} */
  @Override
  public List<PeriodConsumption> timeseries(TimeseriesQuery query) {
    var filter = query.filter();
    var args = new ArrayList<Object>();
    args.add(query.granularity().wire());
    args.add(Timestamp.from(filter.fromInstant()));
    args.add(Timestamp.from(filter.toExclusiveInstant()));
    String byDomain = "";
    if (query.domain() != null) {
      byDomain = " and domain = ?";
      args.add(query.domain().wire());
    }
    return jdbc.query(
        "select date_trunc(?, occurred_at at time zone 'UTC')::date as period_start, "
            + MEASURES + scope(filter) + byDomain
            + " group by period_start order by period_start",
        (rs, row) ->
            new PeriodConsumption(
                rs.getObject("period_start", LocalDate.class), totals(rs)),
        args.toArray());
  }

  /** {@inheritDoc} */
  @Override
  public List<ProviderUsage> consumedByProvider(boolean includeNonAi) {
    return jdbc.query(
        "select provider, coalesce(sum(cost_usd), 0) as cost_usd from llm.ai_call_log"
            + (includeNonAi ? "" : " where (course_ai_enabled is null or course_ai_enabled)")
            + " group by provider order by provider",
        (rs, row) -> new ProviderUsage(rs.getString("provider"), rs.getBigDecimal("cost_usd")));
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, BigDecimal> consumedByUser(UUID courseCohortId, boolean includeNonAi) {
    Map<UUID, BigDecimal> consumed = new HashMap<>();
    jdbc.query(
        "select user_id, coalesce(sum(cost_usd), 0) as cost_usd from llm.ai_call_log"
            + " where course_cohort_id = ? and user_id is not null"
            + (includeNonAi ? "" : ONLY_AI) + " group by user_id",
        rs -> {
          consumed.put(rs.getObject("user_id", UUID.class), rs.getBigDecimal("cost_usd"));
        },
        courseCohortId);
    return consumed;
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal consumedInCourse(UUID courseCohortId, boolean includeNonAi) {
    return jdbc.queryForObject(
        "select coalesce(sum(cost_usd), 0) from llm.ai_call_log where course_cohort_id = ?"
            + (includeNonAi ? "" : ONLY_AI),
        BigDecimal.class,
        courseCohortId);
  }

  private static String scope(ConsumptionFilter filter) {
    return filter.includeNonAi() ? IN_RANGE : IN_RANGE + ONLY_AI;
  }

  private static Object[] range(ConsumptionFilter filter) {
    return new Object[] {
      Timestamp.from(filter.fromInstant()),
      Timestamp.from(filter.toExclusiveInstant())
    };
  }

  private static ConsumptionTotals totals(ResultSet rs) throws SQLException {
    return new ConsumptionTotals(
        rs.getLong("calls"),
        rs.getLong("tokens_in"),
        rs.getLong("tokens_out"),
        rs.getBigDecimal("cost_usd"));
  }
}
