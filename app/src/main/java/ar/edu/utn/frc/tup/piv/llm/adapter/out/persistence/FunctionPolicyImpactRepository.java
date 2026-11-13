package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Conteos de solo lectura sobre {@code course_organizations} y las activaciones. */
@Repository
public class FunctionPolicyImpactRepository implements FunctionPolicyImpactPort {
  /** Cursos con activación habilitada, de la organización y la función. */
  private static final String ACTIVATIONS_FROM = " from llm.personal_key_course_activation a"
      + " join llm.course_organizations o on o.course_id = a.course_cohort_id"
      + " where o.organization_id = ? and a.function = ? and a.enabled"
      + " and not exists (select 1 from llm.course_function_policy p where p.organization_id=o.organization_id"
      + " and p.course_cohort_id=a.course_cohort_id and p.function=a.function and p.active)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Organización de la llamada, si hay una enlazada. */
  private final OrganizationScopeContext organizations;

  /**
   * @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param organizationsParam organización de la llamada
   */
  public FunctionPolicyImpactRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public int courses(UUID organizationId) {
    assertScope(organizationId);
    return count("select count(*) from llm.course_organizations where organization_id = ?", organizationId);
  }

  /** {@inheritDoc} */
  @Override
  public int courses(UUID organizationId, ModelFunction function) {
    assertScope(organizationId);
    return count("select count(*) from llm.course_organizations o where o.organization_id=?"
        + " and not exists (select 1 from llm.course_function_policy p where p.organization_id=o.organization_id"
        + " and p.course_cohort_id=o.course_id and p.function=? and p.active)", organizationId,
        function.name().toLowerCase(java.util.Locale.ROOT));
  }

  /** {@inheritDoc} */
  @Override
  public int coursesWithActiveKey(UUID organizationId, ModelFunction function) {
    assertScope(organizationId);
    return use(function)
        .map(use -> count("select count(distinct a.course_cohort_id)" + ACTIVATIONS_FROM, organizationId, use.wire()))
        .orElse(0);
  }

  /** {@inheritDoc} */
  @Override
  public int activeKeys(UUID organizationId, ModelFunction function) {
    assertScope(organizationId);
    return use(function)
        .map(use -> count("select count(*)" + ACTIVATIONS_FROM, organizationId, use.wire()))
        .orElse(0);
  }

  /** {@inheritDoc} */
  @Override
  public int activeKeys(UUID organizationId, ModelFunction function, UUID courseId) {
    assertScope(organizationId);
    return use(function).map(use -> count("select count(*) from llm.personal_key_course_activation a"
        + " where a.organization_id=? and a.course_cohort_id=? and a.function=? and a.enabled",
        organizationId, courseId, use.wire())).orElse(0);
  }

  private int count(String sql, Object... args) {
    Integer total = jdbc.queryForObject(sql, Integer.class, args);
    return total == null ? 0 : total;
  }

  /**
   * La función puede tener key personal si algún uso la invoca con ella.
   *
   * @param function función a consultar
   * @return el uso de key personal de la función, si existe
   */
  private static Optional<PersonalKeyUse> use(ModelFunction function) {
    for (PersonalKeyUse candidate : PersonalKeyUse.values()) {
      if (candidate.function() == function) {
        return Optional.of(candidate);
      }
    }
    return Optional.empty();
  }

  private void assertScope(UUID organizationId) {
    organizations.optionalOrganizationFilter()
        .filter(bound -> !bound.equals(organizationId))
        .ifPresent(bound -> {
          throw new OrganizationScopeContext.OrganizationScopeUnavailableException();
        });
  }
}
