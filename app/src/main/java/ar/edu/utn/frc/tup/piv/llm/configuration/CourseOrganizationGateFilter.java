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
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps every course-addressed route inside the organization that owns the
 * course. The owner comes from the persisted registry or is confirmed against
 * Cursos before it is recorded; a request never claims a course just by naming
 * it first. Path, query and JSON body courses share the rule and any mismatch
 * answers the uniform 404.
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

  /** Verifies every course of the request against its owner, or answers 404.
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
    OrganizationScopeContext organizationScope = organizationScopeProvider.getIfAvailable();
    CourseOrganizationRegistry registry = registryProvider.getIfAvailable();
    if (organizationScope == null || registry == null || !isPrivate(request)) {
      chain.doFilter(request, response);
      return;
    }
    boolean enforce = organizationScope.isMultiOrgEnabled();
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
    Optional<Set<UUID>> resolved = ownersOf(courses, asserted, registry, enforce);
    if (resolved.isEmpty()) {
      OrganizationNotFoundResponse.write(request, response, objectMapper);
      return;
    }
    Set<UUID> owners = resolved.get();
    if (owners.size() > SINGLE_OWNER) {
      if (enforce) {
        OrganizationNotFoundResponse.write(request, response, objectMapper);
        return;
      }
      // Con el guard apagado no hay una única organización que fijar: la
      // request sigue como en develop y cada fila conserva su dueño.
      owners.clear();
    }
    if (owners.size() == SINGLE_OWNER) {
      organizationScope.bindRequestOrganization(owners.iterator().next());
    }
    chain.doFilter(effective, response);
  }

  /** Resolves every course owner of the request.
   * @param courses courses addressed by the request
   * @param asserted organization stated by the caller
   * @param registry persisted owners
   * @param enforce whether mismatches are rejected
   * @return owners, or empty when the guard must answer 404 */
  private Optional<Set<UUID>> ownersOf(
      Set<UUID> courses,
      Optional<UUID> asserted,
      CourseOrganizationRegistry registry,
      boolean enforce) {
    Set<UUID> owners = new LinkedHashSet<>();
    for (UUID course : courses) {
      UUID owner = ownerOfCourse(course, asserted, registry, enforce);
      if (owner != null) {
        owners.add(owner);
      } else if (enforce) {
        return Optional.empty();
      }
    }
    return Optional.of(owners);
  }

  /** Resolves a course owner, recording it after Cursos confirms it.
   * @param course addressed course
   * @param asserted organization stated by the caller
   * @param registry persisted owners
   * @param enforce whether mismatches are rejected
   * @return owner, or {@code null} when the guard answers 404 */
  private UUID ownerOfCourse(
      UUID course,
      Optional<UUID> asserted,
      CourseOrganizationRegistry registry,
      boolean enforce) {
    Optional<UUID> owner = registry.find(course);
    if (owner.isPresent()) {
      if (asserted.isEmpty() || asserted.get().equals(owner.get())) {
        return owner.get();
      }
      if (enforce) {
        return null;
      }
      LOG.debug("La organización afirmada no coincide con la dueña; el modo off no bloquea");
      return owner.get();
    }
    if (asserted.isEmpty()) {
      return null;
    }
    CourseOwnershipPort ownership = ownershipProvider.getIfAvailable();
    if (ownership == null || ownership.verify(course, asserted.get()) != Ownership.OWNED) {
      return null;
    }
    UUID winner = registry.claim(course, asserted.get());
    return winner.equals(asserted.get()) || !enforce ? winner : null;
  }

  private boolean isPrivate(HttpServletRequest request) {
    String path = request.getRequestURI();
    return (path.equals(privateApiPath) || path.startsWith(privateApiPath + "/"))
        && !(path.equals(publicApiPath) || path.startsWith(publicApiPath + "/"));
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
