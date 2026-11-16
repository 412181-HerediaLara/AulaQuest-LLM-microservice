package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/** {@code LLM_TEACHER_KEY_UNAVAILABLE} es 503 y avisa cuándo reintentar con {@code Retry-After}. */
class ApiExceptionHandlerTeacherKeyUnavailableTest {
  private final ApiExceptionHandler handler = new ApiExceptionHandler();

  @Test
  void answers503WithTheRetryAfterTheFailureCarries() {
    var response = new MockHttpServletResponse();

    var problem = handler.codedException(new CodedException("LLM_TEACHER_KEY_UNAVAILABLE", "Key en pausa",
        Map.of("retryAfterSeconds", 45L)), new MockHttpServletRequest(), response);

    assertThat(problem.getStatus()).as("estado del catálogo").isEqualTo(503);
    assertThat(problem.getProperties()).as("código").containsEntry("code", "LLM_TEACHER_KEY_UNAVAILABLE");
    assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).as("Retry-After").isEqualTo("45");
  }

  @Test
  void usesADefaultWhenTheFailureCarriesNoUsableWait() {
    for (Map<String, Object> params : java.util.List.<Map<String, Object>>of(
        Map.of(), Map.of("retryAfterSeconds", 0), Map.of("retryAfterSeconds", "pronto"))) {
      var response = new MockHttpServletResponse();

      handler.codedException(new CodedException("LLM_TEACHER_KEY_UNAVAILABLE", "Key en pausa", params),
          new MockHttpServletRequest(), response);

      assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).as("Retry-After por defecto con " + params)
          .isEqualTo("60");
    }
  }

  @Test
  void otherCodesCarryNoRetryAfter() {
    var response = new MockHttpServletResponse();

    handler.codedException(new CodedException("LLM_FUNCTION_OFF", "Apagada"), new MockHttpServletRequest(),
        response);

    assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).as("sin Retry-After").isNull();
  }

  @Test
  void theSpringDispatchPicksTheHandlerThatSetsTheHeader() throws Exception {
    MockMvc mvc = MockMvcBuilders.standaloneSetup(new Thrower()).setControllerAdvice(handler).build();

    mvc.perform(get("/teacher-key"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"))
        .andExpect(jsonPath("$.code").value("LLM_TEACHER_KEY_UNAVAILABLE"));
  }

  // @Controller y no @RestController: el contrato OpenAPI cuenta como ruta construida a todo @RestController.
  @Controller
  static class Thrower {
    @GetMapping("/teacher-key")
    @ResponseBody
    String fail() {
      throw new CodedException("LLM_TEACHER_KEY_UNAVAILABLE", "Key en pausa", Map.of("retryAfterSeconds", 30));
    }
  }
}
