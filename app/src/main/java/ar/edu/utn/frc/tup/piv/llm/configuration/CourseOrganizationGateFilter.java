package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps every course-addressed route inside the organization that owns the
 * course. The course in the path (or in a course query parameter) is bound to
 * the first organization that touches it; a later request asserting a different
 * organization answers the uniform 404. A service caller that states no
 * organization inherits the course owner.
 */
@Component
public class CourseOrganizationGateFilter extends OncePerRequestFilter {

  /** UUID fragment shared by the path and parameter patterns. */
  private static final String UUID_PATTERN =
      "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
  /** Course segment of a path such as {@code /v1/courses/{id}/rubrics}. */
  private static final Pattern COURSE_IN_PATH =
      Pattern.compile("/(?:course-cohorts|courses)/(" + UUID_PATTERN + ")(?:/|$)");
  /** Query parameters that address a course. */
  private static final String[] COURSE_PARAMS =
      {"course_cohort_id", "course_id", "courseCohortId", "courseId"};

  /**
   * Organization scope of the request; absent in controller slices, where the
   * gate is inert.
   */
  private final ObjectProvider<OrganizationScopeContext> organizationScopeProvider;
  /** Course ownership registry; absent in controller slices. */
  private final ObjectProvider<CourseOrganizationRegistry> registryProvider;
  /** Serializer for the 404 problem. */
  private final ObjectMapper objectMapper;
  /** Private API prefix. */
  @Value("${app.api.private-path:/api/llm}")
  private String privateApiPath = "/api/llm";
  /** Public API prefix, outside organization selection. */
  @Value("${app.api.public-path:/api/llm/public}")
  private String publicApiPath = "/api/llm/public";

  /**
   * @param organizationScopeParam organization scope of the request
   * @param registryParam course ownership registry
   * @param objectMapperParam serializer for the 404 problem
   */
  public CourseOrganizationGateFilter(
      ObjectProvider<OrganizationScopeContext> organizationScopeParam,
      ObjectProvider<CourseOrganizationRegistry> registryParam,
      ObjectMapper objectMapperParam) {
    this.organizationScopeProvider = organizationScopeParam;
    this.registryProvider = registryParam;
    this.objectMapper = objectMapperParam;
  }

  /**
   * Binds the targeted course to its owning organization, or answers the.
   * @param request current request
   * @param response current response
   * @param chain remaining filters
   * @throws ServletException if a later filter fails
   * @throws IOException if the 404 body cannot be written
   */
  @Override
  protected void doFilterInternal(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull FilterChain chain)
      throws ServletException, IOException {
    OrganizationScopeContext organizationScope = organizationScopeProvider.getIfAvailable();
    CourseOrganizationRegistry registry = registryProvider.getIfAvailable();
    Optional<UUID> course = organizationScope != null
            && registry != null
            && organizationScope.isMultiOrgEnabled() && isPrivate(request)
        ? courseOf(request)
        : Optional.empty();
    if (course.isEmpty()) {
      chain.doFilter(request, response);
      return;
    }
    Optional<UUID> asserted = organizationScope.assertedOrganization(request);
    Optional<UUID> owner = registry.find(course.get());
    if (owner.isPresent() && asserted.isPresent() && !owner.get().equals(asserted.get())) {
      OrganizationNotFoundResponse.write(request, response, objectMapper);
      return;
    }
    if (owner.isEmpty() && asserted.isPresent()) {
      UUID winner = registry.claim(course.get(), asserted.get());
      if (!winner.equals(asserted.get())) {
        OrganizationNotFoundResponse.write(request, response, objectMapper);
        return;
      }
      owner = Optional.of(winner);
    }
    owner.ifPresent(organizationScope::bindRequestOrganization);
    chain.doFilter(request, response);
  }

  private boolean isPrivate(HttpServletRequest request) {
    String path = request.getRequestURI();
    return (path.equals(privateApiPath) || path.startsWith(privateApiPath + "/"))
        && !(path.equals(publicApiPath) || path.startsWith(publicApiPath + "/"));
  }

  private Optional<UUID> courseOf(HttpServletRequest request) {
    Matcher matcher = COURSE_IN_PATH.matcher(request.getRequestURI());
    if (matcher.find()) {
      return Optional.of(UUID.fromString(matcher.group(1)));
    }
    for (String name : COURSE_PARAMS) {
      String value = request.getParameter(name);
      if (value != null && value.matches(UUID_PATTERN)) {
        return Optional.of(UUID.fromString(value));
      }
    }
    return Optional.empty();
  }
}
