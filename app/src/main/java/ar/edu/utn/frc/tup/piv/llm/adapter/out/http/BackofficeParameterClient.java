package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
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

/** Lee parámetros globales de Backoffice, por M2M y vía Gateway.
 * Necesita el scope {@code backoffice.parameters.read}. */
@Component
public class BackofficeParameterClient implements ParameterSourcePort {

  /** Mensaje seguro cuando Backoffice no responde. */
  private static final String UNAVAILABLE = "Backoffice no está disponible";
  /** Audiencia de Backoffice en el Gateway. */
  private static final String AUDIENCE = "backoffice-service";
  /** Conexión y lectura acotadas: corre dentro de una calibración. */
  private static final Duration TIMEOUT = Duration.ofMillis(1500);

  /** Cliente HTTP hacia Backoffice, vía el API Gateway. */
  private final RestClient client;
  /** Token M2M con la audiencia de Backoffice. */
  private final CourseServiceTokenProvider tokenProvider;

  /** @param builder builder de {@link RestClient}
   * @param baseUrl URL base del Gateway
   * @param clientId id del cliente M2M de llm-service
   * @param clientSecret secreto del cliente M2M
   * @param scope scope que Backoffice exige para leer parámetros
   * @param usersBaseUrl URL base del Gateway para pedir el token */
  @Autowired
  public BackofficeParameterClient(
      RestClient.Builder builder,
      @Value("${llm.backoffice.base-url:${llm.courses.base-url}}")
      String baseUrl,
      @Value("${app.client-id:llm-service}") String clientId,
      @Value("${app.client-secret:}") String clientSecret,
      @Value("${llm.backoffice.token-scope:backoffice.parameters.read}")
      String scope,
      @Value("${llm.users.base-url:http://api-gateway:8080}")
      String usersBaseUrl) {
    this(hardened(builder, baseUrl),
        ClientCredentialsCourseServiceTokenProvider.forAudience(builder,
            usersBaseUrl, clientId, clientSecret,
            new ClientCredentialsCourseServiceTokenProvider.Target(scope,
                AUDIENCE)));
  }

  /** Constructor para pruebas con un proveedor de token dado.
   * @param builder builder de {@link RestClient}
   * @param baseUrl URL base del Gateway
   * @param tokenProviderParam proveedor del token M2M */
  public BackofficeParameterClient(RestClient.Builder builder, String baseUrl,
      CourseServiceTokenProvider tokenProviderParam) {
    this(builder.baseUrl(baseUrl).build(), tokenProviderParam);
  }

  private BackofficeParameterClient(RestClient clientParam,
      CourseServiceTokenProvider tokenProviderParam) {
    this.client = clientParam;
    this.tokenProvider = tokenProviderParam;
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
  public Optional<JsonNode> read(String key) {
    JsonNode body;
    try {
      body = client.get().uri("/api/backoffice/parameters/{key}", key)
          .headers(this::propagateCorrelation)
          .accept(MediaType.APPLICATION_JSON)
          .retrieve().body(JsonNode.class);
    } catch (RestClientResponseException failure) {
      if (failure.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
        return Optional.empty();
      }
      throw CatalogCodes.unavailable(UNAVAILABLE, "backoffice", failure);
    } catch (RuntimeException failure) {
      throw CatalogCodes.unavailable(UNAVAILABLE, "backoffice", failure);
    }
    return body == null || !body.hasNonNull("value")
        ? Optional.empty() : Optional.of(body.get("value"));
  }

  /** Token M2M y la traza de la calibración que hace la lectura.
   * @param headers cabeceras del pedido */
  private void propagateCorrelation(MultiValueMap<String, String> headers) {
    headers.set(HttpHeaders.AUTHORIZATION,
        "Bearer " + tokenProvider.getAccessToken());
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set("X-Request-Id", requestId != null && !requestId.isBlank()
        ? requestId : UUID.randomUUID().toString());
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (traceparent != null && !traceparent.isBlank()) {
      headers.set("traceparent", traceparent);
    }
  }
}
