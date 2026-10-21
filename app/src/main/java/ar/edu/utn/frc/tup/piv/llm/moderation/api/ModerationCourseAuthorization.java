package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;

/** Validador de autorización por curso para la supervisión docente de moderación
 * (LLM-S12-H02 / T3). Exige rol docente y asignación explícita al course_id
 * (403 Forbidden ante cursos ajenos). */
@Component
public class ModerationCourseAuthorization {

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

  /** {@code Authorization} solo importa acá para el bypass de dev/tests: se
   * envuelve case-insensitive en vez de leer el header crudo directo.
   * @param headers headers HTTP de la solicitud, o {@code null}
   * @return el valor de {@code Authorization}, o {@code null} si no vino */
  private String authorizationHeader(MultiValueMap<String, String> headers) {
    if (headers == null) {
      return null;
    }
    MultiValueMap<String, String> caseInsensitive = new HttpHeaders();
    caseInsensitive.addAll(headers);
    return caseInsensitive.getFirst(HttpHeaders.AUTHORIZATION);
  }

  /** Valida que el llamador autenticado sea docente del curso especificado. Si
   * no cumple, lanza CodedException con 403 FORBIDDEN y detalle
   * específico.
   * @param courseId id de curso/cohorte a validar
   * @param headers headers HTTP, de donde se extrae identidad/roles/cursos */
  public void requireTeacherCourse(String courseId, MultiValueMap<String, String> headers) {
    if (courseId == null || courseId.isBlank()) {
      throw ProblemDetailsFactory.requiredField("course_id es obligatorio", "course_id");
    }

    if (workbench) {
      return;
    }

    String userId = resolveUserId(headers);
    if (userId == null || userId.isBlank()) {
      throw LlmErrorCode.UNAUTHENTICATED.exception("Usuario no autenticado");
    }

    Set<String> roles = extractRoles(headers);
    boolean isTeacher = roles.stream().anyMatch(this::isTeacherRole);
    if (!isTeacher) {
      throw LlmErrorCode.LLM_COURSE_NOT_TEACHER.exception(
          "No sos docente del curso " + courseId, Map.of("courseId", courseId.trim()));
    }

    Set<String> assignedCourses = extractAssignedCourses(headers);
    if (!assignedCourses.contains(courseId.trim())) {
      throw LlmErrorCode.LLM_COURSE_NOT_TEACHER.exception(
          "No sos docente del curso " + courseId, Map.of("courseId", courseId.trim()));
    }
  }

  /** Resuelve el id del usuario: contexto de Spring Security primero, luego
   * el claim {@code sub} de un Bearer sin firma en modo trust-unsigned-bearer.
   * @param headers headers HTTP de la solicitud, o {@code null}
   * @return el id del usuario autenticado, o {@code null} si no se resolvió */
  public String resolveUserId(MultiValueMap<String, String> headers) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null
        && auth.isAuthenticated()
        && auth.getName() != null
        && !"anonymousUser".equalsIgnoreCase(auth.getName())) {
      return auth.getName().trim();
    }

    String authHeader = authorizationHeader(headers);
    if (isTrustedBearer(authHeader)) {
      String sub = claims.claim(authHeader.substring(BEARER_PREFIX_LENGTH).trim(), "sub");
      if (sub != null && !sub.isBlank()) {
        return sub.trim();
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

    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.isAuthenticated()) {
      for (GrantedAuthority authority : auth.getAuthorities()) {
        roles.add(authority.getAuthority());
      }
    }

    String authHeader = authorizationHeader(headers);
    if (isTrustedBearer(authHeader)) {
      roles.addAll(claims.listClaim(authHeader.substring(BEARER_PREFIX_LENGTH).trim(), "roles"));
    }

    return roles;
  }

  /** Cursos asignados al docente, resueltos por {@code GatewayIdentityFilter}
   * (nunca releyendo {@code X-Teacher-Course-Ids} acá: era la causa de que un
   * docente real recibiera 403 siempre en Tomcat real).
   * @param headers headers HTTP de la solicitud, o {@code null}
   * @return cursos asignados, más los de un Bearer sin firma en modo
   *     trust-unsigned-bearer */
  private Set<String> extractAssignedCourses(MultiValueMap<String, String> headers) {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    Set<String> courses = new HashSet<>(GatewayIdentitySupport.detailsOf(auth).teacherCourseIds());

    String authHeader = authorizationHeader(headers);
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

    return courses;
  }

}
