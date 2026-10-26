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
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class BackofficeParameterClientTest {
  private static final String URL = "http://gateway/api/backoffice/parameters/PAR-14";

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private final BackofficeParameterClient client =
      new BackofficeParameterClient(builder, "http://gateway", () -> "svc-token");

  @Test
  void readsTheCurrentValueSendingBearerAndARequestId() {
    server.expect(requestTo(URL))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer svc-token"))
        .andExpect(header("X-Request-Id", org.hamcrest.Matchers.not(org.hamcrest.Matchers.emptyOrNullString())))
        .andRespond(withSuccess("""
            {"key":"PAR-14","name":"Tolerancia","value":{"average":5,"dimension":10},
             "version":2,"status":"CONFIRMED","extra":true}
            """, MediaType.APPLICATION_JSON));

    var value = client.read("PAR-14");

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
      assertThat(client.read("PAR-14")).isPresent();
    } finally {
      MDC.clear();
    }
    server.verify();
  }

  @Test
  void aParameterBackofficeDoesNotHaveIsEmpty() {
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

    assertThat(client.read("PAR-14")).isEmpty();
  }

  @Test
  void aBodyWithoutAValueIsEmpty() {
    server.expect(requestTo(URL)).andRespond(withSuccess("{\"key\":\"PAR-14\"}", MediaType.APPLICATION_JSON));

    assertThat(client.read("PAR-14")).isEmpty();
  }

  @Test
  void anEmptyBodyIsEmpty() {
    server.expect(requestTo(URL)).andRespond(withSuccess());

    assertThat(client.read("PAR-14")).isEmpty();
  }

  @Test
  void aServerErrorIsReportedAsUnavailable() {
    server.expect(requestTo(URL)).andRespond(withServerError());

    assertThatThrownBy(() -> client.read("PAR-14")).isInstanceOf(CodedException.class);
  }

  @Test
  void aForbiddenResponseIsReportedAsUnavailable() {
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

    assertThatThrownBy(() -> client.read("PAR-14")).isInstanceOf(CodedException.class);
  }

  @Test
  void aFailureToGetTheTokenIsReportedAsUnavailable() {
    var failing = new BackofficeParameterClient(RestClient.builder(), "http://gateway", () -> {
      throw new IllegalStateException("sin token");
    });

    assertThatThrownBy(() -> failing.read("PAR-14")).isInstanceOf(CodedException.class);
  }
}
