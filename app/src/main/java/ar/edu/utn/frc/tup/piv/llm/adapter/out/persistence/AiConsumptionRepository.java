package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.LatencyPercentiles;
import ar.edu.utn.frc.tup.piv.llm.application.model.ModelConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderUsage;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
          + " count(*) filter (where outcome not in ('OK','VALID')) as errors,"
          + " coalesce(avg(latency_ms), 0) as avg_latency";

  /** Dominios de los que se deduce que el usuario es alumno. */
  private static final String STUDENT_DOMAINS =
      Stream.of(
              AiCallDomain.TUTOR,
              AiCallDomain.AGENT,
              AiCallDomain.EVALUATOR,
              AiCallDomain.PERSONALIZED_CHALLENGE,
              AiCallDomain.OPEN_ANSWER_GRADER)
          .map(domain -> "'" + domain.wire() + "'")
          .collect(Collectors.joining(", "));

  /** Columna del costo exacto en las agregaciones. */
  private static final String COST_USD = "cost_usd";

  /** Columna del proveedor de cada llamada. */
  private static final String PROVIDER = "provider";

  /** Posicion del parametro con las keys que tienen correccion. */
  private static final int SINCE_IDS_PARAM = 1;

  /** Posicion del parametro con el instante desde el que cuenta cada correccion. */
  private static final int SINCE_INSTANTS_PARAM = 2;

  /** Posicion del parametro con las keys que se quieren leer. */
  private static final int CREDENTIAL_IDS_PARAM = 3;

  /** Rango en UTC, ambos extremos ya resueltos por el filtro. */
  private static final String IN_RANGE =
      " from llm.ai_call_log where occurred_at >= ? and occurred_at < ?";

  /** Deja fuera los cursos sin IA; el consumo sin curso no se filtra. */
  private static final String ONLY_AI =
      " and (course_ai_enabled is null or course_ai_enabled)";

  /** Costo de una llamada {@code l} según sus tokens: el que se guardó o, si se
   * guardó en cero porque el modelo no tenía precio, el precio vigente en ese
   * momento o el primero que se cargó después. */
  private static final String TOKEN_COST =
      "case when l.cost_usd > 0 or l.input_tokens + l.output_tokens = 0 then l.cost_usd"
          + " else coalesce((select (l.input_tokens * p.usd_per_1k_input + l.output_tokens * p.usd_per_1k_output)"
          + " / 1000 from llm.ai_model_price p where p.provider = l.provider and p.model = l.model"
          + " order by case when p.effective_from <= l.occurred_at then 0 else 1 end,"
          + " case when p.effective_from <= l.occurred_at then p.effective_from end desc nulls last,"
          + " p.effective_from limit 1), 0) end";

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
                rs.getString(PROVIDER),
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
        (rs, row) -> new ProviderUsage(rs.getString(PROVIDER), rs.getBigDecimal(COST_USD)));
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, BigDecimal> consumedByCredentialSince(
      Collection<UUID> credentialIds, Map<UUID, Instant> since, boolean includeNonAi) {
    if (credentialIds.isEmpty()) {
      return Map.of();
    }
    UUID[] ids = credentialIds.toArray(UUID[]::new);
    UUID[] sinceIds = since.keySet().toArray(UUID[]::new);
    Timestamp[] starts = Arrays.stream(sinceIds)
        .map(id -> Timestamp.from(since.get(id)))
        .toArray(Timestamp[]::new);
    Map<UUID, BigDecimal> consumed = new HashMap<>();
    jdbc.query(
        connection -> {
          PreparedStatement statement = connection.prepareStatement(
              "with since(credential_id, since) as (select * from unnest(?::uuid[], ?::timestamptz[]))"
                  + " select l.credential_id, coalesce(sum(" + TOKEN_COST + "), 0) as cost_usd"
                  + " from llm.ai_call_log l left join since s on s.credential_id = l.credential_id"
                  + " where l.credential_id = any(?::uuid[])"
                  + " and l.occurred_at >= coalesce(s.since, '-infinity'::timestamptz)"
                  + (includeNonAi ? "" : ONLY_AI) + " group by l.credential_id");
          statement.setArray(SINCE_IDS_PARAM, connection.createArrayOf("uuid", sinceIds));
          statement.setArray(SINCE_INSTANTS_PARAM, connection.createArrayOf("timestamptz", starts));
          statement.setArray(CREDENTIAL_IDS_PARAM, connection.createArrayOf("uuid", ids));
          return statement;
        },
        rs -> {
          consumed.put(rs.getObject("credential_id", UUID.class), rs.getBigDecimal(COST_USD));
        });
    return consumed;
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, BigDecimal> consumedWithoutCredential(boolean includeNonAi) {
    Map<String, BigDecimal> consumed = new HashMap<>();
    jdbc.query(
        "select l.provider, coalesce(sum(" + TOKEN_COST + "), 0) as cost_usd from llm.ai_call_log l"
            + " where l.credential_id is null" + (includeNonAi ? "" : ONLY_AI) + " group by l.provider",
        rs -> {
          consumed.put(rs.getString(PROVIDER), rs.getBigDecimal(COST_USD));
        });
    return consumed;
  }

  /** {@inheritDoc} */
  @Override
  public PeriodSpend spentInPeriod(ConsumptionFilter filter, Collection<UUID> credentialIds) {
    Map<UUID, BigDecimal> byCredential = new HashMap<>();
    Map<String, BigDecimal> withoutCredential = new HashMap<>();
    boolean anyKey = !credentialIds.isEmpty();
    String keyFilter = anyKey
        ? " and (l.credential_id is null or l.credential_id = any(?::uuid[]))"
        : " and l.credential_id is null";
    UUID[] ids = credentialIds.toArray(UUID[]::new);
    jdbc.query(
        connection -> {
          PreparedStatement statement = connection.prepareStatement(
              "select l.credential_id, l.provider, coalesce(sum(" + TOKEN_COST + "), 0) as cost_usd"
                  + " from llm.ai_call_log l where l.occurred_at >= ? and l.occurred_at < ?"
                  + keyFilter + (filter.includeNonAi() ? "" : ONLY_AI)
                  + " group by l.credential_id, l.provider");
          statement.setTimestamp(1, Timestamp.from(filter.fromInstant()));
          statement.setTimestamp(2, Timestamp.from(filter.toExclusiveInstant()));
          if (anyKey) {
            statement.setArray(CREDENTIAL_IDS_PARAM, connection.createArrayOf("uuid", ids));
          }
          return statement;
        },
        rs -> {
          UUID credentialId = rs.getObject("credential_id", UUID.class);
          BigDecimal cost = rs.getBigDecimal(COST_USD);
          if (credentialId == null) {
            withoutCredential.merge(rs.getString(PROVIDER), cost, BigDecimal::add);
          } else {
            byCredential.merge(credentialId, cost, BigDecimal::add);
          }
        });
    return new PeriodSpend(byCredential, withoutCredential);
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
          consumed.put(rs.getObject("user_id", UUID.class), rs.getBigDecimal(COST_USD));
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

  /** {@inheritDoc} */
  @Override
  public UserConsumptionPage users(UserQuery query) {
    List<Object> args = new ArrayList<>();
    String cte = usersCte(query, args);
    args.add(query.role().name());
    Long total = jdbc.queryForObject(cte + " select count(*) from classified where role = ?", Long.class, args.toArray());
    args.add(query.size());
    args.add(query.offset());
    List<UserConsumption> items =
        jdbc.query(
            cte + " select user_id, course_cohort_id, allocated_usd, cost_usd, calls, tokens"
                + " from classified where role = ? order by cost_usd desc, user_id,"
                + " course_cohort_id limit ? offset ?",
            (rs, row) ->
                new UserConsumption(
                    rs.getObject("user_id", UUID.class),
                    rs.getObject("course_cohort_id", UUID.class),
                    rs.getBigDecimal("allocated_usd"),
                    rs.getBigDecimal(COST_USD),
                    rs.getLong("calls"),
                    rs.getLong("tokens")),
            args.toArray());
    return new UserConsumptionPage(items, total == null ? 0 : total);
  }

  // Une el uso de cada usuario en un curso con lo que se le asigno y deduce el
  // rol: con dinero asignado es alumno; con llamadas del generador, profesor;
  // con llamadas de alumno, alumno; si no, no tiene rol.
  /** @param query rol, curso opcional y pagina
   * @param args recibe los parametros del curso, en el orden del texto
   * @return las expresiones comunes de tabla, hasta {@code classified} */
  private static String usersCte(UserQuery query, List<Object> args) {
    String course = query.courseCohortId() == null ? "" : " and course_cohort_id = ?";
    if (query.courseCohortId() != null) {
      args.add(query.courseCohortId());
    }
    String allocationCourse = query.courseCohortId() == null ? "" : " where course_cohort_id = ?";
    if (query.courseCohortId() != null) {
      args.add(query.courseCohortId());
    }
    return "with usage as (select user_id, course_cohort_id, count(*) as calls,"
        + " coalesce(sum(coalesce(input_tokens, 0) + coalesce(output_tokens, 0)), 0) as tokens,"
        + " coalesce(sum(cost_usd), 0) as cost_usd,"
        + " count(*) filter (where domain = '" + AiCallDomain.GENERATOR.wire() + "') as professor_calls,"
        + " count(*) filter (where domain in (" + STUDENT_DOMAINS + ")) as student_calls"
        + " from llm.ai_call_log where user_id is not null and course_cohort_id is not null"
        + (query.includeNonAi() ? "" : ONLY_AI) + course
        + " group by user_id, course_cohort_id),"
        + " allocation as (select distinct on (course_cohort_id, student_id) course_cohort_id,"
        + " student_id as user_id, allocated_usd from llm.student_ai_allocation" + allocationCourse
        + " order by course_cohort_id, student_id, created_at desc, id desc),"
        + " merged as (select coalesce(u.user_id, a.user_id) as user_id,"
        + " coalesce(u.course_cohort_id, a.course_cohort_id) as course_cohort_id,"
        + " coalesce(a.allocated_usd, 0) as allocated_usd, (a.user_id is not null) as allocated,"
        + " coalesce(u.calls, 0) as calls, coalesce(u.tokens, 0) as tokens,"
        + " coalesce(u.cost_usd, 0) as cost_usd, coalesce(u.professor_calls, 0) as professor_calls,"
        + " coalesce(u.student_calls, 0) as student_calls from usage u full outer join allocation a"
        + " on a.user_id = u.user_id and a.course_cohort_id = u.course_cohort_id),"
        + " classified as (select *, case when allocated or (student_calls > 0 and"
        + " professor_calls = 0) then 'STUDENT' when professor_calls > 0 then 'PROFESSOR'"
        + " end as role from merged)";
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
        rs.getBigDecimal(COST_USD));
  }
}
