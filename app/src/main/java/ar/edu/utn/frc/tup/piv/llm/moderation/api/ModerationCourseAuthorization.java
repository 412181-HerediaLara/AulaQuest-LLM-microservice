package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.server.ResponseStatusException;

/** Validador de autorización por curso para la supervisión docente de moderación
 * (LLM-S12-H02 / T3). Exige rol docente y asignación explícita al course_id
 * (403 Forbidden ante cursos ajenos). */
@Component
public class ModerationCourseAuthorization {

  /** Header con los ids de curso asignados al docente. */
  private static final String TEACHER_COURSES_HEADER = "X-Teacher-Course-Ids";
  /** Longitud del prefijo "Bearer " en el header Authorization. */
  private static final int BEARER_PREFIX_LENGTH = 7;

  /** Si el modo workbench está habilitado: omite toda validación de autorización
   * (solo dev/tests). */
  @Value("${llm.workbench.enabled:false}")
  private boolean workbench;

  /** Mismo flag que GatewayIdentityFilter: solo dev/tests. Con false, un Bearer
   * sin firma nunca aporta identidad, roles ni cursos. */
  @Value("${app.security.trust-unsigned-bearer:false}")
  private boolean trustUnsignedBearer;

  /** Decodifica claims de JWTs sin firma en modo trust-unsigned-bearer. */
  private final UnsignedBearerClaims claims;

  /** Construye el validador; los flags se inyectan por campo vía {@code @Value}. */
  public ModerationCourseAuthorization() {
    this(new ObjectMapper());
  }

  ModerationCourseAuthorization(ObjectMapper objectMapperParam) {
    this.claims = new UnsignedBearerClaims(objectMapperParam);
  }

  /** Permite sobrescribir el flag en tests. No pensado para extensión.
   * @param trustUnsignedBearerParam si se confía en Bearer sin firma. */
  public void setTrustUnsignedBearer(boolean trustUnsignedBearerParam) {
    this.trustUnsignedBearer = trustUnsignedBearerParam;
  }

  private boolean isTrustedBearer(String authHeader) {
    return trustUnsignedBearer
        && authHeader != null
        && authHeader.regionMatches(true, 0, "Bearer ", 0, BEARER_PREFIX_LENGTH);
  }

  /** Valida que el llamador autenticado sea docente del curso especificado. Si
   * no cumple, lanza ResponseStatusException con 403 FORBIDDEN y detalle
   * específico.
   * @param courseId id de curso/cohorte a validar
   * @param headers headers HTTP, de donde se extrae identidad/roles/cursos */
  public void requireTeacherCourse(String courseId, MultiValueMap<String, String> headers) {
    if (courseId == null || courseId.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "course_id es obligatorio");
    }

    if (workbench) {
      return;
    }

    String userId = resolveUserId(headers);
    if (userId == null || userId.isBlank()) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Usuario no autenticado");
    }

    Set<String> roles = extractRoles(headers);
    boolean isTeacher = roles.stream().anyMatch(this::isTeacherRole);
    if (!isTeacher) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "No sos docente del curso " + courseId);
    }

    Set<String> assignedCourses = extractAssignedCourses(headers);
    if (!assignedCourses.contains(courseId.trim())) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "No sos docente del curso " + courseId);
    }
  }

  /** Resuelve el id del usuario autenticado, probando en orden: header de
   * identidad, contexto de seguridad de Spring, y claim {@code sub} de un
   * Bearer sin firma en modo trust-unsigned-bearer. No pensado para extensión:
   * subclases deben preservar ese orden de precedencia.
   * @param headers headers HTTP de la solicitud, o {@code null}
   * @return el id del usuario autenticado, o {@code null} si no se pudo resolver */
  public String resolveUserId(MultiValueMap<String, String> headers) {
    if (headers != null) {
      String headerUserId = headers.getFirst(IdentityHeaders.USER_ID);
      if (headerUserId != null && !headerUserId.isBlank()) {
        return headerUserId.trim();
      }
    }

    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null
        && auth.isAuthenticated()
        && auth.getName() != null
        && !"anonymousUser".equalsIgnoreCase(auth.getName())) {
      return auth.getName().trim();
    }

    if (headers != null) {
      String authHeader = headers.getFirst(HttpHeaders.AUTHORIZATION);
      if (isTrustedBearer(authHeader)) {
        String sub = claims.claim(authHeader.substring(BEARER_PREFIX_LENGTH).trim(), "sub");
        if (sub != null && !sub.isBlank()) {
          return sub.trim();
        }
      }
    }

    return null;
  }

  private boolean isTeacherRole(String role) {
    if (role == null) {
      return false;
    }
    String normalized = role.toUpperCase(Locale.ROOT).trim();
    return "TEACHER".equals(normalized)
        || "DOCENTE".equals(normalized)
        || "PROFESSOR".equals(normalized)
        || "ROLE_TEACHER".equals(normalized)
        || "ROLE_DOCENTE".equals(normalized)
        || "ROLE_PROFESSOR".equals(normalized);
  }

  private Set<String> extractRoles(MultiValueMap<String, String> headers) {
    Set<String> roles = new HashSet<>();

    if (headers != null) {
      String userRoles = headers.getFirst(IdentityHeaders.USER_ROLES);
      if (userRoles != null && !userRoles.isBlank()) {
        Arrays.stream(userRoles.split("[,\\s]+"))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .forEach(roles::add);
      }
    }

    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.isAuthenticated()) {
      for (GrantedAuthority authority : auth.getAuthorities()) {
        roles.add(authority.getAuthority());
      }
    }

    if (headers != null) {
      String authHeader = headers.getFirst(HttpHeaders.AUTHORIZATION);
      if (isTrustedBearer(authHeader)) {
        roles.addAll(claims.listClaim(authHeader.substring(BEARER_PREFIX_LENGTH).trim(), "roles"));
      }
    }

    return roles;
  }

  private Set<String> extractAssignedCourses(MultiValueMap<String, String> headers) {
    Set<String> courses = new HashSet<>();

    if (headers != null) {
      String coursesHeader = headers.getFirst(TEACHER_COURSES_HEADER);
      if (coursesHeader != null && !coursesHeader.isBlank()) {
        Arrays.stream(coursesHeader.split("[,\\s]+"))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .forEach(courses::add);
      }
    }

    if (headers != null) {
      String authHeader = headers.getFirst(HttpHeaders.AUTHORIZATION);
      if (isTrustedBearer(authHeader)) {
        String token = authHeader.substring(BEARER_PREFIX_LENGTH).trim();
        courses.addAll(claims.listClaim(token, "teacher_course_ids"));
        courses.addAll(claims.listClaim(token, "courses"));
        courses.addAll(claims.listClaim(token, "course_ids"));
        String singleCourse = claims.claim(token, "course_id");
        if (singleCourse != null && !singleCourse.isBlank()) {
          courses.add(singleCourse.trim());
        }
      }
    }

    return courses;
  }

}
