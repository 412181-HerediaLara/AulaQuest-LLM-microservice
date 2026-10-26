package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Las caídas del modelo salen como 503 sin el mensaje interno de la excepción. */
class ApiExceptionHandlerModelUnavailableTest {
  private static final String LEAK =
      "LLM_CREDENTIALS_MASTER_KEY 3f2b8c1e-aaaa-bbbb-cccc-1234567890ab IllegalStateException";
  private static final AtomicReference<RuntimeException> THROWN = new AtomicReference<>();

  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(new Boom())
          .setControllerAdvice(new ApiExceptionHandler())
          .build();

  @Test
  void aModelThatCannotAnswerIsA503WithTheProviderDependency() throws Exception {
    THROWN.set(new ModelUnavailableException(LEAK, new RuntimeException(LEAK)));

    mvc.perform(get("/boom"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
        .andExpect(jsonPath("$.params.dependency").value("llm-provider"))
        .andExpect(jsonPath("$.error").value("provider_unavailable"))
        .andExpect(jsonPath("$.detail").value(not(containsString("LLM_CREDENTIALS"))))
        .andExpect(jsonPath("$.detail").value(not(containsString("3f2b8c1e"))))
        .andExpect(jsonPath("$.detail").value(not(containsString("Exception"))));
  }

  @Test
  void anEmbeddingFunctionWithoutModelIsA503WithTheProviderDependency() throws Exception {
    THROWN.set(new EmbeddingConfigurationException(LEAK));

    mvc.perform(get("/boom"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
        .andExpect(jsonPath("$.params.dependency").value("llm-provider"))
        .andExpect(jsonPath("$.error").value("embedding_unavailable"))
        .andExpect(jsonPath("$.detail").value(not(containsString("LLM_CREDENTIALS"))))
        .andExpect(jsonPath("$.detail").value(not(containsString("3f2b8c1e"))))
        .andExpect(jsonPath("$.detail").value(not(containsString("Exception"))));
  }

  @RestController
  static class Boom {
    @GetMapping("/boom")
    String boom() {
      throw THROWN.get();
    }
  }
}
