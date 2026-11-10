package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackUsagePort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Informe del respaldo. El ledger pone período, gasto y tope; el registro
 * de llamadas pone las ORG_FALLBACK de ese período. Solo lee, sin user_id.
 */
@Repository
public class FallbackUsageRepository implements FallbackUsagePort {
  /** El período de cada llamada se calcula en UTC, como {@code period_key}. */
  private static final String SQL = "select s.function, s.course_cohort_id, s.period_key, s.spent_usd, s.cap_usd,"
      + " (select count(*) from llm.ai_call_log l"
      + "   where l.organization_id = s.organization_id and l.course_cohort_id = s.course_cohort_id"
      + "   and l.function_key = upper(s.function) and l.routing_reason = 'ORG_FALLBACK'"
      + "   and (s.period_key = 'COURSE' or to_char(l.occurred_at at time zone 'UTC',"
      + "     case when s.period_key like '%-W%' then 'IYYY-\"W\"IW' else 'YYYY-MM' end) = s.period_key)"
      + " ) as calls_fallback"
      + " from llm.course_fallback_spend s where s.organization_id = ?"
      + " and (?::text is null or s.function = ?)"
      + " and (?::timestamptz is null or s.updated_at >= ?)"
      + " and (?::timestamptz is null or s.updated_at < ?)"
      + " order by s.period_key desc, s.function, s.course_cohort_id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public FallbackUsageRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<Row> usage(UUID organizationId, String function, Instant from, Instant toExclusive) {
    Timestamp start = from == null ? null : Timestamp.from(from);
    Timestamp end = toExclusive == null ? null : Timestamp.from(toExclusive);
    return jdbc.query(SQL, (rs, row) -> new Row(rs.getString("function"),
        rs.getObject("course_cohort_id", UUID.class), rs.getString("period_key"), rs.getLong("calls_fallback"),
        rs.getBigDecimal("spent_usd"), rs.getBigDecimal("cap_usd")),
        organizationId, function, function, start, start, end, end);
  }
}
