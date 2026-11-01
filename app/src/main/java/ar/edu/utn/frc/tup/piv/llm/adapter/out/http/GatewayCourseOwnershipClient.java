package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Asks Cursos, with a service token, whether an organization owns a course
 * cohort. The token is bound to the asserted organization, so Cursos compares
 * the header the Gateway writes from the claim against the row it persists and
 * answers the uniform 404 when it does not match, so
 * this client is the authoritative check before the service records an owner.
 */
@Component
public class GatewayCourseOwnershipClient implements CourseOwnershipPort {
  /** Dependencia consultada, para el log. */
  private static final String COURSES = "courses";
  /** Timeout por defecto de conexión y lectura, en milisegundos. */
  private static final long DEFAULT_TIMEOUT_MS = 1500;

  /** Registro de diagnóstico; nunca incluye el token ni el cuerpo. */
  private static final Logger LOG =
      LoggerFactory.getLogger(GatewayCourseOwnershipClient.class);

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;
  /** Token Bearer M2M de lectura de cursos. */
  private final OrganizationServiceToken bearerToken;

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Cursos
   * @param bearerTokenParam token Bearer M2M hacia Cursos
   * @param timeoutMs timeout de conexión y de lectura, en milisegundos */
  @Autowired
  public GatewayCourseOwnershipClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      OrganizationServiceToken bearerTokenParam,
      @Value("${llm.courses.ownership-timeout-ms:" + DEFAULT_TIMEOUT_MS + "}") long timeoutMs) {
    this(builder, gatewayBaseUrl, bearerTokenParam,
        boundedWithoutRedirects(Duration.ofMillis(timeoutMs)));
  }

  /** Constructor sin timeout propio, para pruebas con un servidor simulado.
   * @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Cursos
   * @param bearerTokenParam token Bearer M2M hacia Cursos */
  GatewayCourseOwnershipClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken bearerTokenParam) {
    this(builder, gatewayBaseUrl, bearerTokenParam, null);
  }

  private GatewayCourseOwnershipClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken bearerTokenParam,
      ClientHttpRequestFactory requestFactory) {
    RestClient.Builder configured = builder.baseUrl(gatewayBaseUrl);
    if (requestFactory != null) {
      configured = configured.requestFactory(requestFactory);
    }
    this.client = configured.build();
    this.bearerToken = bearerTokenParam;
  }

  /** {@inheritDoc} */
  @Override
  public Ownership verify(UUID courseCohortId, UUID organizationId) {
    if (courseCohortId == null || organizationId == null) {
      return Ownership.NOT_OWNED;
    }
    try {
      client
          .get()
          .uri(
              "/api/course/course-cohorts/{courseCohortId}?organization_id={organizationId}",
              courseCohortId,
              organizationId)
          .headers(headers -> propagateCorrelation(headers, organizationId))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve()
          .toBodilessEntity();
      return Ownership.OWNED;
    } catch (RestClientResponseException exception) {
      if (HttpStatus.NOT_FOUND.isSameCodeAs(exception.getStatusCode())) {
        return Ownership.NOT_OWNED;
      }
      LOG.warn(
          "Cursos no pudo verificar la organización del curso: status={}",
          exception.getStatusCode().value());
      return Ownership.UNAVAILABLE;
    } catch (RuntimeException exception) {
      LOG.warn(
          "Cursos no respondió al verificar la organización del curso: tipo={}",
          exception.getClass().getSimpleName());
      return Ownership.UNAVAILABLE;
    }
  }

  private void propagateCorrelation(MultiValueMap<String, String> headers, UUID organizationId) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken.forCourses(organizationId));
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set(
        "X-Request-Id",
        requestId != null && !requestId.isBlank()
            ? requestId
            : UUID.randomUUID().toString());
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (traceparent != null && !traceparent.isBlank()) {
      headers.set("traceparent", traceparent);
    }
  }

  private static ClientHttpRequestFactory boundedWithoutRedirects(Duration timeout) {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(timeout)
                .build());
    factory.setReadTimeout(timeout);
    return factory;
  }
}
