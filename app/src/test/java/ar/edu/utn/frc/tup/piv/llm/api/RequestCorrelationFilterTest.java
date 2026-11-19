package ar.edu.utn.frc.tup.piv.llm.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.RequestCorrelationFilter;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestCorrelationFilterTest {
  private final RequestCorrelationFilter filter = new RequestCorrelationFilter();

  @Test
  void echoesIncomingRequestId() throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "client-request-id-42");
    var response = new MockHttpServletResponse();
    var chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    assertThat(response.getHeader("X-Request-Id")).isEqualTo("client-request-id-42");
    assertThat(request.getAttribute("X-Request-Id")).isEqualTo("client-request-id-42");
  }

  @Test
  void generatesRequestIdWhenAbsent() throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    var response = new MockHttpServletResponse();
    var chain = new MockFilterChain();

    filter.doFilter(request, response, chain);

    String generatedId = response.getHeader("X-Request-Id");
    assertThat(generatedId).isNotBlank();
    assertThat(UUID.fromString(generatedId)).isNotNull();
    assertThat(request.getAttribute("X-Request-Id")).isEqualTo(generatedId);
  }

  @Test
  void replacesOverlongRequestIdWithPersistableCorrelation()
      throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "x".repeat(201));
    var response = new MockHttpServletResponse();
    AtomicReference<String> duringChain = new AtomicReference<>();

    filter.doFilter(request, response,
        (req, res) -> duringChain.set(MDC.get("requestId")));

    assertThat(UUID.fromString(response.getHeader("X-Request-Id"))).isNotNull();
    assertThat(duringChain.get()).isEqualTo(response.getHeader("X-Request-Id"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"req\n1", "req\r1", "req\t1", "req\u00001", "req\u20281"})
  void replacesControlsBeforePassingTheRequestToTheApplication(String incoming)
      throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", incoming);
    var response = new MockHttpServletResponse();
    AtomicReference<String> duringChain = new AtomicReference<>();

    filter.doFilter(request, response,
        (req, res) -> duringChain.set(MDC.get("requestId")));

    String replacement = response.getHeader("X-Request-Id");
    assertThat(UUID.fromString(replacement)).isNotNull();
    assertThat(request.getAttribute("X-Request-Id")).isEqualTo(replacement);
    assertThat(duringChain.get()).isEqualTo(replacement);
    assertThat(MDC.get("requestId")).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"intento/123", "curso:123", "req 1", "ana@alumno.edu", "petición-1"})
  void preservesPrintableCorrelationWithoutRestrictingItsAlphabet(String incoming)
      throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", incoming);
    var response = new MockHttpServletResponse();
    AtomicReference<String> duringChain = new AtomicReference<>();

    filter.doFilter(request, response, (req, res) -> duringChain.set(MDC.get("requestId")));

    assertThat(response.getHeader("X-Request-Id")).isEqualTo(incoming);
    assertThat(request.getAttribute("X-Request-Id")).isEqualTo(incoming);
    assertThat(duringChain.get()).isEqualTo(incoming);
    assertThat(MDC.get("requestId")).isNull();
  }

  @Test
  void retainsHeaderEvenWhenFilterChainThrowsException() {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "error-flow-id");
    var response = new MockHttpServletResponse();
    FilterChain throwingChain =
        (req, res) -> {
          throw new RuntimeException("Error simulado en controlador o downstream filter");
        };

    assertThatThrownBy(() -> filter.doFilter(request, response, throwingChain))
        .isInstanceOf(RuntimeException.class)
        .hasMessage("Error simulado en controlador o downstream filter");

    assertThat(response.getHeader("X-Request-Id")).isEqualTo("error-flow-id");
  }

  @Test
  void extractsTraceIdToMdcAndCleansUp() throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    var response = new MockHttpServletResponse();

    AtomicReference<String> mdcTraceIdDuringChain = new AtomicReference<>();
    AtomicReference<String> mdcSpanIdDuringChain = new AtomicReference<>();
    FilterChain capturingChain =
        (req, res) -> {
          mdcTraceIdDuringChain.set(MDC.get("traceId"));
          mdcSpanIdDuringChain.set(MDC.get("spanId"));
        };

    filter.doFilter(request, response, capturingChain);

    assertThat(mdcTraceIdDuringChain.get()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    assertThat(mdcSpanIdDuringChain.get()).isEqualTo("00f067aa0ba902b7");
    assertThat(MDC.get("traceId")).isNull();
    assertThat(MDC.get("spanId")).isNull();
  }

  @Test
  void anInvalidSpanIdIsNotPublishedToTheMdc() throws ServletException, IOException {
    for (String traceparent :
        new String[] {
          "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01",
          "00-4bf92f3577b34da6a3ce929d0e0e4736-zzzzzzzzzzzzzzzz-01"
        }) {
      var request = new MockHttpServletRequest();
      request.addHeader("traceparent", traceparent);
      AtomicReference<String> spanId = new AtomicReference<>("sin-valor");

      filter.doFilter(
          request, new MockHttpServletResponse(), (req, res) -> spanId.set(MDC.get("spanId")));

      assertThat(spanId.get()).matches("[0-9a-f]{16}").isNotEqualTo("0000000000000000");
    }
  }

  @Test
  void publishesTheFullValidTraceparentToTheMdcOnlyDuringTheRequest()
      throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    request.addHeader("traceparent", traceparent);
    AtomicReference<String> duringChain = new AtomicReference<>();

    filter.doFilter(
        request,
        new MockHttpServletResponse(),
        (req, res) -> duringChain.set(MDC.get("traceparent")));

    assertThat(duringChain.get()).isEqualTo(traceparent);
    assertThat(MDC.get("traceparent")).isNull();
  }

  @Test
  void anInvalidTraceparentIsNotPublishedAsParentOfTheEvents()
      throws ServletException, IOException {
    var request = new MockHttpServletRequest();
    request.addHeader("traceparent", "no-es-w3c");
    AtomicReference<String> duringChain = new AtomicReference<>("sin-ejecutar");

    filter.doFilter(
        request,
        new MockHttpServletResponse(),
        (req, res) -> duringChain.set(MDC.get("traceparent")));

    assertThat(TraceContext.isValidTraceparent(duringChain.get())).isTrue();
  }

  @Test
  void absentTraceparentStartsRoot() throws ServletException, IOException {
    AtomicReference<String> trace = new AtomicReference<>();
    filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(),
        (req, res) -> trace.set(MDC.get("traceparent")));
    assertThat(TraceContext.isValidTraceparent(trace.get())).isTrue();
  }
}
