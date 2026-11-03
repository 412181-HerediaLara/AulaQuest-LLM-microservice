package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class BackofficeParameterClientTest {
  private static final UUID ORG_A = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("bbbbbbbb-0000-4000-8000-00000000000b");
  private static final String URL =
      "http://gateway/api/backoffice/parameters/PAR-14/effective?organization_id=" + ORG_A;
  /** Records the organization and audience each token was requested for. */
  private final List<String> requested = new ArrayList<>();

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private final BackofficeParameterClient client = new BackofficeParameterClient(
      builder, "http://gateway", new OrganizationServiceToken(
          (audience, scopes, onBehalfOf, organizationId) -> {
            requested.add(audience + "|" + scopes + "|" + organizationId);
            return "svc-token-" + organizationId;
          }));

  @Test
  void readsTheCurrentValueSendingBearerAndARequestId() {
    server.expect(requestTo(URL))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer svc-token-" + ORG_A))
        .andExpect(header("X-Request-Id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.emptyOrNullString())))
        .andRespond(withSuccess("""
            {"key":"PAR-14","name":"Tolerancia","value":{"average":5,"dimension":10},
             "version":2,"status":"CONFIRMED","extra":true}
            """, MediaType.APPLICATION_JSON));

    var value = client.read(ORG_A, "PAR-14");

    assertThat(value).isPresent();
    assertThat(value.get().path("average").asInt()).isEqualTo(5);
    assertThat(value.get().path("dimension").asInt()).isEqualTo(10);
    server.verify();
  }

  @Test
  void propagatesTheRequestIdAndTraceparentOfTheCurrentCalibration() {
    String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    server.expect(requestTo(URL))
        .andExpect(header("X-Request-Id", "req-calib-1"))
        .andExpect(header("traceparent", traceparent))
        .andRespond(withSuccess("{\"value\":{\"average\":5,\"dimension\":10}}", MediaType.APPLICATION_JSON));

    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "req-calib-1");
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, traceparent);
    try {
      assertThat(client.read(ORG_A, "PAR-14")).isPresent();
    } finally {
      MDC.clear();
    }
    server.verify();
  }

  @Test
  void aParameterBackofficeDoesNotHaveIsEmpty() {
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThat(client.read(ORG_A, "PAR-14")).isEmpty();
  }

  @Test
  void aBodyWithoutAValueIsEmpty() {
    server.expect(requestTo(URL)).andRespond(withSuccess("{\"key\":\"PAR-14\"}", MediaType.APPLICATION_JSON));

    assertThat(client.read(ORG_A, "PAR-14")).isEmpty();
  }

  @Test
  void anEmptyBodyIsEmpty() {
    server.expect(requestTo(URL)).andRespond(withSuccess());

    assertThat(client.read(ORG_A, "PAR-14")).isEmpty();
  }

  @Test
  void aServerErrorIsReportedAsUnavailable() {
    server.expect(requestTo(URL)).andRespond(withServerError());

    assertThatThrownBy(() -> client.read(ORG_A, "PAR-14")).isInstanceOf(CodedException.class);
  }

  @Test
  void aForbiddenResponseIsReportedAsUnavailable() {
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

    assertThatThrownBy(() -> client.read(ORG_A, "PAR-14")).isInstanceOf(CodedException.class);
  }

  @Test
  void aFailureToGetTheTokenIsReportedAsUnavailable() {
    var failing = new BackofficeParameterClient(RestClient.builder(), "http://gateway",
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> {
          throw new IllegalStateException("sin token");
        }));

    assertThatThrownBy(() -> failing.read(ORG_A, "PAR-14")).isInstanceOf(CodedException.class);
  }

  @Test
  void theTokenIsRequestedForTheOrganizationOfTheReadAndItsAudience() {
    server.expect(requestTo(URL))
        .andRespond(withSuccess("{\"value\":{\"average\":5,\"dimension\":10}}", MediaType.APPLICATION_JSON));
    server.expect(requestTo(URL.replace(ORG_A.toString(), ORG_B.toString())))
        .andExpect(header("Authorization", "Bearer svc-token-" + ORG_B))
        .andRespond(withSuccess("{\"value\":{\"average\":4,\"dimension\":9}}", MediaType.APPLICATION_JSON));

    client.read(ORG_A, "PAR-14");
    client.read(ORG_B, "PAR-14");

    assertThat(requested).containsExactly(
        "backoffice-service|[backoffice.parameters.read]|" + ORG_A,
        "backoffice-service|[backoffice.parameters.read]|" + ORG_B);
    server.verify();
  }

  @Test
  void aPlatformReadUsesAnOrglessSharedServiceToken() {
    // /effective exige X-Organization-Id: la lectura de plataforma usa /{key}.
    server.expect(requestTo("http://gateway/api/backoffice/parameters/PAR-14"))
        .andExpect(header("Authorization", "Bearer svc-token-null"))
        .andRespond(withSuccess("{\"value\":{\"average\":5,\"dimension\":10}}",
            MediaType.APPLICATION_JSON));

    assertThat(client.read(null, "PAR-14")).isPresent();
    assertThat(requested).containsExactly("backoffice-service|[backoffice.parameters.read]|null");
    server.verify();
  }

  @Test
  void aPlatformReadTheGatewayRejectsIsReportedAsUnavailable() {
    server.expect(requestTo("http://gateway/api/backoffice/parameters/PAR-14"))
        .andRespond(withStatus(HttpStatus.FORBIDDEN));

    assertThatThrownBy(() -> client.read(null, "PAR-14"))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void aPlatformReadBackofficeDoesNotHaveIsEmpty() {
    server.expect(requestTo("http://gateway/api/backoffice/parameters/PAR-14"))
        .andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThat(client.read(null, "PAR-14")).isEmpty();
  }

  @Test
  void aPlatformReadServerErrorIsReportedAsUnavailable() {
    server.expect(requestTo("http://gateway/api/backoffice/parameters/PAR-14"))
        .andRespond(withServerError());

    assertThatThrownBy(() -> client.read(null, "PAR-14"))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void aPlatformTokenFailureIsReportedAsUnavailable() {
    var failing = new BackofficeParameterClient(RestClient.builder(), "http://gateway",
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> {
          throw new IllegalStateException("sin token", new IllegalArgumentException("causa"));
        }));

    assertThatThrownBy(() -> failing.read(null, "PAR-14")).isInstanceOf(CodedException.class);
  }
}
