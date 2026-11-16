package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Historial en {@code llm.function_availability_policy_history}: solo
 * inserta; la base rechaza UPDATE y DELETE. */
@Repository
public class FunctionPolicyHistoryRepository implements FunctionPolicyHistoryPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Organización de la llamada, si hay una enlazada. */
  private final OrganizationScopeContext organizations;

  /**
   * @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param organizationsParam organización de la llamada
   */
  public FunctionPolicyHistoryRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public void append(FunctionPolicyHistoryEntry entry) {
    assertScope(entry.organizationId());
    jdbc.update(
        "insert into llm.function_availability_policy_history(organization_id,function,action,previous_mode,"
            + "new_mode,fallback_to_org,fallback_cap_usd,fallback_cap_period,ai_hold_hours,effective_at,actor,"
            + "reason,at,course_cohort_id) values(?,?,?,?,?,?,?,?,?,?,?,?,coalesce(?,now()),?)",
        entry.organizationId(), entry.function().name().toLowerCase(Locale.ROOT), entry.action().name(),
        name(entry.previousMode()), name(entry.newMode()), entry.fallbackToOrganization(), entry.fallbackCapUsd(),
        name(entry.fallbackCapPeriod()), entry.aiHoldHours(), timestamp(entry.effectiveAt()), entry.actor(),
        entry.reason(), timestamp(entry.at()), entry.courseCohortId());
  }

  /** {@inheritDoc} */
  @Override
  public List<FunctionPolicyHistoryEntry> list(UUID organizationId, ModelFunction function) {
    assertScope(organizationId);
    return jdbc.query(
        "select organization_id,function,action,previous_mode,new_mode,fallback_to_org,fallback_cap_usd,"
            + "fallback_cap_period,ai_hold_hours,effective_at,actor,reason,at,course_cohort_id"
            + " from llm.function_availability_policy_history where organization_id=? and function=?"
            + " and course_cohort_id is null order by seq",
        (rs, n) -> map(rs), organizationId, function.name().toLowerCase(Locale.ROOT));
  }

  /** {@inheritDoc} */
  @Override
  public List<FunctionPolicyHistoryEntry> listCourse(UUID organizationId, ModelFunction function, UUID courseId) {
    assertScope(organizationId);
    return jdbc.query("select organization_id,function,action,previous_mode,new_mode,fallback_to_org,fallback_cap_usd,"
        + "fallback_cap_period,ai_hold_hours,effective_at,actor,reason,at,course_cohort_id"
        + " from llm.function_availability_policy_history where organization_id=? and function=?"
        + " and course_cohort_id=? order by seq", (rs, n) -> map(rs), organizationId,
        function.name().toLowerCase(Locale.ROOT), courseId);
  }

  private void assertScope(UUID organizationId) {
    organizations.optionalOrganizationFilter()
        .filter(bound -> !bound.equals(organizationId))
        .ifPresent(bound -> {
          throw new OrganizationScopeContext.OrganizationScopeUnavailableException();
        });
  }

  private static FunctionPolicyHistoryEntry map(ResultSet rs) throws SQLException {
    String previous = rs.getString("previous_mode");
    String next = rs.getString("new_mode");
    String period = rs.getString("fallback_cap_period");
    OffsetDateTime effectiveAt = rs.getObject("effective_at", OffsetDateTime.class);
    return new FunctionPolicyHistoryEntry(
        rs.getObject("organization_id", UUID.class),
        ModelFunction.valueOf(rs.getString("function").toUpperCase(Locale.ROOT)),
        PolicyHistoryAction.valueOf(rs.getString("action")),
        previous == null ? null : FunctionMode.valueOf(previous),
        next == null ? null : FunctionMode.valueOf(next),
        rs.getBoolean("fallback_to_org"),
        rs.getObject("fallback_cap_usd", BigDecimal.class),
        period == null ? null : FallbackCapPeriod.valueOf(period),
        rs.getInt("ai_hold_hours"),
        effectiveAt == null ? null : effectiveAt.toInstant(),
        rs.getObject("actor", UUID.class),
        rs.getString("reason"),
        rs.getObject("at", OffsetDateTime.class).toInstant(),
        rs.getObject("course_cohort_id", UUID.class));
  }

  private static String name(Enum<?> value) {
    return value == null ? null : value.name();
  }

  private static Timestamp timestamp(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }
}
