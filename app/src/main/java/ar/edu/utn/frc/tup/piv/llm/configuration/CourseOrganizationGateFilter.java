package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort.Ownership;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps course routes (path, query or JSON body) inside the owning organization:
 * owners come from the registry or are confirmed by Cursos before being stored.
 * A mismatch answers the uniform 404; a Cursos outage on an unregistered course
 * answers 503 with Retry-After.
 */
@Component
public class CourseOrganizationGateFilter extends OncePerRequestFilter {
  /** Principal types supplied by the gateway. */
  private static final String USER_PRINCIPAL = "user";
  /** Principal type for service calls. */
  private static final String SERVICE_PRINCIPAL = "service";
  /** Prefix whose course ownership follows function-policy exception rules. */
  private static final String FUNCTION_POLICY_PATH = "/function-policies/";

  /** UUID fragment shared by the path and parameter patterns. */
  private static final String UUID_PATTERN =
      "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
  /** Course segment of a path such as {@code /v1/courses/{id}/rubrics}. */
  private static final Pattern COURSE_IN_PATH =
      Pattern.compile("/(?:course-cohorts|courses)/(" + UUID_PATTERN + ")(?:/|$)");
  /** Query parameters that address a course. */
  private static final String[] COURSE_PARAMS =
      {"course_cohort_id", "course_id", "courseCohortId", "courseId"};
  /** JSON fields that address a course inside a request body. */
  private static final Set<String> COURSE_JSON_FIELDS =
      Set.of("course_cohort_id", "courseCohortId", "course_id", "courseId");
  /** Top of a JSON body the gate is willing to buffer, in bytes. */
  private static final int MAX_JSON_BODY_BYTES = 10 * 1024 * 1024;
  /** Number of distinct owners a single request may address. */
  private static final int SINGLE_OWNER = 1;
  /** Registro de diagnóstico; nunca incluye identificadores. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseOrganizationGateFilter.class);

  /**
   * Organization scope of the request; absent in controller slices, where the
   * gate is inert.
   */
  private final ObjectProvider<OrganizationScopeContext> organizationScopeProvider;
  /** Course ownership registry; absent in controller slices. */
  private final ObjectProvider<CourseOrganizationRegistry> registryProvider;
  /** Authoritative owner check against Cursos; absent in controller slices. */
  private final ObjectProvider<CourseOwnershipPort> ownershipProvider;
  /** Serializer for the 404 problem and for JSON bodies. */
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
   * @param ownershipParam authoritative owner check against Cursos
   * @param objectMapperParam serializer for the 404 problem and JSON bodies
   */
  public CourseOrganizationGateFilter(
      ObjectProvider<OrganizationScopeContext> organizationScopeParam,
      ObjectProvider<CourseOrganizationRegistry> registryParam,
      ObjectProvider<CourseOwnershipPort> ownershipParam,
      ObjectMapper objectMapperParam) {
    this.organizationScopeProvider = organizationScopeParam;
    this.registryProvider = registryParam;
    this.ownershipProvider = ownershipParam;
    this.objectMapper = objectMapperParam;
  }

  /** Verifies every course of the request, or answers 404 or 503.
   * @param request current request
   * @param response current response
   * @param chain remaining filters
   * @throws ServletException if a later filter fails
   * @throws IOException if the error body cannot be written */
  @Override
  protected void doFilterInternal(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull FilterChain chain)
      throws ServletException, IOException {
    if (!isPrivate(request) || request.getRequestURI().contains(FUNCTION_POLICY_PATH) || !hasIdentity(request)) {
      chain.doFilter(request, response);
      return;
    }
    OrganizationScopeContext organizationScope = organizationScopeProvider.getIfAvailable();
    CourseOrganizationRegistry registry = registryProvider.getIfAvailable();
    if (organizationScope == null || registry == null) {
      chain.doFilter(request, response);
      return;
    }
    HttpServletRequest effective = request;
    CachedBodyRequest cached = null;
    if (hasJsonBody(request)) {
      try {
        cached = new CachedBodyRequest(request, MAX_JSON_BODY_BYTES);
        effective = cached;
      } catch (CachedBodyRequest.BodyTooLargeException tooLarge) {
        writePayloadTooLarge(request, response);
        return;
      }
    }
    Set<UUID> courses = coursesOf(request, cached);
    if (courses.isEmpty()) {
      chain.doFilter(effective, response);
      return;
    }
    Optional<UUID> asserted = organizationScope.assertedOrganization(request);
    Set<UUID> owners = new LinkedHashSet<>();
    Verdict verdict = ownersOf(courses, asserted, registry, owners);
    if (verdict == Verdict.NOT_FOUND) {
      OrganizationNotFoundResponse.write(request, response, objectMapper);
      return;
    }
    if (verdict == Verdict.UNAVAILABLE) {
      LOG.warn("Cursos no pudo confirmar la dueña de una cohorte; se responde 503");
      CourseOwnershipUnavailableResponse.write(request, response, objectMapper);
      return;
    }
    if (owners.size() > SINGLE_OWNER) {
      OrganizationNotFoundResponse.write(request, response, objectMapper);
      return;
    }
    if (owners.size() == SINGLE_OWNER) {
      organizationScope.bindRequestOrganization(owners.iterator().next());
    }
    chain.doFilter(effective, response);
  }

  // Una cohorte rechazada responde 404 enseguida. Una caída de Cursos responde
  // 503 solo si ninguna otra cohorte fue rechazada: el rechazo definitivo gana,
  // así el llamador no reintenta algo que nunca pasa.
  private Verdict ownersOf(
      Set<UUID> courses,
      Optional<UUID> asserted,
      CourseOrganizationRegistry registry,
      Set<UUID> owners) {
    Verdict verdict = Verdict.OWNER;
    for (UUID course : courses) {
      Resolution resolution = ownerOfCourse(course, asserted, registry);
      if (resolution.verdict() == Verdict.OWNER) {
        owners.add(resolution.owner());
      } else if (resolution.verdict() == Verdict.NOT_FOUND) {
        return Verdict.NOT_FOUND;
      } else {
        verdict = Verdict.UNAVAILABLE;
      }
    }
    return verdict;
  }

  // Resuelve la dueña de una cohorte y la registra solo si Cursos responde
  // OWNED: una caída de Cursos es UNAVAILABLE, nunca un registro.
  private Resolution ownerOfCourse(
      UUID course,
      Optional<UUID> asserted,
      CourseOrganizationRegistry registry) {
    Optional<UUID> owner = registry.find(course);
    if (owner.isPresent()) {
      if (asserted.isEmpty() || asserted.get().equals(owner.get())) {
        return Resolution.of(owner.get());
      }
      return Resolution.NOT_FOUND;
    }
    if (asserted.isEmpty()) {
      return Resolution.NOT_FOUND;
    }
    CourseOwnershipPort ownership = ownershipProvider.getIfAvailable();
    Ownership answer = ownership == null ? null : ownership.verify(course, asserted.get());
    if (answer == Ownership.UNAVAILABLE) {
      return Resolution.UNAVAILABLE;
    }
    if (answer != Ownership.OWNED) {
      return Resolution.NOT_FOUND;
    }
    UUID winner = registry.claim(course, asserted.get());
    return winner.equals(asserted.get()) ? Resolution.of(winner) : Resolution.NOT_FOUND;
  }

  /** Why the guard lets a course through or stops the request. */
  private enum Verdict {
    /** The owner is known and the caller may continue. */
    OWNER,
    /** Another organization, or no organization on an unknown course: uniform 404. */
    NOT_FOUND,
    /** Cursos could not confirm the owner of an unknown course: 503, retry. */
    UNAVAILABLE
  }

  /** Outcome of resolving one course.
   * @param verdict whether the owner is known, refused or could not be checked
   * @param owner the owner, only with {@link Verdict#OWNER} */
  private record Resolution(Verdict verdict, UUID owner) {
    /** Refused course; the guard answers the uniform 404. */
    static final Resolution NOT_FOUND = new Resolution(Verdict.NOT_FOUND, null);
    /** Cursos outage on an unknown course; the guard answers 503. */
    static final Resolution UNAVAILABLE = new Resolution(Verdict.UNAVAILABLE, null);

    /** @param owner known owner
     * @return a resolved course */
    static Resolution of(UUID owner) {
      return new Resolution(Verdict.OWNER, owner);
    }
  }

  private boolean isPrivate(HttpServletRequest request) {
    String path = request.getRequestURI();
    return (path.equals(privateApiPath) || path.startsWith(privateApiPath + "/"))
        && !(path.equals(publicApiPath) || path.startsWith(publicApiPath + "/"));
  }

  /**
   * Resolve ownership for gateway headers or an authenticated security context.
   * Anonymous requests proceed to Spring Security without querying Courses.
   *
   * @param request incoming HTTP request
   * @return whether the request has a principal or authenticated identity
   */
  private static boolean hasIdentity(HttpServletRequest request) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    String principalType = request.getHeader(IdentityHeaders.PRINCIPAL_TYPE);
    String userId = request.getHeader(IdentityHeaders.USER_ID);
    String serviceId = request.getHeader(IdentityHeaders.SERVICE_ID);
    return authentication != null && authentication.isAuthenticated()
        && !(authentication instanceof AnonymousAuthenticationToken)
        || USER_PRINCIPAL.equals(principalType) && userId != null && !userId.isBlank()
        || SERVICE_PRINCIPAL.equals(principalType) && serviceId != null && !serviceId.isBlank();
  }

  private static boolean hasJsonBody(HttpServletRequest request) {
    String contentType = request.getContentType();
    return contentType != null
        && contentType.toLowerCase(Locale.ROOT).contains("json")
        && request.getContentLengthLong() != 0
        && !"GET".equalsIgnoreCase(request.getMethod())
        && !"HEAD".equalsIgnoreCase(request.getMethod());
  }

  private void writePayloadTooLarge(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    Map<String, Object> problem = new LinkedHashMap<>();
    problem.put("type", URI.create("about:blank"));
    problem.put("title", "Solicitud demasiado grande");
    problem.put("status", HttpStatus.PAYLOAD_TOO_LARGE.value());
    problem.put("detail", "El cuerpo de la solicitud supera el límite permitido");
    problem.put("error", "content_too_large");
    problem.put("request_id", request.getHeader(IdentityHeaders.REQUEST_ID));
    response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), problem);
  }

  private Set<UUID> coursesOf(HttpServletRequest request, CachedBodyRequest cached) {
    Set<UUID> courses = new LinkedHashSet<>();
    Matcher matcher = COURSE_IN_PATH.matcher(request.getRequestURI());
    if (matcher.find()) {
      courses.add(UUID.fromString(matcher.group(1)));
    }
    for (String name : COURSE_PARAMS) {
      addIfUuid(courses, request.getParameter(name));
    }
    if (cached != null) {
      collectFromJson(courses, cached.cachedBody());
    }
    return courses;
  }

  private void collectFromJson(Set<UUID> courses, byte[] body) {
    try {
      JsonNode root = objectMapper.readTree(body);
      collectCourseIds(courses, root);
    } catch (IOException malformed) {
      // El controller responde 400 por el mismo cuerpo; no hay curso que
      // persistir, así que la guarda no inventa uno.
      LOG.debug("El cuerpo no es JSON válido; la guarda no puede inspeccionarlo");
    }
  }

  private static void collectCourseIds(Set<UUID> courses, JsonNode node) {
    if (node == null) {
      return;
    }
    if (node.isObject()) {
      node.fields().forEachRemaining(field -> {
        if (COURSE_JSON_FIELDS.contains(field.getKey())) {
          addIfUuid(courses, field.getValue().asText(null));
        } else {
          collectCourseIds(courses, field.getValue());
        }
      });
    } else if (node.isArray()) {
      node.forEach(child -> collectCourseIds(courses, child));
    }
  }

  private static void addIfUuid(Set<UUID> courses, String value) {
    if (value != null && value.matches(UUID_PATTERN)) {
      courses.add(UUID.fromString(value));
    }
  }
}
