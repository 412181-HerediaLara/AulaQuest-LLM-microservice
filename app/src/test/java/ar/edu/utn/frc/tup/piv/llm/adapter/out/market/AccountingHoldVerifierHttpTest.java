package ar.edu.utn.frc.tup.piv.llm.adapter.out.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.OrganizationServiceToken;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Claim;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Status;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Verification;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

/** The adapter against a real HTTP server with the shape of Accounting's
 * {@code CoinHoldStatusResponse} ({@code tpi-accounting} develop f4f61db). */
class AccountingHoldVerifierHttpTest {
  private static final String TRACE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final String OFFER = "1234";
  private static final long CREDITS = 5000;
  private final UUID organization = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID hold = UUID.randomUUID();
  private final String order = UUID.randomUUID().toString();
  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private final AtomicReference<String> requestId = new AtomicReference<>();
  private final AtomicReference<String> traceparent = new AtomicReference<>();
  private final OrganizationServiceToken tokens = mock(OrganizationServiceToken.class);
  private volatile int status = 200;
  private volatile String body;
  private volatile long delayMs;
  private HttpServer server;
  private AccountingHoldVerifier verifier;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      requests.add(exchange.getRequestURI().toString());
      authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
      requestId.set(exchange.getRequestHeaders().getFirst("X-Request-Id"));
      traceparent.set(exchange.getRequestHeaders().getFirst("traceparent"));
      sleep(delayMs);
      byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
      if (payload.length > 0) {
        exchange.getResponseBody().write(payload);
      }
      exchange.close();
    });
    server.start();
    when(tokens.forOrganization(any(), any(), any())).thenReturn("llm-token");
    verifier = new AccountingHoldVerifier(RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(),
        tokens, "accounting-service", "accounting.account.read", 300);
    body = hold("COMMITTED", "DIRECT_PURCHASE");
  }

  @AfterEach
  void stop() {
    server.stop(0);
    MDC.clear();
  }

  @Test
  void committedHoldOfTheSamePurchaseBindsTheClaimWithLlmsOwnIdentity() {
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "req-b8");
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, TRACE);
    Claim claim = claim(hold.toString());
    Verification answer = verifier.verify(claim);
    assertThat(answer.status()).isEqualTo(Status.COMMITTED);
    assertThat(answer.binds(claim)).isTrue();
    assertThat(requests).containsExactly(AccountingHoldVerifier.HOLDS + "/" + hold);
    assertThat(authorization.get()).isEqualTo("Bearer llm-token");
    assertThat(requestId.get()).isEqualTo("req-b8");
    assertThat(traceparent.get()).isEqualTo(TRACE);
    verify(tokens).forOrganization(eq("accounting-service"), eq(List.of("accounting.account.read")), eq(organization));
  }

  @Test
  void largeCreditQuantityIsVerified() {
    long credits = 2147483650L;
    body = hold("COMMITTED", "DIRECT_PURCHASE").replace("\"credits_quantity\":" + CREDITS,
        "\"credits_quantity\":" + credits);
    Claim claim = new Claim(organization, cohort, student, order, OFFER, credits, hold.toString());
    Verification answer = verifier.verify(claim);
    assertThat(answer.status()).isEqualTo(Status.COMMITTED);
    assertThat(answer.credits()).isEqualTo(credits);
    assertThat(answer.binds(claim)).isTrue();
  }

  @Test
  void accountingStatesMapToTheAuthorityStatesAndUnknownOnesAreUnverifiable() {
    body = hold("PENDING", "DIRECT_PURCHASE");
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.HELD);
    body = hold("RELEASED", "DIRECT_PURCHASE");
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.RELEASED);
    body = hold("HELD", "DIRECT_PURCHASE");
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
    body = body.replace("\"status\":\"HELD\",", "");
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
  }

  @Test
  void anotherOrganizationCohortStudentOrderOfferOrQuantityNeverBinds() {
    Claim claim = claim(hold.toString());
    for (String forged : List.of(organization.toString(), cohort.toString(), student.toString(), order,
        "\"" + OFFER + "\"", "\"credits_quantity\":" + CREDITS)) {
      String replacement = forged.startsWith("\"credits") ? "\"credits_quantity\":10" : forged.startsWith("\"")
          ? "\"999\"" : UUID.randomUUID().toString();
      body = hold("COMMITTED", "DIRECT_PURCHASE").replace(forged, replacement);
      Verification answer = verifier.verify(claim);
      assertThat(answer.status()).as(forged).isEqualTo(Status.COMMITTED);
      assertThat(answer.binds(claim)).as(forged).isFalse();
    }
  }

  @Test
  void holdOfAnotherOperationContradictsInsteadOfBeingRetried() {
    body = hold("COMMITTED", "AUCTION_BID");
    Verification answer = verifier.verify(claim(hold.toString()));
    assertThat(answer.status()).isNotEqualTo(Status.UNVERIFIABLE);
    assertThat(answer.binds(claim(hold.toString()))).isFalse();
  }

  @Test
  void holdReferenceThatIsNotAUuidIsAMismatchWithoutCallingAccounting() {
    Verification answer = verifier.verify(claim("not-a-uuid"));
    assertThat(answer.status()).isNotEqualTo(Status.UNVERIFIABLE);
    assertThat(answer.binds(claim("not-a-uuid"))).isFalse();
    assertThat(requests).isEmpty();
  }

  @Test
  void incompleteOrUnreadableEvidenceIsUnverifiable() {
    body = hold("COMMITTED", "DIRECT_PURCHASE").replace("\"" + OFFER + "\"", "null");
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
    body = hold("COMMITTED", "DIRECT_PURCHASE").replace(organization.toString(), "not-a-tenant");
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
    body = "{not json";
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
    body = null;
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
  }

  @Test
  void rejectsCoercionsDuplicateFieldsTrailingJsonAndOverflow() {
    var claim = claim(hold.toString());
    String valid = hold("COMMITTED", "DIRECT_PURCHASE");
    for (String quantity : List.of("\"5000\"", "5000.0", "9223372036854775808", "0")) {
      body = valid.replace("\"credits_quantity\":" + CREDITS, "\"credits_quantity\":" + quantity);
      assertThat(verifier.verify(claim).status()).isEqualTo(Status.UNVERIFIABLE);
    }
    body = valid.replace("\"status\":", "\"status\":\"COMMITTED\",\"status\":");
    assertThat(verifier.verify(claim).status()).isEqualTo(Status.UNVERIFIABLE);
    body = valid + "{}";
    assertThat(verifier.verify(claim).status()).isEqualTo(Status.UNVERIFIABLE);
    body = valid;
    status = 201;
    assertThat(verifier.verify(claim).status()).isEqualTo(Status.UNVERIFIABLE);
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 403, 404, 500, 502, 503})
  void anyHttpFailureIsUnverifiable(int failure) {
    status = failure;
    body = "{\"type\":\"about:blank\",\"status\":" + failure + "}";
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
  }

  @Test
  void timeoutAndMissingServiceIdentityAreUnverifiable() {
    delayMs = 1500;
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
    delayMs = 0;
    when(tokens.forOrganization(any(), any(), any())).thenThrow(new IllegalStateException("no client credentials"));
    assertThat(verifier.verify(claim(hold.toString())).status()).isEqualTo(Status.UNVERIFIABLE);
  }

  @Test
  void unknownHoldIsResolvedByTheOrderOfTheSameStudentAndCohort() {
    Claim claim = claim(null);
    Verification answer = verifier.verify(claim);
    assertThat(answer.binds(claim)).isTrue();
    assertThat(answer.hold()).isEqualTo(hold.toString());
    assertThat(requests).containsExactly(AccountingHoldVerifier.HOLDS + "?course_id=" + cohort + "&student_id=" + student
        + "&order_id=" + order);
    assertThat(requestId.get()).isNotBlank();
  }

  @Test
  void identitiesAreComparedAsUuidsNotBySpelling() {
    body = hold("COMMITTED", "DIRECT_PURCHASE").replace(order, order.toUpperCase(Locale.ROOT));
    Claim upper = claim(hold.toString().toUpperCase(Locale.ROOT));
    assertThat(verifier.verify(upper).binds(upper)).isTrue();
  }

  private Claim claim(String declared) {
    return new Claim(organization, cohort, student, order, OFFER, CREDITS, declared);
  }

  private String hold(String state, String type) {
    return "{\"hold_id\":\"" + hold + "\",\"order_id\":\"" + order + "\",\"order_type\":\"" + type + "\","
        + "\"amount\":250,\"status\":\"" + state + "\",\"expires_at\":\"2026-11-10T12:00:00Z\",\"release_reason\":null,"
        + "\"organization_id\":\"" + organization + "\",\"student_id\":\"" + student + "\",\"course_id\":\"" + cohort
        + "\",\"offer_id\":\"" + OFFER + "\",\"credits_quantity\":" + CREDITS + "}";
  }

  private static void sleep(long millis) {
    if (millis <= 0) {
      return;
    }
    try {
      Thread.sleep(millis);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }
}
