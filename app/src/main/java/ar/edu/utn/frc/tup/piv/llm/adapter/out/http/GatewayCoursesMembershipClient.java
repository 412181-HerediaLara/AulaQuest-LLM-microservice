package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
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
  /** Registro de diagnóstico; nunca incluye el token ni el cuerpo. */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayCoursesMembershipClient.class);
  /** Dependencia consultada, para {@code params.dependency}. */
  private static final String COURSES = "courses";
  /** Detalle cuando Courses no responde. */
  private static final String COURSES_UNAVAILABLE = "Courses no está disponible";

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;

  /** Token M2M estático; en blanco se pide uno por client_credentials. */
  private final String serviceToken;

  /** Emisor de tokens M2M renovables, usado cuando no hay token estático. */
  private final CourseServiceTokenProvider tokenProvider;

  /** Organization the M2M call states to Courses as {@code organization_id}. */
  private final CourseCallOrganization callOrganization;

  /**
   * @param builder builder de {@link RestClient} usado para construir
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses.
   * @param serviceTokenParam token de servicio M2M.
   * @param tokenProviderParam emisor de tokens M2M si el estático está vacío.
   * @param callOrganizationParam organization stated to Courses as {@code
   *     organization_id}.
   */
  @Autowired
  public GatewayCoursesMembershipClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      @Value("${llm.courses.service-token:}") String serviceTokenParam,
      CourseServiceTokenProvider tokenProviderParam,
      CourseCallOrganization callOrganizationParam) {
    this.client = builder.clone().baseUrl(gatewayBaseUrl).build();
    this.serviceToken = serviceTokenParam;
    this.tokenProvider = tokenProviderParam;
    this.callOrganization = callOrganizationParam;
  }

  /** Constructor without organization, for clients built outside Spring.
   * @param builder builder de {@link RestClient} usado para construir
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses.
   * @param serviceTokenParam token de servicio M2M.
   * @param tokenProviderParam emisor de tokens M2M si el estático está vacío. */
  public GatewayCoursesMembershipClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      String serviceTokenParam,
      CourseServiceTokenProvider tokenProviderParam) {
    this(builder, gatewayBaseUrl, serviceTokenParam, tokenProviderParam,
        CourseCallOrganization.NONE);
  }

  /** Constructor con token estático, sin emisor.
   * @param builder builder de {@link RestClient} usado para construir
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses.
   * @param serviceTokenParam token de servicio M2M. */
  public GatewayCoursesMembershipClient(
      RestClient.Builder builder, String gatewayBaseUrl, String serviceTokenParam) {
    this(builder, gatewayBaseUrl, serviceTokenParam, null);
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
    MembershipResponse response;
    try {
      // A service token carries no organization: Courses needs organization_id
      // or answers 404.
      Optional<UUID> organizationId = callOrganization.forCourse(courseCohortId);
      String membershipUri =
          "/api/course/course-cohorts/{courseCohortId}/membership?user_id={userId}";
      response =
          client
              .get()
              .uri(organizationId.isPresent()
                      ? membershipUri + "&" + CourseCallOrganization.ORGANIZATION_PARAM
                          + "={organizationId}"
                      : membershipUri,
                  organizationId.isPresent()
                      ? new Object[] {courseCohortId, userId, organizationId.get()}
                      : new Object[] {courseCohortId, userId})
              .headers(headers -> propagateCorrelation(headers, caller))
              .accept(MediaType.APPLICATION_JSON)
              .retrieve()
              .body(MembershipResponse.class);
    } catch (RestClientResponseException exception) {
      throw mapFailure(exception, courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    if (response == null || response.role() == null || response.role().isBlank()) {
      return new Membership(null, null);
    }
    return new Membership(response.role(), response.status(), response.canRead(), response.canWrite());
  }

  private static CodedException mapFailure(
      RestClientResponseException exception, UUID courseCohortId) {
    int status = exception.getStatusCode().value();
    if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
      // Courses rechazó al servicio: es de configuración, no del docente.
      LOG.warn("Courses rechazó al servicio en la consulta de membresía: status={}", status);
      // Se conserva el 503 histórico aunque el código del catálogo sea
      // BAD_GATEWAY.
      return CatalogCodes.badGateway("Courses no autorizó al servicio", COURSES, exception)
          .withHttpStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
    }
    boolean transientRejection =
        status == HttpStatus.REQUEST_TIMEOUT.value()
            || status == HttpStatus.TOO_MANY_REQUESTS.value();
    if (exception.getStatusCode().is4xxClientError() && !transientRejection) {
      return new CodedException(
          CatalogCodes.FORBIDDEN,
          "El actor no pertenece a la cohorte",
          Map.of("courseId", String.valueOf(courseCohortId)),
          List.of(),
          exception);
    }
    return CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
  }

  private void propagateCorrelation(MultiValueMap<String, String> headers, CallerIdentity caller) {
    String token =
        (serviceToken == null || serviceToken.isBlank()) && tokenProvider != null
            ? tokenProvider.getAccessToken()
            : serviceToken;
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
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
