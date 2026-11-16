package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Lista las retenciones PROVIDER_COST EXPOSED que la resolución
 * administrativa puede cerrar. Una sola sentencia, sin locks, con el reloj
 * de la base que usa la resolución; filtra por la organización dueña de la
 * cuenta, así que otra organización ve una lista vacía. */
final class ProviderCostExposureListing {
  /** Operaciones EXPOSED con su retención y el estado de sus intentos. */
  private static final String SELECT = """
      select o.id, o.generation, o.function_key, o.request_id, o.created_at, o.lease_expires_at, a.student_id,
        o.lease_expires_at > clock_timestamp() as lease_active, r.closed_at is not null as request_closed,
        coalesce(sum(b.held_usd), 0) as held_usd, count(l.id) as attempts,
        coalesce(bool_or(l.attempt_state = 'AUTHORIZED'), false) as authorized,
        coalesce(bool_or(b.held_usd > 0
          and (l.input_tokens is not null or l.output_tokens is not null)), false) as usage_known,
        count(*) over () as total
      from llm.gateway_economic_operations o
      join llm.gateway_economic_accounts a on a.id = o.account_id
      join llm.gateway_economic_requests r on r.id = o.billing_request_id
      left join llm.ai_call_log l on l.economic_operation_id = o.id
      left join llm.gateway_economic_attempt_balances b on b.attempt_id = l.id
      where a.organization_id = ? and a.course_cohort_id = ?
        and o.state = 'EXPOSED' and o.settlement_mode = 'PROVIDER_COST'
      group by o.id, a.student_id, r.closed_at
      order by o.created_at, o.id
      limit ?
      """;
  /** JDBC de lectura. */
  private final JdbcTemplate jdbc;

  ProviderCostExposureListing(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  ExposureResolutionPort.Exposures list(ExposureResolutionPort.Query query) {
    var items = new ArrayList<ExposureResolutionPort.Exposure>();
    long[] total = {0};
    jdbc.query(SELECT, rs -> {
      total[0] = rs.getLong("total");
      items.add(exposure(rs));
    }, query.organizationId(), query.courseCohortId(), query.limit());
    return new ExposureResolutionPort.Exposures(total[0], items);
  }

  private static ExposureResolutionPort.Exposure exposure(ResultSet rs) throws SQLException {
    var origin = new ExposureResolutionPort.Origin(rs.getObject("student_id", UUID.class), rs.getString("function_key"),
        rs.getString("request_id"));
    var held = rs.getBigDecimal("held_usd");
    var timeline = new ExposureResolutionPort.Timeline(rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("lease_expires_at").toInstant());
    return new ExposureResolutionPort.Exposure(rs.getObject("id", UUID.class), rs.getLong("generation"), origin,
        new ExposureResolutionPort.Retention(held, rs.getInt("attempts")), timeline, blocker(rs, held.signum() > 0));
  }

  // Mismo orden de verificación que ProviderCostExposureResolutions.
  private static ExposureResolutionPort.Blocker blocker(ResultSet rs, boolean holds) throws SQLException {
    if (rs.getBoolean("lease_active") || !rs.getBoolean("request_closed") || rs.getBoolean("authorized")) {
      return ExposureResolutionPort.Blocker.IN_FLIGHT;
    }
    if (rs.getBoolean("usage_known")) {
      return ExposureResolutionPort.Blocker.USAGE_KNOWN;
    }
    return holds ? null : ExposureResolutionPort.Blocker.NOT_EXPOSED;
  }
}
