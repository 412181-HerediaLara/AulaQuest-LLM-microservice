package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Organization that a service-token call to Courses must state. The shared
 * provider binds the organization into the signed service token, and the
 * Gateway writes that claim to {@code X-Organization-Id}. The {@code
 * organization_id} query parameter is a comparator only, so every org-scoped
 * Courses read made with the M2M token sends the same organization in both.
 */
@Component
public class CourseCallOrganization {
  /** Query parameter Courses reads for a service principal. */
  public static final String ORGANIZATION_PARAM = OrganizationScopeContext.ORGANIZATION_PARAM;

  /** Resolver that never states an organization, for clients built without Spring. */
  public static final CourseCallOrganization NONE =
      new CourseCallOrganization(courseCohortId -> Optional.empty());

  /** Diagnostic log; never includes tokens. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseCallOrganization.class);

  /** Resolves the organization for a course cohort. */
  private final Function<UUID, Optional<UUID>> resolver;

  /**
   * @param organizationScope organization scope of the current request
   * @param registryProvider owners of the course cohorts the service has seen
   */
  @Autowired
  public CourseCallOrganization(
      OrganizationScopeContext organizationScope,
      ObjectProvider<CourseOrganizationRegistry> registryProvider) {
    this(courseCohortId -> organizationScope.organizationId()
        .or(() -> registeredOwner(registryProvider.getIfAvailable(), courseCohortId)));
  }

  /** @param resolverParam resolves the organization for a course cohort */
  CourseCallOrganization(Function<UUID, Optional<UUID>> resolverParam) {
    this.resolver = resolverParam;
  }

  /**
   * @param organizationId organization every call states, for tests
   * @return a resolver that always states {@code organizationId}
   */
  static CourseCallOrganization fixed(UUID organizationId) {
    return new CourseCallOrganization(courseCohortId -> Optional.of(organizationId));
  }

  /**
   * @param courseCohortId course cohort the call targets
   * @return the organization to send as {@code organization_id}, or empty when
   *     unknown
   */
  public Optional<UUID> forCourse(UUID courseCohortId) {
    return courseCohortId == null ? Optional.empty() : resolver.apply(courseCohortId);
  }

  private static Optional<UUID> registeredOwner(
      CourseOrganizationRegistry registry, UUID courseCohortId) {
    if (registry == null) {
      return Optional.empty();
    }
    try {
      return registry.find(courseCohortId);
    } catch (RuntimeException failure) {
      // Without the owner the caller cannot safely bind an organization to its
      // service token, so the token helper refuses to send the request.
      LOG.debug("Could not read the course owner organization: {}",
          failure.getClass().getSimpleName());
      return Optional.empty();
    }
  }
}
