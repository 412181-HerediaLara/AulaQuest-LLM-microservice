package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/** Pide a Desafíos, por M2M y vía Gateway, los desafíos de una cohorte. */
@Component
public class GatewayChallengeListClient implements ChallengeListPort {
  /** Mensaje seguro para el cliente cuando Desafíos no responde. */
  private static final String CHALLENGES_UNAVAILABLE = "Desafíos no está disponible";
  /** Audiencia de Desafíos en el Gateway. */
  private static final String CHALLENGE_AUDIENCE = "challenge-service";
  /** Cliente HTTP hacia Desafíos, vía el API Gateway. */
  private final RestClient client;
  /** Token M2M con la audiencia de Desafíos. */
  private final CourseServiceTokenProvider tokenProvider;

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param clientId id del cliente M2M de llm-service
   * @param clientSecret secreto del cliente M2M
   * @param scope scope que Desafíos exige para listar
   * @param usersBaseUrl URL base del Gateway para pedir el token */
  @Autowired
  public GatewayChallengeListClient(
      RestClient.Builder builder,
      @Value("${llm.challenges.base-url:${llm.courses.base-url}}") String gatewayBaseUrl,
      @Value("${app.client-id:llm-service}") String clientId,
      @Value("${app.client-secret:}") String clientSecret,
      @Value("${llm.challenges.token-scope:challenge.catalog.read}") String scope,
      @Value("${llm.users.base-url:http://api-gateway:8080}") String usersBaseUrl) {
    this(builder, gatewayBaseUrl,
        ClientCredentialsCourseServiceTokenProvider.forAudience(
            builder, usersBaseUrl, clientId, clientSecret,
            new ClientCredentialsCourseServiceTokenProvider.Target(scope, CHALLENGE_AUDIENCE)));
  }

  /**
   * Constructor para pruebas con un proveedor de token dado.
   * @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param tokenProviderParam proveedor del token M2M
   */
  public GatewayChallengeListClient(
      RestClient.Builder builder, String gatewayBaseUrl, CourseServiceTokenProvider tokenProviderParam) {
    this.client = builder.baseUrl(gatewayBaseUrl).build();
    this.tokenProvider = tokenProviderParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<ChallengeSummary> challengesOf(UUID courseCohortId, CallerIdentity caller) {
    List<ChallengeResponse> response;
    try {
      response = client
          .get()
          .uri("/api/challenge/course-cohorts/{courseCohortId}/challenges", courseCohortId)
          .headers(headers -> propagateCorrelation(headers, caller))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve()
          .body(new ParameterizedTypeReference<>() { });
    } catch (RuntimeException exception) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, CHALLENGES_UNAVAILABLE, exception);
    }
    if (response == null) {
      return List.of();
    }
    return response.stream()
        .map(item -> new ChallengeSummary(item.id(), item.title(), item.status()))
        .toList();
  }

  private void propagateCorrelation(MultiValueMap<String, String> headers, CallerIdentity caller) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + tokenProvider.getAccessToken());
    headers.set(
        "X-Request-Id",
        caller != null && caller.requestId() != null
            ? caller.requestId()
            : UUID.randomUUID().toString());
    if (caller != null && caller.traceparent() != null && !caller.traceparent().isBlank()) {
      headers.set("traceparent", caller.traceparent());
    }
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record ChallengeResponse(UUID id, String title, String status) { }
}
