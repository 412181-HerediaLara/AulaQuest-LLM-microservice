package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeListPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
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

/** Pide a Desafíos, por M2M y vía Gateway, los desafíos de una cohorte. */
@Component
public class GatewayChallengeListClient implements ChallengeListPort {
  /** Mensaje seguro para el cliente cuando Desafíos no responde. */
  private static final String CHALLENGES_UNAVAILABLE = "Desafíos no está disponible";
  /** Audiencia de Desafíos en el Gateway. */
  private static final String CHALLENGE_AUDIENCE = "challenge-service";
  /** Cliente HTTP hacia Desafíos, vía el API Gateway. */
  private final RestClient client;
  /** Shared provider; the token is bound to the organization of the cohort. */
  private final ServiceTokenProvider tokenProvider;
  /** Scope requested for the Challenges audience. */
  private final List<String> scopes;
  /** Organization that owns the cohort whose challenges are listed. */
  private final CourseCallOrganization callOrganization;

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param tokenProviderParam shared service token provider
   * @param scope scope que Desafíos exige para listar
   * @param callOrganizationParam organization owning the cohort */
  @Autowired
  public GatewayChallengeListClient(
      RestClient.Builder builder,
      @Value("${llm.challenges.base-url:${llm.courses.base-url}}") String gatewayBaseUrl,
      ServiceTokenProvider tokenProviderParam,
      @Value("${llm.challenges.token-scope:challenge.catalog.read}") String scope,
      CourseCallOrganization callOrganizationParam) {
    this.client = builder.baseUrl(gatewayBaseUrl).build();
    this.tokenProvider = tokenProviderParam;
    this.scopes = List.of(scope);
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
          .uri("/api/challenge/course-cohorts/{courseCohortId}/challenges", courseCohortId)
          .headers(headers -> propagateCorrelation(headers, caller, organizationId))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve()
          .body(new ParameterizedTypeReference<>() { });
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
    if (organizationId == null) {
      throw new OrganizationScopeContext.OrganizationScopeUnavailableException();
    }
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer "
        + tokenProvider.token(CHALLENGE_AUDIENCE, scopes, null, organizationId));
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
