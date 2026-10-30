package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel.Call;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditCallQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Agregado por intento sin multiplicar tokens por revisiones del ledger. */
@Repository
public class JdbcCreditCallQueryAdapter implements CreditCallQueryPort {
  /** Cota técnica de reporte. */
  private static final int READ_TIMEOUT = 10;
  /** Columnas fijas, nunca suministradas por el cliente. */
  private static final Map<String, String> IDS = Map.of("course_cohort_id", "l.course_cohort_id",
      "attributed_user_id", "l.user_id", "financial_student_id", "a.student_id",
      "deployment_id", "l.deployment_id", "attempt_id", "l.id", "operation_id", "l.gateway_operation_id");
  /** Snapshot histórico, no precio actual ni configuración de credencial. */
  private static final String SELECT = """
      select l.*, o.settlement_mode, a.student_id financial_student_id,
        case when o.settlement_mode='PROVIDER_COST' and a.kind='STUDENT'
          then coalesce(e.posted,0) else null end student_posted, coalesce(e.revisions,0) revisions
      from llm.ai_call_log l
      left join llm.gateway_economic_operations o on o.id=l.economic_operation_id
      left join llm.gateway_economic_accounts a on a.id=o.account_id
      left join lateral (select sum(delta_usd) posted,count(*) revisions
        from llm.gateway_economic_entries where attempt_id=l.id) e on true
      where l.occurred_at>=:from and l.occurred_at<:until and l.occurred_at<=:watermark
      """;
  /** Acceso propio. */
  private final NamedParameterJdbcTemplate jdbc;
  /** Snapshot corto por página. */
  private final TransactionTemplate reads;
  /** Trusted organization; never supplied through report filters. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam JDBC propio
   * @param manager transacciones existentes */
  public JdbcCreditCallQueryAdapter(NamedParameterJdbcTemplate jdbcParam, PlatformTransactionManager manager) {
    this(jdbcParam, manager, new OrganizationScopeContext("off"));
  }

  /** @param jdbcParam database access
   * @param manager transaction manager
   * @param organizationsParam trusted organization context */
  @Autowired
  public JdbcCreditCallQueryAdapter(NamedParameterJdbcTemplate jdbcParam, PlatformTransactionManager manager,
      OrganizationScopeContext organizationsParam) {
    jdbc = jdbcParam;
    organizations = organizationsParam;
    reads = new TransactionTemplate(manager);
    reads.setReadOnly(true);
    reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    reads.setTimeout(READ_TIMEOUT);
  }

  /** {@inheritDoc} */
  @Override
  public CreditReadModel.Calls calls(CreditCallQuery query) {
    return reads.execute(status -> page(query));
  }

  private CreditReadModel.Calls page(CreditCallQuery query) {
    Instant now = jdbc.queryForObject("select statement_timestamp()", new MapSqlParameterSource(), Timestamp.class).toInstant();
    UUID organization = organizations.organizationFilter();
    String context = query.period() + "|" + new TreeMap<>(query.filters());
    String binding = CreditPageCursor.binding(organization == null ? context : organization + "|" + context);
    var position = CreditPageCursor.decode(query.cursor(), binding, now);
    var params = new MapSqlParameterSource("from", Timestamp.from(query.period().fromInstant()))
        .addValue("until", Timestamp.from(query.period().toExclusiveInstant()))
        .addValue("watermark", Timestamp.from(position.watermark()))
        .addValue("organization", organization);
    String sql = SELECT + " and l.organization_id is not distinct from coalesce(:organization::uuid, l.organization_id)"
        + filters(query, params);
    if (position.id() != null) {
      params.addValue("after_id", uuid(position.id())).addValue("after_at", Timestamp.from(position.at()));
      Integer found = jdbc.queryForObject("select count(*) from (" + sql
          + ") matching where id=:after_id and occurred_at=:after_at", params, Integer.class);
      if (found == null || found != 1) {
        throw CreditPageCursor.invalid();
      }
      sql += " and (l.occurred_at<:after_at or (l.occurred_at=:after_at and l.id<:after_id))";
    }
    params.addValue("limit", query.limit() + 1);
    List<Call> rows = jdbc.query(sql + " order by l.occurred_at desc,l.id desc limit :limit",
        params, (rs, row) -> call(rs));
    boolean more = rows.size() > query.limit();
    var page = more ? List.copyOf(rows.subList(0, query.limit())) : List.copyOf(rows);
    String cursor = more ? CreditPageCursor.encode(binding, new CreditPageCursor.Position(
        position.watermark(), page.getLast().at(), page.getLast().id().toString())) : null;
    return new CreditReadModel.Calls(now, page, cursor);
  }

  private static String filters(CreditCallQuery query, MapSqlParameterSource params) {
    StringBuilder sql = new StringBuilder();
    query.filters().forEach((key, value) -> {
      String column = IDS.get(key);
      if (column != null) {
        params.addValue(key, UUID.fromString(value));
      } else {
        column = "l." + key;
        params.addValue(key, value);
      }
      sql.append(" and ").append(column).append("=:").append(key);
    });
    return sql.toString();
  }

  private static UUID uuid(String value) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException malformed) {
      throw new InvalidConsumptionParameterException(
          "cursor", "Cursor inválido o ajeno a la consulta", malformed);
    }
  }

  private static Call call(ResultSet rs) throws SQLException {
    Timestamp effective = rs.getTimestamp("price_effective_from");
    var target = new CreditReadModel.Target(rs.getString("provider"), rs.getString("model"),
        rs.getObject("deployment_id", UUID.class), rs.getString("credential_scope"));
    var price = new CreditReadModel.Price(rs.getBigDecimal("price_input_per_1k"), rs.getBigDecimal("price_output_per_1k"),
        rs.getString("price_source"), effective == null ? null : effective.toInstant());
    var usage = new CreditReadModel.UsageEvidence(rs.getObject("input_tokens", Integer.class),
        rs.getObject("output_tokens", Integer.class), rs.getString("usage_quality"));
    var cost = new CreditReadModel.CostEvidence(rs.getBigDecimal("cost_usd"), rs.getString("cost_quality"),
        rs.getString("outcome"), rs.getString("attempt_state"));
    var link = new CreditReadModel.Link(rs.getString("settlement_mode"), rs.getObject("financial_student_id", UUID.class),
        rs.getBigDecimal("student_posted"), rs.getLong("revisions"));
    var origin = new CreditReadModel.Origin(rs.getObject("id", UUID.class), rs.getObject("gateway_operation_id", UUID.class),
        "AI_CALL_LOG", null, rs.getString("request_id"), rs.getString("traceparent"));
    return new Call(rs.getObject("id", UUID.class), rs.getTimestamp("occurred_at").toInstant(),
        rs.getObject("attempt_sequence", Integer.class),
        new CreditReadModel.Attribution(rs.getString("domain"), rs.getObject("user_id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class)),
        new CreditReadModel.CallEvidence(target, price, new CreditReadModel.Physical(usage, cost), link, origin));
  }
}
