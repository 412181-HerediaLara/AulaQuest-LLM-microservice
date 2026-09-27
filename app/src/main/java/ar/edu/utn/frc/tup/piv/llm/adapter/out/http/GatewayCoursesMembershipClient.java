package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Synchronous M2M query to Courses through the platform Gateway. */
@Component
public class GatewayCoursesMembershipClient implements CourseMembershipPort {
  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;

  /** Token de servicio M2M usado para autenticarse ante el Gateway. */
  private final String serviceToken;

  /** @param builder builder de {@link RestClient} usado para construir
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses.
   * @param serviceTokenParam token de servicio M2M. */
  public GatewayCoursesMembershipClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      @Value("${llm.courses.service-token}") String serviceTokenParam) {
    this.client = builder.baseUrl(gatewayBaseUrl).build();
    this.serviceToken = serviceTokenParam;
  }

  /** Consulta la matrícula del usuario en la cohorte contra courses-service.
   * @param courseCohortId cohorte a consultar.
   * @param userId usuario a consultar.
   * @param caller identidad del llamador, usada para propagar trazabilidad.
   * @return el rol y estado de la matrícula.
   * @throws ResponseStatusException 403 si los parámetros son inválidos */
  @Override
  public Membership membership(UUID courseCohortId, UUID userId, CallerIdentity caller) {
    if (courseCohortId == null || userId == null) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "Cohorte o usuario delegado inválido");
    }
    MembershipResponse response;
    try {
      response =
          client
              .get()
              .uri("/api/courses/{courseCohortId}/members/{userId}", courseCohortId, userId)
              .headers(headers -> propagateCorrelation(headers, caller))
              .accept(MediaType.APPLICATION_JSON)
              .retrieve()
              .body(MembershipResponse.class);
    } catch (RestClientResponseException exception) {
      if (exception.getStatusCode().is4xxClientError()) {
        throw new ResponseStatusException(
            HttpStatus.FORBIDDEN, "El actor no pertenece a la cohorte", exception);
      }
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Courses no está disponible", exception);
    } catch (RuntimeException exception) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Courses no está disponible", exception);
    }
    if (response == null) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Matrícula no encontrada");
    }
    return new Membership(response.role(), response.status());
  }

  private void propagateCorrelation(MultiValueMap<String, String> headers, CallerIdentity caller) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken);
    headers.set(
        "X-Request-Id",
        caller != null && caller.requestId() != null
            ? caller.requestId()
            : UUID.randomUUID().toString());
    if (caller != null && caller.traceparent() != null && !caller.traceparent().isBlank()) {
      headers.set("traceparent", caller.traceparent());
    }
  }

  private record MembershipResponse(String role, String status) { }
}
