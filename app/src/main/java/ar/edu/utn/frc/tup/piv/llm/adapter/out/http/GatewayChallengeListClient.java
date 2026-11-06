package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Pide a Desafíos, por M2M y vía Gateway, los desafíos de una cohorte. La
 * ruta, la audiencia y el scope son propiedades ({@code llm.challenges.*}):
 * ningún servicio expone hoy la ruta por defecto, que es la propuesta de LLM
 * (LLM-001). Cuando Desafíos acuerde el contrato, alcanza con configurarla. */
@Component
public class GatewayChallengeListClient implements ChallengeListPort {
  /** Mensaje seguro para el cliente cuando Desafíos no responde. */
  private static final String CHALLENGES_UNAVAILABLE = "Desafíos no está disponible";
  /** Detalle cuando la ruta no existe (404): falta el contrato con Desafíos. */
  private static final String CHALLENGES_NOT_INTEGRATED =
      "La lista de desafíos de la cohorte todavía no está integrada con Desafíos";
  /** Ruta propuesta por LLM, sin implementar en ningún servicio (LLM-001). */
  static final String DEFAULT_LIST_PATH =
      "/api/challenge/course-cohorts/{courseCohortId}/challenges";
  /** Audiencia propuesta por LLM para Desafíos en el Gateway. */
  static final String DEFAULT_AUDIENCE = "challenge-service";
  /** Status de una ruta inexistente en el Gateway o en el destino. */
  private static final int HTTP_NOT_FOUND = 404;
  /** Cliente HTTP hacia Desafíos, vía el API Gateway. */
  private final RestClient client;
  /** Ruta de la lista por cohorte, con {@code {courseCohortId}}. */
  private final String listPath;
  /** Audiencia de Desafíos en el Gateway. */
  private final String audience;
  /** Shared provider; the token is bound to the organization of the cohort. */
  private final OrganizationServiceToken tokenProvider;
  /** Scope requested for the Challenges audience. */
  private final List<String> scopes;
  /** Organization that owns the cohort whose challenges are listed. */
  private final CourseCallOrganization callOrganization;

  /** Con la ruta y la audiencia por defecto.
   * @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param tokenProviderParam shared service token provider
   * @param scope scope que Desafíos exige para listar
   * @param callOrganizationParam organization owning the cohort */
  public GatewayChallengeListClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken tokenProviderParam,
      String scope,
      CourseCallOrganization callOrganizationParam) {
    this(builder, gatewayBaseUrl, tokenProviderParam,
        new Contract(DEFAULT_LIST_PATH, DEFAULT_AUDIENCE, scope), callOrganizationParam);
  }

  // Constructor de Spring: el anterior más la ruta y la audiencia de Desafíos,
  // configurables con llm.challenges.list-path y llm.challenges.audience.
  @Autowired
  GatewayChallengeListClient(
      RestClient.Builder builder,
      @Value("${llm.challenges.base-url:${llm.courses.base-url}}") String gatewayBaseUrl,
      OrganizationServiceToken tokenProviderParam,
      @Value("${llm.challenges.list-path:" + DEFAULT_LIST_PATH + "}") String listPathParam,
      @Value("${llm.challenges.audience:" + DEFAULT_AUDIENCE + "}") String audienceParam,
      @Value("${llm.challenges.token-scope:challenge.catalog.read}") String scope,
      CourseCallOrganization callOrganizationParam) {
    this(builder, gatewayBaseUrl, tokenProviderParam,
        new Contract(listPathParam, audienceParam, scope), callOrganizationParam);
  }

  private GatewayChallengeListClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken tokenProviderParam,
      Contract contract,
      CourseCallOrganization callOrganizationParam) {
    this.client = builder.baseUrl(gatewayBaseUrl).build();
    this.tokenProvider = tokenProviderParam;
    this.listPath = contract.listPath();
    this.audience = contract.audience();
    this.scopes = List.of(contract.scope());
    this.callOrganization = callOrganizationParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<ChallengeSummary> challengesOf(UUID courseCohortId, CallerIdentity caller) {
    List<ChallengeResponse> response;
    try {
      UUID organizationId = callOrganization.forCourse(courseCohortId).orElse(null);
      response = client
          .get()
          .uri(listPath, courseCohortId)
          .headers(headers -> propagateCorrelation(headers, caller, organizationId))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve()
          .body(new ParameterizedTypeReference<>() { });
    } catch (RestClientResponseException exception) {
      throw CatalogCodes.unavailable(
          exception.getStatusCode().value() == HTTP_NOT_FOUND
              ? CHALLENGES_NOT_INTEGRATED
              : CHALLENGES_UNAVAILABLE,
          "challenges", exception);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(CHALLENGES_UNAVAILABLE, "challenges", exception);
    }
    if (response == null) {
      return List.of();
    }
    return response.stream()
        .map(item -> new ChallengeSummary(item.id(), item.title(), item.status()))
        .toList();
  }

  private void propagateCorrelation(
      MultiValueMap<String, String> headers, CallerIdentity caller, UUID organizationId) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer "
        + tokenProvider.forOrganization(audience, scopes, organizationId));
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

  // Ruta, audiencia y scope del contrato con Desafíos.
  private record Contract(String listPath, String audience, String scope) { }
}
