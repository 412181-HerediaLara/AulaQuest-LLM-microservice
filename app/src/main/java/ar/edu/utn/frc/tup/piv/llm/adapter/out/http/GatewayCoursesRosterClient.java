package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * Lee como servicio los participantes de una cohorte en Cursos, por el Gateway:
 * {@code GET /api/course/course-cohorts/{id}/participants} (rol MS y scope
 * {@code course.enrollment.read}, el mismo de la consulta de membresía). Solo
 * conserva usuario y rol: nombres y emails de la respuesta no se deserializan.
 */
@Component
public class GatewayCoursesRosterClient implements CourseRosterPort {
  /** Registro de diagnóstico; nunca incluye el token ni el cuerpo. */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayCoursesRosterClient.class);
  /** Tope de página que acepta Cursos para participantes. */
  private static final int PAGE_SIZE = 100;
  /** Tope de páginas: corta una paginación que no termina. */
  private static final int MAX_PAGES = 100;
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

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses
   * @param serviceTokenParam token de servicio M2M
   * @param tokenProviderParam emisor de tokens M2M si el estático está vacío */
  @Autowired
  public GatewayCoursesRosterClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      @Value("${llm.courses.service-token:}") String serviceTokenParam,
      CourseServiceTokenProvider tokenProviderParam) {
    this.client = builder.baseUrl(gatewayBaseUrl).build();
    this.serviceToken = serviceTokenParam;
    this.tokenProvider = tokenProviderParam;
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, String> rolesOf(UUID courseCohortId, CallerIdentity caller) {
    Map<UUID, String> roles = new HashMap<>();
    try {
      for (int page = 0; page < MAX_PAGES; page++) {
        ParticipantPage body = page(courseCohortId, page, caller);
        if (body == null || body.content() == null) {
          return roles;
        }
        collect(body.content(), roles);
        if (isLast(body, page)) {
          return roles;
        }
      }
    } catch (RestClientResponseException exception) {
      return mapFailure(exception, courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    LOG.warn("Participantes de la cohorte cortados en {} páginas: course_cohort_id={}",
        MAX_PAGES, courseCohortId);
    return roles;
  }

  private static void collect(List<Participant> participants, Map<UUID, String> roles) {
    for (Participant item : participants) {
      if (item.userId() != null && item.role() != null && !item.role().isBlank()) {
        roles.put(item.userId(), item.role());
      }
    }
  }

  private static boolean isLast(ParticipantPage body, int page) {
    return body.totalPages() == null
        ? body.content().size() < PAGE_SIZE
        : page + 1 >= body.totalPages();
  }

  private ParticipantPage page(UUID courseCohortId, int page, CallerIdentity caller) {
    return client
        .get()
        .uri(uri -> uri.path("/api/course/course-cohorts/{courseCohortId}/participants")
            .queryParam("page", page).queryParam("size", PAGE_SIZE).build(courseCohortId))
        .headers(headers -> propagateCorrelation(headers, caller))
        .accept(MediaType.APPLICATION_JSON)
        .retrieve()
        .body(ParticipantPage.class);
  }

  private static Map<UUID, String> mapFailure(
      RestClientResponseException exception, UUID courseCohortId) {
    int status = exception.getStatusCode().value();
    if (status == HttpStatus.NOT_FOUND.value()) {
      // Cursos solo lista cohortes activas: una archivada o inexistente queda
      // sin roles, y su consumo histórico fuera de ambas pestañas.
      return Map.of();
    }
    if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
      // Courses rechazó al servicio: es de configuración, no del administrador.
      LOG.warn("Courses rechazó al servicio al listar participantes: status={}", status);
      throw CatalogCodes.badGateway("Courses no autorizó al servicio", COURSES, exception)
          .withHttpStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
    }
    LOG.warn("Courses falló al listar participantes: status={} course_cohort_id={}",
        status, courseCohortId);
    throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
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

  /** Página de participantes; el resto de los campos se ignora.
   * @param content participantes de la página
   * @param totalPages páginas totales */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record ParticipantPage(
      List<Participant> content, @JsonProperty("total_pages") Integer totalPages) { }

  /** Solo usuario y rol: nombre, email y demás datos personales se ignoran.
   * @param userId usuario; ausente si el participante aún no tiene cuenta
   * @param role rol en la cohorte */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record Participant(@JsonProperty("user_id") UUID userId, String role) { }
}
