package ar.edu.utn.frc.tup.piv.llm.api.agent;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** La mención no captura la caída del modelo: la responde el manejador de errores. */
class AgentMentionProviderOutageTest {
  private static final String BODY =
      """
      {"message_id":"msg-out","cohort_id":"c-1","thread_id":"th-out",
       "sender_role":"student","student_id":"st-1","text":"@agente hola"}""";

  @Test
  void aProviderOutageOnAMentionAnswersTheServiceUnavailableProblem() throws Exception {
    var service = mock(AgentMentionService.class);
    when(service.storedResult(any())).thenReturn(Optional.empty());
    when(service.processMention(any(), any()))
        .thenThrow(new ModelUnavailableException("Fallo al invocar el modelo de tutor"));
    MockMvc mvc =
        MockMvcBuilders.standaloneSetup(new AgentMentionController(service))
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    mvc.perform(post("/api/llm/v1/agent/mentions").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
        .andExpect(jsonPath("$.params.dependency").value("llm-provider"))
        .andExpect(jsonPath("$.detail").value(not(containsString("tutor"))));
  }
}
