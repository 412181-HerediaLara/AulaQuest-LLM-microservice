package ar.edu.utn.frc.tup.piv.llm.adapter.out.market;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Monetary authority of B8 (option B of #416): reads the coin hold from
 * Accounting via the Gateway with LLM's own token, by hold id or by order.
 * The tenant comes from the token. Any failure or incomplete body is
 * UNVERIFIABLE; a hold of another operation, or a hold reference that is not
 * a UUID, is a contradiction. */
@Component
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
public final class AccountingHoldVerifier implements MonetaryDebitVerificationPort {
  /** Accounting's private path for coin holds. */
  static final String HOLDS = "/api/accounting/holds";
  /** Failures are logged by kind only: no token, body or hold content. */
  private static final Logger LOG = LoggerFactory.getLogger(AccountingHoldVerifier.class);
  /** Client bound to the Gateway, without redirects. */
  private final RestClient client;
  /** LLM's own organization-bound service token. */
  private final OrganizationServiceToken tokens;
  /** Audience of Accounting in the Gateway. */
  private final String audience;
  /** Read scope Accounting requires for hold lookups. */
  private final List<String> scopes;

  /** @param builder shared RestClient builder
   * @param baseUrl Gateway base URL
   * @param tokensParam organization-bound service token provider
   * @param audienceParam Accounting audience
   * @param scopeParam Accounting read scope
   * @param timeoutMs connect and read timeout */
  public AccountingHoldVerifier(RestClient.Builder builder,
      @Value("${llm.credits.market.accounting.base-url:${app.gateway-url}}") String baseUrl,
      OrganizationServiceToken tokensParam,
      @Value("${llm.credits.market.accounting.audience:accounting-service}") String audienceParam,
      @Value("${llm.credits.market.accounting.scope:accounting.account.read}") String scopeParam,
      @Value("${llm.credits.market.accounting.timeout-ms:2000}") long timeoutMs) {
    Duration timeout = Duration.ofMillis(timeoutMs);
    URI origin = URI.create(baseUrl);
    if (timeoutMs <= 0 || origin.getHost() == null || origin.getUserInfo() != null
        || origin.getQuery() != null || origin.getFragment() != null || !List.of("http", "https").contains(origin.getScheme())) {
      throw new IllegalArgumentException("Accounting verification needs an HTTP Gateway origin and positive timeout");
    }
    // Never follow redirects: that would send LLM's bearer to another host.
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(timeout).build());
    factory.setReadTimeout(timeout);
    client = builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
    tokens = tokensParam;
    audience = audienceParam;
    scopes = List.of(scopeParam);
  }

  @Override
  public Verification verify(Claim claim) {
    UUID declared = null;
    if (claim.hold() != null) {
      declared = AccountingHoldResponse.uuid(claim.hold());
      if (declared == null) {
        return Verification.contradiction();
      }
    }
    try {
      String body = declared == null ? byOrder(claim) : byId(claim, declared);
      return AccountingHoldResponse.verify(body, claim);
    } catch (RestClientResponseException failure) {
      LOG.warn("Accounting hold unverifiable: HTTP {}", failure.getStatusCode().value());
    } catch (RuntimeException failure) {
      LOG.warn("Accounting hold unverifiable: {}", failure.getClass().getSimpleName());
    }
    return Verification.unverifiable();
  }

  private String byId(Claim claim, UUID hold) {
    return client.get().uri(HOLDS + "/{hold_id}", hold)
        .headers(headers -> correlate(headers, claim.organization()))
        .accept(MediaType.APPLICATION_JSON).exchange((request, response) ->
            response.getStatusCode() == HttpStatus.OK ? response.bodyTo(String.class) : null);
  }

  private String byOrder(Claim claim) {
    return client.get().uri(HOLDS + "?course_id={course}&student_id={student}&order_id={order}",
            claim.cohort(), claim.student(), claim.order())
        .headers(headers -> correlate(headers, claim.organization()))
        .accept(MediaType.APPLICATION_JSON).exchange((request, response) ->
            response.getStatusCode() == HttpStatus.OK ? response.bodyTo(String.class) : null);
  }

  private void correlate(MultiValueMap<String, String> headers, UUID organization) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.forOrganization(audience, scopes, organization));
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set("X-Request-Id", TraceContext.isValidRequestId(requestId) ? requestId : UUID.randomUUID().toString());
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    headers.set("traceparent", TraceContext.isValidTraceparent(traceparent) ? traceparent : TraceContext.newRoot());
  }

}
