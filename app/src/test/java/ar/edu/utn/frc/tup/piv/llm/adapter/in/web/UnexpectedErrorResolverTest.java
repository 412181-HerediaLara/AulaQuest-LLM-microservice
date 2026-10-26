package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.ModelAndView;

/** El último recurso del pipeline MVC responde el contrato común sin detalles internos. */
class UnexpectedErrorResolverTest {
  private static final String LEAK = "LLM_CREDENTIALS_MASTER_KEY 3f2b8c1e-aaaa-bbbb-cccc-1234567890ab";
  private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();
  private final UnexpectedErrorResolver resolver = new UnexpectedErrorResolver(mapper);
  private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/llm/x");

  @Test
  void theFallbackLogDoesNotIncludeExceptionMessagesOrNestedSecrets() {
    var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(UnexpectedErrorResolver.class);
    var captured = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    captured.start();
    logger.addAppender(captured);
    try {
      resolver.resolveException(request, new MockHttpServletResponse(), null,
          new IllegalStateException(LEAK, new IllegalArgumentException("private-prompt")));
      assertThat(captured.list).isNotEmpty().allSatisfy(event -> {
        assertThat(event.getFormattedMessage()).contains("IllegalStateException").doesNotContain(LEAK, "private-prompt");
        assertThat(event.getThrowableProxy()).isNull();
      });
    } finally {
      logger.detachAppender(captured);
      captured.stop();
    }
  }

  @Test
  void anUnhandledExceptionBecomesTheInternalErrorProblem() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    ModelAndView result = resolver.resolveException(request, response, null, new IllegalStateException(LEAK));

    assertThat(result).isNotNull();
    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    JsonNode body = mapper.readTree(response.getContentAsString());
    assertThat(body.path("code").asText()).isEqualTo("INTERNAL_ERROR");
    assertThat(body.path("status").asInt()).isEqualTo(500);
    assertThat(body.path("params").isObject()).isTrue();
    assertThat(body.path("params")).isEmpty();
    assertThat(body.path("errors").isArray()).isTrue();
    assertThat(body.path("errors")).isEmpty();
    assertThat(body.path("timestamp").asText()).endsWith("Z");
    assertThat(response.getContentAsString()).doesNotContain("LLM_CREDENTIALS", "3f2b8c1e");
  }

  @Test
  void aCommittedResponseIsLeftUntouched() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.setCommitted(true);

    ModelAndView result = resolver.resolveException(request, response, null, new IllegalStateException(LEAK));

    assertThat(result).isNull();
    assertThat(response.getContentAsString()).isEmpty();
  }

  @Test
  void aFailureWritingTheProblemDoesNotPropagate() throws IOException {
    HttpServletResponse response = mock(HttpServletResponse.class);
    when(response.isCommitted()).thenReturn(false);
    when(response.getWriter()).thenThrow(new IOException("broken pipe"));

    assertThatCode(() -> resolver.resolveException(request, response, null, new IllegalStateException(LEAK)))
        .doesNotThrowAnyException();
  }

  @Test
  void itRunsAfterEveryOtherResolver() {
    assertThat(resolver.getOrder()).isEqualTo(Integer.MAX_VALUE);
  }
}
