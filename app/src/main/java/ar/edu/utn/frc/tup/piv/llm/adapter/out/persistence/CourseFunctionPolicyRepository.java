package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyConflictException;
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

/** Persistencia optimista de excepciones por curso, con baja lógica. */
@Repository
public class CourseFunctionPolicyRepository implements CourseFunctionPolicyPort {
  /** Prefijo de lectura para las excepciones. */
  private static final String SELECT_FIELDS = "select ";
  /** Tabla de excepciones por curso. */
  private static final String TABLE = " from llm.course_function_policy";
  /** Una fila afectada representa una escritura válida. */
  private static final int ONE_ROW = 1;
  /** Campos comunes de lectura. */
  private static final String FIELDS = "organization_id,course_cohort_id,function,mode,fallback_to_org,"
      + "fallback_cap_usd,fallback_cap_period,ai_hold_hours,pending_mode,pending_effective_at,"
      + "pending_requested_by,pending_requested_at,pending_fallback_to_org,pending_fallback_cap_usd,"
      + "pending_fallback_cap_period,pending_removal,active,deactivated_at,deactivated_by,"
      + "deactivation_reason,version,updated_by,updated_at";
  /** JDBC de la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Alcance de organización del request. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso JDBC
   * @param organizationsParam filtro del tenant */
  public CourseFunctionPolicyRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CourseFunctionPolicyException> find(UUID organizationId, UUID courseId, ModelFunction function) {
    assertScope(organizationId);
    return jdbc.query(SELECT_FIELDS + FIELDS + TABLE
        + " where organization_id=? and course_cohort_id=? and function=? and active",
        CourseFunctionPolicyRepository::map, organizationId, courseId, key(function)).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CourseFunctionPolicyException> findAny(UUID organizationId, UUID courseId, ModelFunction function) {
    assertScope(organizationId);
    return jdbc.query(SELECT_FIELDS + FIELDS + TABLE
        + " where organization_id=? and course_cohort_id=? and function=?",
        CourseFunctionPolicyRepository::map, organizationId, courseId, key(function)).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<CourseFunctionPolicyException> findAll(UUID organizationId, ModelFunction function) {
    assertScope(organizationId);
    return jdbc.query(SELECT_FIELDS + FIELDS + TABLE
        + " where organization_id=? and function=? and (active or pending_mode is not null) order by course_cohort_id",
        CourseFunctionPolicyRepository::map, organizationId, key(function));
  }

  /** {@inheritDoc} */
  @Override
  public CourseFunctionPolicyException save(UUID courseId, FunctionAvailabilityPolicy policy, int expectedVersion) {
    assertScope(policy.organizationId());
    if (expectedVersion == 0) {
      try {
        jdbc.update("insert into llm.course_function_policy(organization_id,course_cohort_id,function,mode,"
            + "fallback_to_org,fallback_cap_usd,fallback_cap_period,ai_hold_hours,version,updated_by,updated_at)"
            + " values(?,?,?,?,?,?,?,?,1,?,now())", policy.organizationId(), courseId, key(policy.function()),
            policy.mode().name(), policy.fallbackToOrganization(), policy.fallbackCapUsd(),
            name(policy.fallbackCapPeriod()), policy.aiHoldHours(), policy.updatedBy());
      } catch (DuplicateKeyException conflict) {
        throw new FunctionPolicyConflictException(policy.organizationId(), policy.function(), 0, conflict);
      }
    } else {
      int rows = jdbc.update("update llm.course_function_policy set mode=?,fallback_to_org=?,fallback_cap_usd=?,"
          + "fallback_cap_period=?,ai_hold_hours=?,pending_mode=null,pending_effective_at=null,"
          + "pending_requested_by=null,pending_requested_at=null," + FunctionPolicyRepository.CLEAR_PENDING_FALLBACK
          + "pending_removal=false,active=true,"
          + "deactivated_at=null,deactivated_by=null,deactivation_reason=null,version=version+1,updated_by=?,"
          + "updated_at=now() where organization_id=? and course_cohort_id=? and function=? and version=?",
          policy.mode().name(), policy.fallbackToOrganization(), policy.fallbackCapUsd(), name(policy.fallbackCapPeriod()),
          policy.aiHoldHours(), policy.updatedBy(), policy.organizationId(), courseId, key(policy.function()),
          expectedVersion);
      conflictUnless(rows, policy.organizationId(), policy.function(), expectedVersion);
    }
    return find(policy.organizationId(), courseId, policy.function()).orElseThrow();
  }

  /** {@inheritDoc} */
  @Override
  public CourseFunctionPolicyException schedule(Schedule request) {
    UUID courseId = request.courseId();
    FunctionAvailabilityPolicy policy = request.policy();
    PendingModeChange pending = request.pending();
    boolean removal = request.removal();
    int expectedVersion = request.expectedVersion();
    assertScope(policy.organizationId());
    if (expectedVersion == 0) {
      try {
        jdbc.update("insert into llm.course_function_policy(organization_id,course_cohort_id,function,mode,"
          + "fallback_to_org,fallback_cap_usd,fallback_cap_period,ai_hold_hours,pending_mode,"
          + "pending_effective_at,pending_requested_by,pending_requested_at,pending_fallback_to_org,"
          + "pending_fallback_cap_usd,pending_fallback_cap_period,pending_removal,active,deactivated_at,"
          + "version,updated_by,updated_at)"
          + " values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,false,now(),1,?,now())", policy.organizationId(), courseId,
          key(policy.function()), policy.mode().name(), policy.fallbackToOrganization(), policy.fallbackCapUsd(),
          name(policy.fallbackCapPeriod()), policy.aiHoldHours(), pending.mode().name(),
          Timestamp.from(pending.effectiveAt()), pending.requestedBy(), Timestamp.from(pending.requestedAt()),
          FunctionPolicyRepository.pendingFallbackOn(pending), FunctionPolicyRepository.pendingCap(pending),
          FunctionPolicyRepository.pendingPeriod(pending), removal, pending.requestedBy());
      } catch (DuplicateKeyException conflict) {
        throw new FunctionPolicyConflictException(policy.organizationId(), policy.function(), 0, conflict);
      }
    } else {
      int rows = jdbc.update("update llm.course_function_policy set mode=?,fallback_to_org=?,fallback_cap_usd=?,"
          + "fallback_cap_period=?,ai_hold_hours=?,pending_mode=?,pending_effective_at=?,pending_requested_by=?,"
          + "pending_requested_at=?,pending_fallback_to_org=?,pending_fallback_cap_usd=?,"
          + "pending_fallback_cap_period=?,pending_removal=?,version=version+1,updated_by=?,updated_at=now()"
          + " where organization_id=? and course_cohort_id=? and function=? and version=?",
          policy.mode().name(), policy.fallbackToOrganization(), policy.fallbackCapUsd(), name(policy.fallbackCapPeriod()),
          policy.aiHoldHours(), pending.mode().name(), Timestamp.from(pending.effectiveAt()), pending.requestedBy(),
          Timestamp.from(pending.requestedAt()), FunctionPolicyRepository.pendingFallbackOn(pending),
          FunctionPolicyRepository.pendingCap(pending), FunctionPolicyRepository.pendingPeriod(pending), removal,
          pending.requestedBy(), policy.organizationId(), courseId,
          key(policy.function()), expectedVersion);
      conflictUnless(rows, policy.organizationId(), policy.function(), expectedVersion);
    }
    return findAny(policy.organizationId(), courseId, policy.function()).orElseThrow();
  }

  /** {@inheritDoc} */
  @Override
  public CourseFunctionPolicyException remove(Removal request) {
    UUID courseId = request.courseId();
    UUID organizationId = request.organizationId();
    ModelFunction function = request.function();
    UUID actor = request.actor();
    String reason = request.reason();
    int expectedVersion = request.expectedVersion();
    assertScope(organizationId);
    int rows = jdbc.update("update llm.course_function_policy set active=false,deactivated_at=now(),"
        + "deactivated_by=?,deactivation_reason=?,pending_mode=null,pending_effective_at=null,"
        + "pending_requested_by=null,pending_requested_at=null," + FunctionPolicyRepository.CLEAR_PENDING_FALLBACK
        + "pending_removal=false,version=version+1,"
        + "updated_by=?,updated_at=now() where organization_id=? and course_cohort_id=? and function=?"
        + " and active and version=?", actor, reason, actor, organizationId, courseId, key(function), expectedVersion);
    conflictUnless(rows, organizationId, function, expectedVersion);
    return loadIncludingInactive(organizationId, courseId, function);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CourseFunctionPolicyException> lockNextDue(Instant now) {
    return jdbc.query(SELECT_FIELDS + FIELDS + TABLE + " where pending_mode is not null"
        + " and pending_effective_at<=? order by pending_effective_at,organization_id,course_cohort_id,function"
        + " limit 1 for update skip locked", CourseFunctionPolicyRepository::map, Timestamp.from(now))
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public CourseFunctionPolicyException applyPending(Apply request) {
    UUID courseId = request.courseId();
    UUID organizationId = request.organizationId();
    ModelFunction function = request.function();
    int expectedVersion = request.expectedVersion();
    assertScope(organizationId);
    int rows = jdbc.update("update llm.course_function_policy set mode=pending_mode,"
        + FunctionPolicyRepository.PROMOTE_PENDING_FALLBACK + "pending_mode=null,"
        + "pending_effective_at=null,pending_requested_by=null,pending_requested_at=null,"
        + FunctionPolicyRepository.CLEAR_PENDING_FALLBACK
        + "active=not pending_removal,deactivated_at=case when pending_removal then now() else null end,"
        + "deactivated_by=case when pending_removal then pending_requested_by else null end,"
        + "deactivation_reason=case when pending_removal then 'Baja programada aplicada' else null end,"
        + "pending_removal=false,version=version+1,updated_by=null,updated_at=now()"
        + " where organization_id=? and course_cohort_id=? and function=? and version=? and pending_mode is not null",
        organizationId, courseId, key(function), expectedVersion);
    conflictUnless(rows, organizationId, function, expectedVersion);
    return loadIncludingInactive(organizationId, courseId, function);
  }

  private CourseFunctionPolicyException loadIncludingInactive(UUID organizationId, UUID courseId,
      ModelFunction function) {
    return jdbc.query(SELECT_FIELDS + FIELDS + TABLE
        + " where organization_id=? and course_cohort_id=? and function=?",
        CourseFunctionPolicyRepository::map, organizationId, courseId, key(function)).stream().findFirst().orElseThrow();
  }

  private void assertScope(UUID organizationId) {
    organizations.optionalOrganizationFilter().filter(bound -> !bound.equals(organizationId)).ifPresent(bound -> {
      throw new OrganizationScopeContext.OrganizationScopeUnavailableException();
    });
  }

  private static CourseFunctionPolicyException map(ResultSet rs, int ignored) throws SQLException {
    String pendingMode = rs.getString("pending_mode");
    PendingModeChange pending = pendingMode == null ? null : new PendingModeChange(FunctionMode.valueOf(pendingMode),
        rs.getObject("pending_effective_at", OffsetDateTime.class).toInstant(),
        rs.getObject("pending_requested_by", UUID.class),
        rs.getObject("pending_requested_at", OffsetDateTime.class).toInstant(),
        FunctionPolicyRepository.pendingFallback(rs));
    String mode = rs.getString("mode");
    String period = rs.getString("fallback_cap_period");
    var policy = new FunctionAvailabilityPolicy(rs.getObject("organization_id", UUID.class),
        ModelFunction.valueOf(rs.getString("function").toUpperCase(Locale.ROOT)),
        mode == null ? null : FunctionMode.valueOf(mode), rs.getBoolean("fallback_to_org"),
        rs.getObject("fallback_cap_usd", BigDecimal.class), period == null ? null : FallbackCapPeriod.valueOf(period),
        rs.getInt("ai_hold_hours"), pending, rs.getInt("version"), rs.getObject("updated_by", UUID.class),
        rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    OffsetDateTime deactivatedAt = rs.getObject("deactivated_at", OffsetDateTime.class);
    return new CourseFunctionPolicyException(policy.organizationId(), rs.getObject("course_cohort_id", UUID.class),
        policy.function(), policy, rs.getBoolean("active"), rs.getBoolean("pending_removal"),
        deactivatedAt == null ? null : deactivatedAt.toInstant(), rs.getObject("deactivated_by", UUID.class),
        rs.getString("deactivation_reason"));
  }

  private static void conflictUnless(int rows, UUID org, ModelFunction function, int version) {
    if (rows != ONE_ROW) {
      throw new FunctionPolicyConflictException(org, function, version, null);
    }
  }

  private static String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  private static String name(Enum<?> value) {
    return value == null ? null : value.name();
  }
}
