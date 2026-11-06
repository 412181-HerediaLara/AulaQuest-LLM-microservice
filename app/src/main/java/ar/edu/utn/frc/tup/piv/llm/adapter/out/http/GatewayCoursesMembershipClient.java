package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Synchronous M2M query to Courses through the platform Gateway. Calls
 * {@code GET /api/course/course-cohorts/{id}/membership?user_id=}, which needs
 * a service with role MS and scope {@code course.enrollment.read}.
 */
@Component
public class GatewayCoursesMembershipClient implements CourseMembershipPort {
  /** Registro de diagnóstico; nunca incluye el token de autorización ni el
   * cuerpo crudo de la respuesta (el cuerpo solo viaja truncado y a nivel
   * DEBUG para diagnóstico profundo). */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayCoursesMembershipClient.class);
  /** Dependencia consultada, para {@code params.dependency}. */
  private static final String COURSES = "courses";
  /** Detalle cuando Courses no responde. */
  private static final String COURSES_UNAVAILABLE = "Courses no está disponible";
  /** Longitud máxima del cuerpo de error para registro de diagnóstico. */
  static final int MAX_LOG_BODY_LENGTH = 512;
  /** Intérprete JSON de uso exclusivo para extraer campos acotados del
   * cuerpo de error. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;

  /** Organization-bound M2M token for Courses. */
  private final OrganizationServiceToken serviceToken;

  /** Organization the M2M call states to Courses as {@code organization_id}. */
  private final CourseCallOrganization callOrganization;

  /**
   * @param builder builder de {@link RestClient} usado para construir
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses.
   * @param serviceTokenParam organization-bound M2M token for Courses.
   * @param callOrganizationParam organization stated to Courses as {@code
   *     organization_id}.
   */
  @Autowired
  public GatewayCoursesMembershipClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      OrganizationServiceToken serviceTokenParam,
      CourseCallOrganization callOrganizationParam) {
    this.client = builder.baseUrl(gatewayBaseUrl).build();
    this.serviceToken = serviceTokenParam;
    this.callOrganization = callOrganizationParam;
  }

  /** Consulta la membresía del usuario en la cohorte contra courses-service.
   * @param courseCohortId cohorte a consultar.
   * @param userId usuario a consultar.
   * @param caller identidad del llamador, para propagar trazabilidad.
   * @return rol y estado; ACTIVE si hay rol, vacío si el usuario es ajeno.
   * @throws CodedException 403 si no pertenece, 503 si Courses falla */
  @Override
  public Membership membership(UUID courseCohortId, UUID userId, CallerIdentity caller) {
    if (courseCohortId == null || userId == null) {
      throw new CodedException(
          CatalogCodes.LLM_DELEGATED_IDENTITY_INVALID, "Cohorte o usuario delegado inválido");
    }
    Optional<UUID> organization;
    try {
      organization = callOrganization.forCourse(courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    UUID organizationId = organization.orElseThrow(OrganizationScopeUnavailableException::new);
    MembershipResponse response;
    try {
      // The token carries the organization; organization_id is only compared by
      // Courses against the header the Gateway writes from the token claim.
      String membershipUri =
          "/api/course/course-cohorts/{courseCohortId}/membership?user_id={userId}";
      response =
          client
              .get()
              .uri(membershipUri + "&" + CourseCallOrganization.ORGANIZATION_PARAM
                      + "={organizationId}", courseCohortId, userId, organizationId)
              .headers(headers -> propagateCorrelation(headers, caller, organizationId))
              .accept(MediaType.APPLICATION_JSON)
              .retrieve()
              .body(MembershipResponse.class);
      if (response != null) {
        LOG.debug(
            "Membresía obtenida de Cursos: cohorte={}, usuario={}, rol={}, status={}, canRead={}, canWrite={}",
            courseCohortId, userId, response.role(), response.status(), response.canRead(), response.canWrite());
      } else {
        LOG.debug("Membresía obtenida de Cursos vacía: cohorte={}, usuario={}", courseCohortId, userId);
      }
    } catch (RestClientResponseException exception) {
      throw mapFailure(exception, courseCohortId, userId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    if (response == null || response.role() == null || response.role().isBlank()) {
      return new Membership(null, null);
    }
    return new Membership(response.role(), response.status(), response.canRead(), response.canWrite());
  }

  private static CodedException mapFailure(
      RestClientResponseException exception, UUID courseCohortId, UUID userId) {
    int status = exception.getStatusCode().value();
    if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
      // Courses rechazó al servicio: es de configuración, no del docente.
      LOG.warn("Courses rechazó al servicio en la consulta de membresía: cohorte={}, status={}",
          courseCohortId, status);
      // Se conserva el 503 histórico aunque el código del catálogo sea
      // BAD_GATEWAY.
      return CatalogCodes.badGateway("Courses no autorizó al servicio", COURSES, exception)
          .withHttpStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
    }
    boolean transientRejection =
        status == HttpStatus.REQUEST_TIMEOUT.value()
            || status == HttpStatus.TOO_MANY_REQUESTS.value();
    if (exception.getStatusCode().is4xxClientError() && !transientRejection) {
      // Denegación de membresía del actor: resultado de negocio normal
      // (404 de quien no pertenece, 400 de solicitud inválida), no una
      // falla del servicio. Se informa a INFO con campos acotados del
      // ProblemDetail; nunca se registra el cuerpo crudo.
      String detalle = problemDetailTitle(exception.getResponseBodyAsString());
      LOG.info(
          "Courses denegó la membresía del actor: cohorte={}, usuario={}, httpStatus={}, detalle={}",
          courseCohortId, userId, status, detalle);
      LOG.debug(
          "Cuerpo de error de Courses (truncado, diagnóstico): cohorte={}, usuario={}, body={}",
          courseCohortId, userId, sanitizeBody(exception.getResponseBodyAsString()));
      return new CodedException(
          CatalogCodes.FORBIDDEN,
          "El actor no pertenece a la cohorte",
          Map.of("courseId", String.valueOf(courseCohortId), "httpStatus", status),
          List.of(),
          exception);
    }
    return CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
  }

  /**
   * Extrae el campo {@code title} de un cuerpo ProblemDetail sin exponer
   * el cuerpo crudo.
   * @param body cuerpo de la respuesta de error
   * @return el título si se interpreta como ProblemDetail, {@code null} en otro caso
   */
  private static String problemDetailTitle(String body) {
    if (body == null || body.isBlank()) {
      return null;
    }
    try {
      JsonNode node = MAPPER.readTree(body);
      JsonNode title = node.get("title");
      return title == null || title.isNull() ? null : title.asText();
    } catch (Exception exception) {
      return null;
    }
  }

  static String sanitizeBody(String body) {
    if (body == null) {
      return "";
    }
    String sanitized = body.replace('\r', ' ').replace('\n', ' ').trim();
    if (sanitized.length() > MAX_LOG_BODY_LENGTH) {
      return sanitized.substring(0, MAX_LOG_BODY_LENGTH) + "... [truncated]";
    }
    return sanitized;
  }

  private void propagateCorrelation(
      MultiValueMap<String, String> headers, CallerIdentity caller, UUID organizationId) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken.forCourses(organizationId));
    headers.set(
        "X-Request-Id",
        caller != null && caller.requestId() != null
            ? caller.requestId()
            : UUID.randomUUID().toString());
    if (caller != null && caller.traceparent() != null && !caller.traceparent().isBlank()) {
      headers.set("traceparent", caller.traceparent());
    }
  }

  /** Respuesta de Courses; el resto de los campos se ignora.
   * @param role rol en la cohorte, ausente si el usuario no pertenece
   * @param status estado de membresía de la cohorte
   * @param canRead permiso de lectura informado por Courses
   * @param canWrite permiso de escritura informado por Courses */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record MembershipResponse(String role,
      @JsonProperty("cohort_status") String status,
      @JsonProperty("can_read") Boolean canRead,
      @JsonProperty("can_write") Boolean canWrite) {
    private MembershipResponse(String roleParam) {
      this(roleParam, "ACTIVE", null, null);
    }
  }
}
