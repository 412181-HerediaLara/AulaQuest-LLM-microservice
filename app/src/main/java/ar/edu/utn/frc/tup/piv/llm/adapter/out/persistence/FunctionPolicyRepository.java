package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingFallback;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Política por función en {@code llm.function_availability_policy}. Nunca
 * borra filas: el cambio programado se limpia, la fila queda. Escribe con la
 * versión leída y 0 filas afectadas es un conflicto.
 */
@Repository
public class FunctionPolicyRepository implements FunctionPolicyPort {
  /** Prefijo SQL de consultas. */
  private static final String SELECT_COLUMNS = "select ";
  /** Columnas de la política, en el orden del insert. */
  private static final String COLUMNS = "organization_id,function,mode,fallback_to_org,fallback_cap_usd,"
      + "fallback_cap_period,ai_hold_hours,pending_mode,pending_effective_at,pending_requested_by,"
      + "pending_requested_at,pending_fallback_to_org,pending_fallback_cap_usd,pending_fallback_cap_period,"
      + "version,updated_by,updated_at";

  /** Promueve el respaldo programado; NULL mantiene el vigente. */
  static final String PROMOTE_PENDING_FALLBACK =
      "fallback_to_org=coalesce(pending_fallback_to_org,fallback_to_org),"
      + "fallback_cap_usd=case when pending_fallback_to_org is null then fallback_cap_usd"
      + " else pending_fallback_cap_usd end,"
      + "fallback_cap_period=case when pending_fallback_to_org is null then fallback_cap_period"
      + " else pending_fallback_cap_period end,";
  /** Limpia el respaldo programado. */
  static final String CLEAR_PENDING_FALLBACK =
      "pending_fallback_to_org=null,pending_fallback_cap_usd=null,pending_fallback_cap_period=null,";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Organización de la llamada, si hay una enlazada. */
  private final OrganizationScopeContext organizations;

  /**
   * @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param organizationsParam organización de la llamada
   */
  public FunctionPolicyRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<FunctionAvailabilityPolicy> find(UUID organizationId, ModelFunction function) {
    assertScope(organizationId);
    return jdbc
        .query(SELECT_COLUMNS + COLUMNS + " from llm.function_availability_policy where organization_id=? and function=?",
            (rs, n) -> map(rs), organizationId, key(function))
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<FunctionAvailabilityPolicy> findCourse(
      UUID organizationId, UUID courseId, ModelFunction function) {
    assertScope(organizationId);
    return jdbc.query(SELECT_COLUMNS + COLUMNS + " from llm.course_function_policy"
        + " where organization_id=? and course_cohort_id=? and function=? and active",
        (rs, n) -> map(rs), organizationId, courseId, key(function)).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<FunctionAvailabilityPolicy> findCourseAt(
      UUID organizationId, UUID courseId, ModelFunction function, Instant now) {
    assertScope(organizationId);
    return jdbc.query(SELECT_COLUMNS + COLUMNS + " from llm.course_function_policy"
        + " where organization_id=? and course_cohort_id=? and function=? and active"
        + " and not (pending_removal and pending_effective_at<=?)",
        (rs, n) -> map(rs), organizationId, courseId, key(function), Timestamp.from(now)).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public int countCourseExceptions(UUID organizationId, ModelFunction function) {
    assertScope(organizationId);
    Integer count = jdbc.queryForObject(SELECT_COLUMNS + "count(*) from llm.course_function_policy"
        + " where organization_id=? and function=? and active", Integer.class, organizationId, key(function));
    return count == null ? 0 : count;
  }

  /** {@inheritDoc} */
  @Override
  public List<FunctionAvailabilityPolicy> findAll(UUID organizationId) {
    assertScope(organizationId);
    return jdbc.query(SELECT_COLUMNS + COLUMNS + " from llm.function_availability_policy where organization_id=?"
        + " order by function", (rs, n) -> map(rs), organizationId);
  }

  /** {@inheritDoc} */
  @Override
  public FunctionAvailabilityPolicy save(FunctionAvailabilityPolicy policy) {
    UUID organizationId = policy.organizationId();
    assertScope(organizationId);
    if (policy.version() == 0) {
      insert(policy, null);
    } else {
      int rows = jdbc.update(
          "update llm.function_availability_policy set mode=?,fallback_to_org=?,fallback_cap_usd=?,"
              + "fallback_cap_period=?,ai_hold_hours=?,version=version+1,updated_by=?,updated_at=now()"
              + " where organization_id=? and function=? and version=?",
          modeName(policy.mode()), policy.fallbackToOrganization(), policy.fallbackCapUsd(),
          periodName(policy.fallbackCapPeriod()), policy.aiHoldHours(), policy.updatedBy(),
          organizationId, key(policy.function()), policy.version());
      conflictUnless(rows == 1, organizationId, policy.function(), policy.version());
    }
    return reload(organizationId, policy.function());
  }

  /** {@inheritDoc} */
  @Override
  public FunctionAvailabilityPolicy schedulePending(
      UUID organizationId, ModelFunction function, PendingModeChange pending, int expectedVersion) {
    assertScope(organizationId);
    if (expectedVersion == 0) {
      insert(FunctionAvailabilityPolicy.defaultFor(organizationId, function), pending);
    } else {
      int rows = jdbc.update(
          "update llm.function_availability_policy set pending_mode=?,pending_effective_at=?,"
              + "pending_requested_by=?,pending_requested_at=?,pending_fallback_to_org=?,pending_fallback_cap_usd=?,"
              + "pending_fallback_cap_period=?,version=version+1,updated_by=?,updated_at=now()"
              + " where organization_id=? and function=? and version=?",
          pending.mode().name(), Timestamp.from(pending.effectiveAt()), pending.requestedBy(),
          Timestamp.from(pending.requestedAt()), pendingFallbackOn(pending), pendingCap(pending),
          pendingPeriod(pending), pending.requestedBy(), organizationId, key(function), expectedVersion);
      conflictUnless(rows == 1, organizationId, function, expectedVersion);
    }
    return reload(organizationId, function);
  }

  /** {@inheritDoc} */
  @Override
  public FunctionAvailabilityPolicy clearPending(
      UUID organizationId, ModelFunction function, UUID actor, int expectedVersion) {
    assertScope(organizationId);
    int rows = jdbc.update(
        "update llm.function_availability_policy set pending_mode=null,pending_effective_at=null,"
            + "pending_requested_by=null,pending_requested_at=null," + CLEAR_PENDING_FALLBACK
            + "version=version+1,updated_by=?,updated_at=now()"
            + " where organization_id=? and function=? and version=?",
        actor, organizationId, key(function), expectedVersion);
    conflictUnless(rows == 1, organizationId, function, expectedVersion);
    return reload(organizationId, function);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<FunctionAvailabilityPolicy> lockNextDue(Instant now) {
    return jdbc
        .query(SELECT_COLUMNS + COLUMNS + " from llm.function_availability_policy where pending_mode is not null"
            + " and pending_effective_at <= ? order by pending_effective_at, organization_id, function"
            + " limit 1 for update skip locked", (rs, n) -> map(rs), Timestamp.from(now))
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public FunctionAvailabilityPolicy applyPending(
      UUID organizationId, ModelFunction function, int expectedVersion) {
    assertScope(organizationId);
    int rows = jdbc.update(
        "update llm.function_availability_policy set mode=pending_mode," + PROMOTE_PENDING_FALLBACK
            + "pending_mode=null,pending_effective_at=null,pending_requested_by=null,pending_requested_at=null,"
            + CLEAR_PENDING_FALLBACK
            + "version=version+1,updated_by=null,updated_at=now()"
            + " where organization_id=? and function=? and version=? and pending_mode is not null",
        organizationId, key(function), expectedVersion);
    conflictUnless(rows == 1, organizationId, function, expectedVersion);
    return reload(organizationId, function);
  }

  private void insert(FunctionAvailabilityPolicy policy, PendingModeChange pending) {
    try {
      jdbc.update(
          "insert into llm.function_availability_policy(" + COLUMNS + ") values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,?,now())",
          policy.organizationId(), key(policy.function()), modeName(policy.mode()),
          policy.fallbackToOrganization(), policy.fallbackCapUsd(), periodName(policy.fallbackCapPeriod()),
          policy.aiHoldHours(),
          pending == null ? null : pending.mode().name(),
          pending == null ? null : Timestamp.from(pending.effectiveAt()),
          pending == null ? null : pending.requestedBy(),
          pending == null ? null : Timestamp.from(pending.requestedAt()),
          pendingFallbackOn(pending), pendingCap(pending), pendingPeriod(pending),
          pending == null ? policy.updatedBy() : pending.requestedBy());
    } catch (DuplicateKeyException e) {
      throw new FunctionPolicyConflictException(
          policy.organizationId(), policy.function(), 0, e);
    }
  }

  private FunctionAvailabilityPolicy reload(UUID organizationId, ModelFunction function) {
    return find(organizationId, function).orElseThrow();
  }

  private static void conflictUnless(boolean applied, UUID organizationId, ModelFunction function, int version) {
    if (!applied) {
      throw new FunctionPolicyConflictException(
          organizationId, function, version, null);
    }
  }

  /** Sin organización enlazada (worker) pasa; con una, debe ser la pedida.
   * @param organizationId organización de la política pedida */
  private void assertScope(UUID organizationId) {
    organizations.optionalOrganizationFilter()
        .filter(bound -> !bound.equals(organizationId))
        .ifPresent(bound -> {
          throw new OrganizationScopeContext.OrganizationScopeUnavailableException();
        });
  }

  private static FunctionAvailabilityPolicy map(ResultSet rs) throws SQLException {
    String pendingMode = rs.getString("pending_mode");
    PendingModeChange pending = pendingMode == null ? null : new PendingModeChange(
        FunctionMode.valueOf(pendingMode),
        rs.getObject("pending_effective_at", OffsetDateTime.class).toInstant(),
        rs.getObject("pending_requested_by", UUID.class),
        rs.getObject("pending_requested_at", OffsetDateTime.class).toInstant(),
        pendingFallback(rs));
    String mode = rs.getString("mode");
    String period = rs.getString("fallback_cap_period");
    // wasNull() se refiere a la última columna leída: va justo después de getInt.
    int hold = rs.getInt("ai_hold_hours");
    boolean holdIsNull = rs.wasNull();
    return new FunctionAvailabilityPolicy(
        rs.getObject("organization_id", UUID.class),
        ModelFunction.valueOf(rs.getString("function").toUpperCase(Locale.ROOT)),
        mode == null ? null : FunctionMode.valueOf(mode),
        rs.getBoolean("fallback_to_org"),
        rs.getObject("fallback_cap_usd", BigDecimal.class),
        period == null ? null : FallbackCapPeriod.valueOf(period),
        holdIsNull ? FunctionAvailabilityPolicy.DEFAULT_AI_HOLD_HOURS : hold,
        pending,
        rs.getInt("version"),
        rs.getObject("updated_by", UUID.class),
        rs.getObject("updated_at", OffsetDateTime.class).toInstant());
  }

  /** Lee el respaldo programado; sin él, el pendiente mantiene el vigente.
   * @param rs fila de una política (de organización o de curso)
   * @return el respaldo programado, o {@code null}
   * @throws SQLException si falla la lectura */
  static PendingFallback pendingFallback(ResultSet rs) throws SQLException {
    boolean on = rs.getBoolean("pending_fallback_to_org");
    if (rs.wasNull()) {
      return null;
    }
    String period = rs.getString("pending_fallback_cap_period");
    return new PendingFallback(on, rs.getObject("pending_fallback_cap_usd", BigDecimal.class),
        period == null ? null : FallbackCapPeriod.valueOf(period));
  }

  /** @param pending cambio programado, o {@code null}
   * @return el respaldo programado, o {@code null} si mantiene el vigente */
  static Boolean pendingFallbackOn(PendingModeChange pending) {
    return pending == null || pending.fallback() == null ? null : pending.fallback().toOrganization();
  }

  /** @param pending cambio programado, o {@code null}
   * @return el tope programado, o {@code null} */
  static BigDecimal pendingCap(PendingModeChange pending) {
    return pending == null || pending.fallback() == null ? null : pending.fallback().capUsd();
  }

  /** @param pending cambio programado, o {@code null}
   * @return el período del tope programado, o {@code null} */
  static String pendingPeriod(PendingModeChange pending) {
    return pending == null || pending.fallback() == null ? null : periodName(pending.fallback().capPeriod());
  }

  private static String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  private static String modeName(FunctionMode mode) {
    return mode == null ? null : mode.name();
  }

  private static String periodName(FallbackCapPeriod period) {
    return period == null ? null : period.name();
  }
}
