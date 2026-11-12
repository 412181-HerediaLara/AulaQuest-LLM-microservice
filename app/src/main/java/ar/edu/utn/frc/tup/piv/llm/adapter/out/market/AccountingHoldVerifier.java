package ar.edu.utn.frc.tup.piv.llm.adapter.out.market;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
  /** The only operation B8 v1 sells. */
  private static final String DIRECT_PURCHASE = "DIRECT_PURCHASE";
  /** Failures are logged by kind only: no token, body or hold content. */
  private static final Logger LOG = LoggerFactory.getLogger(AccountingHoldVerifier.class);
  /** Strict local decoder, isolated from application JSON policy. */
  private static final ObjectMapper JSON = new ObjectMapper()
      .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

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
        .accept(MediaType.APPLICATION_JSON).exchange((request, response) ->
            response.getStatusCode() == HttpStatus.OK ? decode(response.bodyTo(String.class)) : null);
  }

  private HoldResponse byOrder(Claim claim) {
    return client.get().uri(HOLDS + "?course_id={course}&student_id={student}&order_id={order}",
            claim.cohort(), claim.student(), claim.order())
        .headers(headers -> correlate(headers, claim.organization()))
        .accept(MediaType.APPLICATION_JSON).exchange((request, response) ->
            response.getStatusCode() == HttpStatus.OK ? decode(response.bodyTo(String.class)) : null);
  }

  private void correlate(MultiValueMap<String, String> headers, UUID organization) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.forOrganization(audience, scopes, organization));
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set("X-Request-Id", TraceContext.isValidRequestId(requestId) ? requestId : UUID.randomUUID().toString());
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    headers.set("traceparent", TraceContext.isValidTraceparent(traceparent) ? traceparent : TraceContext.newRoot());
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
      UUID parsed = value == null ? null : UUID.fromString(value);
      return parsed != null && parsed.toString().equalsIgnoreCase(value) ? parsed : null;
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  // Fields of Accounting's CoinHoldStatusResponse that option B compares.
  private static HoldResponse decode(String body) {
    if (body == null) {
      return null;
    }
    try {
      JsonNode root = JSON.readTree(body);
      if (root == null || !root.isObject()) {
        return null;
      }
      JsonNode quantity = root.path("credits_quantity");
      return new HoldResponse(uuid(field(root, "hold_id")), field(root, "order_id"), field(root, "order_type"),
          field(root, "status"), field(root, "organization_id"), field(root, "student_id"), field(root, "course_id"),
          field(root, "offer_id"), quantity.isIntegralNumber() && quantity.canConvertToLong() && quantity.longValue() > 0
          ? quantity.longValue() : null);
    } catch (JsonProcessingException malformed) {
      return null;
    }
  }

  private static String field(JsonNode root, String name) {
    JsonNode value = root.path(name);
    return value.isTextual() && !value.textValue().isBlank() ? value.textValue() : null;
  }

  private record HoldResponse(UUID holdId, String orderId, String orderType, String status, String organizationId,
      String studentId, String courseId, String offerId, Long creditsQuantity) {

    /** @return true when every field option B compares is present */
    boolean complete() {
      return holdId != null && orderId != null && orderType != null && organizationId != null && studentId != null
          && courseId != null && offerId != null && creditsQuantity != null;
    }
  }
}
