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
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionOrder;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

/** Agregaciones de {@code llm.ai_call_log} resueltas en la base.
 * Nunca selecciona usuarios ni cursos: solo cifras agregadas. */
@Repository
public class AiConsumptionRepository implements AiConsumptionQueryPort {
  /** Columna de usuario en el registro de consumo. */
  private static final String USER_ID = "user_id";
  /** Tipo PostgreSQL utilizado al enlazar arreglos. */
  private static final String UUID_TYPE = "uuid";

  /** Cifras agregadas que comparten todas las lecturas. */
  private static final String MEASURES =
      "count(*) as calls, coalesce(sum(input_tokens), 0) as tokens_in,"
          + " coalesce(sum(output_tokens), 0) as tokens_out,"
          + " coalesce(sum(cost_usd), 0) as cost_usd,"
          + " count(*) filter (where outcome not in ('OK','VALID')) as errors,"
          + " coalesce(avg(latency_ms), 0) as avg_latency";

  /** Columna del costo exacto en las agregaciones. */
  private static final String COST_USD = "cost_usd";

  /** Columna del proveedor de cada llamada. */
  private static final String PROVIDER = "provider";

  /** Posicion del parametro con las keys que tienen correccion. */
  private static final int SINCE_IDS_PARAM = 1;

  /** Posicion del parametro con el instante desde el que cuenta cada
   * correccion. */
  private static final int SINCE_INSTANTS_PARAM = 2;

  /** Posicion del parametro con las keys que se quieren leer. */
  private static final int CREDENTIAL_IDS_PARAM = 3;

  /** Position of the organization in the period spend, after the range. */
  private static final int ORGANIZATION_PARAM = 3;

  /** Position of the keys in the period spend, after the organization. */
  private static final int SPENT_CREDENTIAL_IDS_PARAM = 4;

  /** Rango en UTC, ambos extremos ya resueltos por el filtro. */
  private static final String IN_RANGE =
      " from llm.ai_call_log where occurred_at >= ? and occurred_at < ?";

  /** Deja fuera los cursos sin IA; el consumo sin curso no se filtra. */
  private static final String ONLY_AI =
      " and (course_ai_enabled is null or course_ai_enabled)";

  /** Las filas de calibración (function_key CALIBRATION) nunca cuentan para
   * topes, presupuestos ni cuotas. Los reportes de consumo no usan esta
   * cláusula. */
  private static final String NOT_CALIBRATION = " and function_key <> 'CALIBRATION'";

  /** Dinero de plataforma: las keys de alumnos (STUDENT) y docentes (USER) no
   * cuentan, ni las llamadas auxiliares de un turno con la key del alumno
   * (student_key_turn); el alcance nulo se conserva como plataforma. */
  private static final String PLATFORM_SPEND =
      " and (credential_scope is null or credential_scope not in ('USER', 'STUDENT'))"
          + " and not student_key_turn";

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
  /** Trusted tenant for reports and for the spend of its keys. */
  private final OrganizationScopeContext organizations;
  /** Historical course usage requires an explicitly confirmed owner. */
  private static final String REPORT_ORGANIZATION =
      "coalesce(organization_id, (select owner.organization_id from llm.course_organizations owner"
          + " where owner.course_id = ai_call_log.course_cohort_id)) = ?::uuid";
  /** Unattributed course-less rows stay outside tenant reports. */
  private static final String REPORT_FILTER = " and " + REPORT_ORGANIZATION;

  /** Credential spend keeps the organization's explicit attribution. */
  private static final String LOG_ORGANIZATION = " and l.organization_id = ?::uuid";

  /** Bound parameter, shared by report queries. */
  private static final String ORGANIZATION_FILTER =
      " and organization_id is not distinct from coalesce(?::uuid, organization_id)";

  /** @param jdbcParam database access
   * @param organizationsParam trusted organization context */
  public AiConsumptionRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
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
        "select provider, model, " + MEASURES + activity(filter)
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
        organizations.organizationFilter(), domain.wire());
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
            + activity(filter) + " and domain = ?",
        (rs, row) ->
            new LatencyPercentiles(
                Math.round(rs.getDouble("p50")), Math.round(rs.getDouble("p95"))),
        Timestamp.from(filter.fromInstant()),
        Timestamp.from(filter.toExclusiveInstant()),
        organizations.organizationFilter(), domain.wire());
  }

  /** {@inheritDoc} */
  @Override
  public List<PeriodConsumption> timeseries(TimeseriesQuery query) {
    var filter = query.filter();
    var args = new ArrayList<Object>();
    args.add(query.granularity().wire());
    args.add(Timestamp.from(filter.fromInstant()));
    args.add(Timestamp.from(filter.toExclusiveInstant()));
    args.add(organizations.organizationFilter());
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
        "select provider, coalesce(sum(cost_usd), 0) as cost_usd from llm.ai_call_log where true"
            + (includeNonAi ? "" : ONLY_AI) + PLATFORM_SPEND + REPORT_FILTER
            + " group by provider order by provider",
        (rs, row) -> new ProviderUsage(rs.getString(PROVIDER), rs.getBigDecimal(COST_USD)),
        organizations.organizationFilter());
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
                  + (includeNonAi ? "" : ONLY_AI) + NOT_CALIBRATION + " group by l.credential_id");
          statement.setArray(SINCE_IDS_PARAM, connection.createArrayOf(UUID_TYPE, sinceIds));
          statement.setArray(SINCE_INSTANTS_PARAM, connection.createArrayOf("timestamptz", starts));
          statement.setArray(CREDENTIAL_IDS_PARAM, connection.createArrayOf(UUID_TYPE, ids));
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
            + " where l.credential_id is null" + (includeNonAi ? "" : ONLY_AI) + LOG_ORGANIZATION
            + " group by l.provider",
        rs -> {
          consumed.put(rs.getString(PROVIDER), rs.getBigDecimal(COST_USD));
        },
        organizations.organizationFilter());
    return consumed;
  }

  /** {@inheritDoc} */
  @Override
  public PeriodSpend spentInPeriod(ConsumptionFilter filter, Collection<UUID> credentialIds) {
    Map<UUID, BigDecimal> byCredential = new HashMap<>();
    Map<String, BigDecimal> withoutCredential = new HashMap<>();
    boolean anyKey = !credentialIds.isEmpty();
    // The caller's keys are already those of its organization; usage without a
    // key is narrowed to the organization here.
    String keyFilter = anyKey
        ? " and ((l.credential_id is null" + LOG_ORGANIZATION + ") or l.credential_id = any(?::uuid[]))"
        : " and l.credential_id is null" + LOG_ORGANIZATION;
    UUID[] ids = credentialIds.toArray(UUID[]::new);
    UUID organization = organizations.organizationFilter();
    jdbc.query(
        connection -> {
          PreparedStatement statement = connection.prepareStatement(
              "select l.credential_id, l.provider, coalesce(sum(" + TOKEN_COST + "), 0) as cost_usd"
                  + " from llm.ai_call_log l where l.occurred_at >= ? and l.occurred_at < ?"
                  + keyFilter + (filter.includeNonAi() ? "" : ONLY_AI) + NOT_CALIBRATION
                  + " group by l.credential_id, l.provider");
          statement.setTimestamp(1, Timestamp.from(filter.fromInstant()));
          statement.setTimestamp(2, Timestamp.from(filter.toExclusiveInstant()));
          statement.setObject(ORGANIZATION_PARAM, organization);
          if (anyKey) {
            statement.setArray(SPENT_CREDENTIAL_IDS_PARAM, connection.createArrayOf(UUID_TYPE, ids));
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
            + (includeNonAi ? "" : ONLY_AI) + PLATFORM_SPEND + NOT_CALIBRATION + " group by user_id",
        rs -> {
          consumed.put(rs.getObject(USER_ID, UUID.class), rs.getBigDecimal(COST_USD));
        },
        courseCohortId);
    return consumed;
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal consumedInCourse(UUID courseCohortId, boolean includeNonAi) {
    return jdbc.queryForObject(
        "select coalesce(sum(cost_usd), 0) from llm.ai_call_log where course_cohort_id = ?"
            + (includeNonAi ? "" : ONLY_AI) + PLATFORM_SPEND + NOT_CALIBRATION,
        BigDecimal.class,
        courseCohortId);
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> userCandidateCourses(UserQuery query) {
    var args = new ArrayList<Object>();
    String usage = userUsage(query, args);
    String allocation = userAllocation(query, args);
    return jdbc.queryForList("select course_cohort_id" + usage
        + " union select course_cohort_id" + allocation + " order by course_cohort_id",
        UUID.class, args.toArray());
  }

  /** {@inheritDoc} */
  @Override
  public UserConsumptionPage userPage(
      UserQuery query, Map<UUID, ? extends Collection<UUID>> eligible, Map<UUID, Integer> ranks) {
    var args = new ArrayList<Object>();
    String cte = usersCte(query, args);
    var courses = new ArrayList<UUID>();
    var users = new ArrayList<UUID>();
    eligible.forEach((course, members) -> members.forEach(user -> {
      courses.add(course);
      users.add(user);
    }));
    if (users.isEmpty()) {
      return new UserConsumptionPage(List.of(), 0);
    }
    args.add(new SqlArrayValue(UUID_TYPE, courses.toArray()));
    args.add(new SqlArrayValue(UUID_TYPE, users.toArray()));
    String reportRows = query.groupByCourse() ? """
          select course_cohort_id as user_id, course_cohort_id, sum(allocated_usd) as allocated_usd,
            sum(cost_usd) as cost_usd, sum(calls) as calls, sum(tokens) as tokens
          from eligible group by course_cohort_id
        """ : "select * from eligible";
    String ranking = rankJoin(query.order(), ranks, args);
    String direction = query.order().descending() ? " desc" : " asc";
    String order = "order by sort_value" + direction + " nulls last, cost_usd desc, user_id, course_cohort_id";
    args.add(query.size());
    args.add(query.offset());
    return jdbc.query(cte + """
        , eligible as (
          select merged.* from merged
          join unnest(?::uuid[], ?::uuid[]) as roster(course_id, member_id)
            on roster.course_id = merged.course_cohort_id and roster.member_id = merged.user_id
        ), report as (
        """ + reportRows + "), page as (select report.*, " + sortValue(query)
        + " as sort_value from report" + ranking + " " + order + " limit ? offset ?) "
        + "select page.*, total.items from (select count(*) as items from report) total "
        + "left join page on true " + order, AiConsumptionRepository::readUserPage, args.toArray());
  }

  private static String rankJoin(ConsumptionOrder order, Map<UUID, Integer> ranks, List<Object> args) {
    String column = switch (order.column()) {
      case USER -> USER_ID;
      case COURSE -> "course_cohort_id";
      default -> null;
    };
    if (column == null) {
      return "";
    }
    var entries = List.copyOf(ranks.entrySet());
    args.add(new SqlArrayValue(UUID_TYPE, entries.stream().map(Map.Entry::getKey).toArray()));
    args.add(new SqlArrayValue("integer", entries.stream().map(Map.Entry::getValue).toArray()));
    return " left join unnest(?::uuid[], ?::integer[]) as ranks(id, position) on ranks.id = report." + column;
  }

  private static String sortValue(UserQuery query) {
    boolean professor = query.role() == ConsumptionRole.PROFESSOR;
    return switch (query.order().column()) {
      case USER, COURSE -> "ranks.position";
      case ALLOCATED -> professor ? "0::numeric" : "allocated_usd";
      case CONSUMED -> COST_USD;
      case REMAINING -> professor ? "0::numeric" : "allocated_usd - cost_usd";
      case CALLS -> "calls";
      case TOKENS -> "tokens";
    };
  }

  private static UserConsumptionPage readUserPage(ResultSet rs) throws SQLException {
    var items = new ArrayList<UserConsumption>();
    long total = 0;
    while (rs.next()) {
      total = rs.getLong("items");
      UUID user = rs.getObject(USER_ID, UUID.class);
      if (user != null) {
        items.add(new UserConsumption(user, rs.getObject("course_cohort_id", UUID.class),
            rs.getBigDecimal("allocated_usd"), rs.getBigDecimal(COST_USD),
            rs.getLong("calls"), rs.getLong("tokens")));
      }
    }
    return new UserConsumptionPage(List.copyOf(items), total);
  }

  /** Une consumo y asignación sin inferir identidad por dominio ni dinero.
   * @param query curso opcional y filtro de IA
   * @param args parámetros JDBC
   * @return CTE de candidatos agregados por usuario/cohorte */
  private String usersCte(UserQuery query, List<Object> args) {
    return "with usage as (select user_id, course_cohort_id, count(*) as calls,"
        + " coalesce(sum(coalesce(input_tokens, 0) + coalesce(output_tokens, 0)), 0) as tokens,"
        + " coalesce(sum(cost_usd), 0) as cost_usd"
        + userUsage(query, args)
        + " group by user_id, course_cohort_id),"
        + " allocation as (select distinct on (course_cohort_id, student_id) course_cohort_id,"
        + " student_id as user_id, allocated_usd" + userAllocation(query, args)
        + " order by course_cohort_id, student_id, created_at desc, id desc),"
        + " merged as (select coalesce(u.user_id, a.user_id) as user_id,"
        + " coalesce(u.course_cohort_id, a.course_cohort_id) as course_cohort_id,"
        + " coalesce(a.allocated_usd, 0) as allocated_usd,"
        + " coalesce(u.calls, 0) as calls, coalesce(u.tokens, 0) as tokens,"
        + " coalesce(u.cost_usd, 0) as cost_usd from usage u full outer join allocation a"
        + " on a.user_id = u.user_id and a.course_cohort_id = u.course_cohort_id)";
  }

  private String userUsage(UserQuery query, List<Object> args) {
    args.add(organizations.organizationFilter());
    return " from llm.ai_call_log where user_id is not null and course_cohort_id is not null"
        + (query.includeNonAi() ? "" : ONLY_AI) + PLATFORM_SPEND + NOT_CALIBRATION + " and " + REPORT_ORGANIZATION
        + optionalCourse(query, args) + optionalUser(query, args, USER_ID);
  }

  private String userAllocation(UserQuery query, List<Object> args) {
    args.add(organizations.organizationFilter());
    return " from llm.student_ai_allocation where true" + ORGANIZATION_FILTER
        + optionalCourse(query, args) + optionalUser(query, args, "student_id");
  }

  private static String optionalUser(UserQuery query, List<Object> args, String column) {
    if (query.userId() == null) {
      return "";
    }
    args.add(query.userId());
    return " and " + column + " = ?";
  }

  private static String optionalCourse(UserQuery query, List<Object> args) {
    if (query.courseCohortId() == null) {
      return "";
    }
    args.add(query.courseCohortId());
    return " and course_cohort_id = ?";
  }

  /**
   * Platform money: leaves out STUDENT and USER keys.
   *
   * @param filter consumption filter
   * @return SQL fragment with the platform spend scope
   */
  private String scope(ConsumptionFilter filter) {
    return activity(filter) + PLATFORM_SPEND;
  }

  /**
   * Physical activity per model: keeps every call whatever the key scope.
   *
   * @param filter consumption filter
   * @return SQL fragment with the activity scope
   */
  private String activity(ConsumptionFilter filter) {
    return (filter.includeNonAi() ? IN_RANGE : IN_RANGE + ONLY_AI) + REPORT_FILTER;
  }

  private Object[] range(ConsumptionFilter filter) {
    return new Object[] {
      Timestamp.from(filter.fromInstant()),
      Timestamp.from(filter.toExclusiveInstant()), organizations.organizationFilter()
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
