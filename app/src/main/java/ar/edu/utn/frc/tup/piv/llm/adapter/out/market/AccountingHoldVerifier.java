package ar.edu.utn.frc.tup.piv.llm.adapter.out.market;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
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
  /** The only operation B8 v1 sells. */
  private static final String DIRECT_PURCHASE = "DIRECT_PURCHASE";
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
    // Never follow redirects: that would send LLM's bearer to another host.
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(timeout).build());
    factory.setReadTimeout(timeout);
    client = builder.baseUrl(baseUrl).requestFactory(factory).build();
    tokens = tokensParam;
    audience = audienceParam;
    scopes = List.of(scopeParam);
  }

  @Override
  public Verification verify(Claim claim) {
    UUID declared = null;
    if (claim.hold() != null) {
      declared = uuid(claim.hold());
      if (declared == null) {
        return Verification.contradiction();
      }
    }
    try {
      HoldResponse hold = declared == null ? byOrder(claim) : byId(claim, declared);
      return toVerification(hold, claim);
    } catch (RestClientResponseException failure) {
      LOG.warn("Accounting hold unverifiable: HTTP {}", failure.getStatusCode().value());
    } catch (RuntimeException failure) {
      LOG.warn("Accounting hold unverifiable: {}", failure.getClass().getSimpleName());
    }
    return Verification.unverifiable();
  }

  private HoldResponse byId(Claim claim, UUID hold) {
    return client.get().uri(HOLDS + "/{hold_id}", hold)
        .headers(headers -> correlate(headers, claim.organization()))
        .accept(MediaType.APPLICATION_JSON).retrieve().body(HoldResponse.class);
  }

  private HoldResponse byOrder(Claim claim) {
    return client.get().uri(HOLDS + "?course_id={course}&student_id={student}&order_id={order}",
            claim.cohort(), claim.student(), claim.order())
        .headers(headers -> correlate(headers, claim.organization()))
        .accept(MediaType.APPLICATION_JSON).retrieve().body(HoldResponse.class);
  }

  private void correlate(MultiValueMap<String, String> headers, UUID organization) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.forOrganization(audience, scopes, organization));
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set("X-Request-Id", requestId == null || requestId.isBlank() ? UUID.randomUUID().toString() : requestId);
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (traceparent != null && !traceparent.isBlank()) {
      headers.set("traceparent", traceparent);
    }
  }

  private static Verification toVerification(HoldResponse hold, Claim claim) {
    Status status = hold == null ? null : status(hold.status());
    if (status == null || !hold.complete()) {
      return Verification.unverifiable();
    }
    if (!DIRECT_PURCHASE.equals(hold.orderType())) {
      return Verification.contradiction();
    }
    UUID organization = uuid(hold.organizationId());
    UUID cohort = uuid(hold.courseId());
    UUID student = uuid(hold.studentId());
    if (organization == null || cohort == null || student == null) {
      return Verification.unverifiable();
    }
    // Same hold, same order: keep the caller's spelling so only identity is compared.
    String holdId = claim.hold() != null && hold.holdId().equals(uuid(claim.hold())) ? claim.hold() : hold.holdId().toString();
    return new Verification(status, organization, cohort, student, order(hold.orderId(), claim.order()),
        hold.offerId(), hold.creditsQuantity(), holdId);
  }

  private static Status status(String value) {
    if (value == null) {
      return null;
    }
    return switch (value) {
      case "PENDING" -> Status.HELD;
      case "COMMITTED" -> Status.COMMITTED;
      case "RELEASED" -> Status.RELEASED;
      default -> null;
    };
  }

  private static String order(String reported, String claimed) {
    UUID left = uuid(reported);
    return left != null && left.equals(uuid(claimed)) ? claimed : reported;
  }

  private static UUID uuid(String value) {
    try {
      return value == null ? null : UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  // Fields of Accounting's CoinHoldStatusResponse that option B compares.
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record HoldResponse(
      @JsonProperty("hold_id") UUID holdId,
      @JsonProperty("order_id") String orderId,
      @JsonProperty("order_type") String orderType,
      @JsonProperty("status") String status,
      @JsonProperty("organization_id") String organizationId,
      @JsonProperty("student_id") String studentId,
      @JsonProperty("course_id") String courseId,
      @JsonProperty("offer_id") String offerId,
      @JsonProperty("credits_quantity") Integer creditsQuantity) {

    /** @return true when every field option B compares is present */
    boolean complete() {
      return holdId != null && orderId != null && orderType != null && organizationId != null && studentId != null
          && courseId != null && offerId != null && creditsQuantity != null;
    }
  }
}
