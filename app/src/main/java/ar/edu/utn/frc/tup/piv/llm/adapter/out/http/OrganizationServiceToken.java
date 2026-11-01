package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Bearer token of an outgoing service call, issued by the shared provider of
 * the authorization starter. The provider caches by audience, scopes, delegated
 * user and organization, so a token never crosses organizations. The
 * organization must come from a persisted row or a validated context: a call
 * on a tenant route without one is refused here instead of going out
 * organization-less.
 */
@Component
public class OrganizationServiceToken {

  /** Audience of Courses in the Gateway. */
  public static final String COURSES_AUDIENCE = "course-service";
  /** Scope Courses accepts for the cohort and enrollment reads of this service. */
  static final String DEFAULT_COURSES_SCOPE = "course.enrollment.read";

  /** Shared provider of the authorization starter. */
  private final ServiceTokenProvider provider;
  /** Scope requested for the default Courses reads. */
  private final String coursesScope;

  /**
   * @param providerParam shared service token provider
   * @param coursesScopeParam scope requested for the default Courses reads
   */
  @Autowired
  public OrganizationServiceToken(
      ServiceTokenProvider providerParam,
      @Value("${llm.courses.token-scope:" + DEFAULT_COURSES_SCOPE + "}")
      String coursesScopeParam) {
    this.provider = providerParam;
    this.coursesScope = coursesScopeParam;
  }

  /** @param providerParam shared service token provider */
  public OrganizationServiceToken(ServiceTokenProvider providerParam) {
    this(providerParam, DEFAULT_COURSES_SCOPE);
  }

  /**
   * @param organizationId organization the call acts in
   * @return a Courses bearer token with the default read scope
   * @throws OrganizationScopeUnavailableException if no organization is known
   */
  public String forCourses(UUID organizationId) {
    return forOrganization(COURSES_AUDIENCE, List.of(coursesScope), organizationId);
  }

  /**
   * @param audience service the token is issued for
   * @param scopes scopes requested for that audience
   * @param organizationId organization the call acts in
   * @return the bearer token value, bound to {@code organizationId}
   * @throws OrganizationScopeUnavailableException if no organization is known
   */
  public String forOrganization(
      String audience, Collection<String> scopes, UUID organizationId) {
    if (organizationId == null) {
      throw new OrganizationScopeUnavailableException();
    }
    return provider.token(audience, scopes, null, organizationId);
  }

  /**
   * @param audience service the token is issued for
   * @param scopes scopes requested for that audience
   * @return the bearer token value without an organization
   */
  public String forPlatform(String audience, Collection<String> scopes) {
    return provider.token(audience, scopes, null, null);
  }
}
