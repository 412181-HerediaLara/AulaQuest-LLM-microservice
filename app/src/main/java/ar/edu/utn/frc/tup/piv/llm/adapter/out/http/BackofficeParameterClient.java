package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Lee el valor efectivo de Backoffice por M2M y Gateway. Requiere el scope
 * {@code backoffice.parameters.read}. */
@Component
public class BackofficeParameterClient implements ParameterSourcePort {

  /** Mensaje seguro cuando Backoffice no responde. */
  private static final String UNAVAILABLE = "Backoffice no está disponible";
  /** Audiencia de Backoffice en el Gateway. */
  private static final String AUDIENCE = "backoffice-service";
  /** Conexión y lectura acotadas: corre dentro de una calibración. */
  private static final Duration TIMEOUT = Duration.ofMillis(1500);
  /** Deja el HTTP de una lectura fallida; nunca el token ni el cuerpo. */
  private static final Logger LOG = LoggerFactory.getLogger(BackofficeParameterClient.class);

  /** Cliente HTTP hacia Backoffice, vía el API Gateway. */
  private final RestClient client;
  /** Shared provider for tenant-bound and platform tokens. */
  private final OrganizationServiceToken tokens;
  /** Scopes requested for the Backoffice audience. */
  private final List<String> scopes;

  /** @param builder builder de {@link RestClient}
   * @param baseUrl URL base del Gateway
   * @param tokensParam shared service token provider
   * @param scope scope que Backoffice exige para leer parámetros */
  @Autowired
  public BackofficeParameterClient(
      RestClient.Builder builder,
      @Value("${llm.backoffice.base-url:${llm.courses.base-url}}")
      String baseUrl,
      OrganizationServiceToken tokensParam,
      @Value("${llm.backoffice.token-scope:backoffice.parameters.read}")
      String scope) {
    this.client = hardened(builder, baseUrl);
    this.tokens = tokensParam;
    this.scopes = List.of(scope);
  }

  /** Constructor para pruebas, sin hardening del cliente HTTP.
   * @param builder builder de {@link RestClient}
   * @param baseUrl URL base del Gateway
   * @param tokensParam shared service token provider */
  public BackofficeParameterClient(RestClient.Builder builder, String baseUrl,
      OrganizationServiceToken tokensParam) {
    this.client = builder.baseUrl(baseUrl).build();
    this.tokens = tokensParam;
    this.scopes = List.of("backoffice.parameters.read");
  }

  /** @param builder builder compartido; se clona para no tocar otro cliente
   * @param baseUrl URL base del Gateway
   * @return cliente sin redirects y con tiempos acotados */
  private static RestClient hardened(RestClient.Builder builder, String baseUrl) {
    var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(TIMEOUT).build());
    factory.setReadTimeout(TIMEOUT);
    return builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<JsonNode> read(UUID organizationId, String key) {
    JsonNode body;
    try {
      // Organization read: the tenant token claim supplies the Gateway header
      // and the query is only a comparator. Platform read (null organization):
      // /effective always demands X-Organization-Id, so it uses /{key}, which
      // answers the platform default with an organization-less token.
      String token = organizationId == null
          ? tokens.forPlatform(AUDIENCE, scopes)
          : tokens.forOrganization(AUDIENCE, scopes, organizationId);
      var request = client.get();
      String path = organizationId == null
          ? "/api/backoffice/parameters/{key}"
          : "/api/backoffice/parameters/{key}/effective?organization_id={organizationId}";
      Object[] uriVariables = organizationId == null
          ? new Object[] {key} : new Object[] {key, organizationId};
      body = request.uri(path, uriVariables)
          .headers(headers -> propagateCorrelation(headers, token))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve().body(JsonNode.class);
    } catch (RestClientResponseException failure) {
      if (failure.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
        if (organizationId == null) {
          LOG.warn("Backoffice respondió 404 al leer {} de plataforma", key);
        }
        return Optional.empty();
      }
      LOG.warn("No se pudo leer {} de Backoffice (HTTP {})", key,
          failure.getStatusCode().value());
      throw CatalogCodes.unavailable(UNAVAILABLE, "backoffice", failure);
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo leer {} de Backoffice [{}]: {}", key,
          failure.getClass().getSimpleName(), rootMessage(failure));
      throw CatalogCodes.unavailable(UNAVAILABLE, "backoffice", failure);
    }
    return body == null || !body.hasNonNull("value")
        ? Optional.empty() : Optional.of(body.get("value"));
  }

  /** @param failure fallo de la lectura
   * @return mensaje de la causa raíz, sin token ni cuerpo de respuesta */
  private static String rootMessage(Throwable failure) {
    Throwable root = failure;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  /** Token M2M y la traza de la calibración que hace la lectura.
   * @param headers cabeceras del pedido
   * @param token token de servicio de la organización */
  private void propagateCorrelation(MultiValueMap<String, String> headers, String token) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set("X-Request-Id", requestId != null && !requestId.isBlank()
        ? requestId : UUID.randomUUID().toString());
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (traceparent != null && !traceparent.isBlank()) {
      headers.set("traceparent", traceparent);
    }
  }
}
