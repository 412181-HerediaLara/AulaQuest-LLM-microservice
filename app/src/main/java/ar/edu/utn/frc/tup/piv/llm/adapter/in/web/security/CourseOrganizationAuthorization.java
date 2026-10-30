package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Validates course ownership before membership or administrative bypasses. */
@Component
public class CourseOrganizationAuthorization {
  /** Persisted, verified owners. */
  private final CourseOrganizationQueryPort owners;
  /** Trusted organization context. */
  private final OrganizationScopeContext organizations;
  /** Official delegated-person evaluator. */
  private final DelegatedCoursePermission delegated;

  /** @param ownersParam verified owners
   * @param organizationsParam trusted context
   * @param delegatedParam person permission evaluator */
  public CourseOrganizationAuthorization(CourseOrganizationQueryPort ownersParam,
      OrganizationScopeContext organizationsParam, DelegatedCoursePermission delegatedParam) {
    owners = ownersParam;
    organizations = organizationsParam;
    delegated = delegatedParam;
  }

  /** @param course target course */
  public void requireOrganization(UUID course) {
    if (organizations.isMultiOrgEnabled()) {
      UUID organization = organizations.requireOrganizationId();
      if (course == null || owners.find(course).filter(organization::equals).isEmpty()) {
        throw new OrganizationScopeUnavailableException();
      }
    }
  }

  /** @param course target course
   * @param actor already authenticated caller */
  public void require(UUID course, CallerIdentity actor) {
    requireOrganization(course);
    if (delegated != null) {
      delegated.require(actor);
    }
  }
}
