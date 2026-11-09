package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.assistant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Wire contract of {@code /assistant/steps} (contract 07) with a stubbed use case. */
class AssistantStepControllerTest {
  private static final String PATH = "/api/llm/assistant/steps";
  private static final String TRUSTED = "practical-challenge-service";
  private static final String SCOPES = "MS,llm.assistant.step";

  private final AssistantStepService service = mock(AssistantStepService.class);
  private final UUID student = UUID.randomUUID();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.organizationId()).thenReturn(Optional.of(UUID.randomUUID()));
    var fragment = new CodeFragments.Fragment("java", 1, "sha256:aa", "sha256:bb");
    var result = new AssistantStepService.Result("step_" + "a".repeat(32), "Usá entrySet().", List.of(fragment),
        List.of(new ToolCall("call_1", "apply_patch", "{\"path\":\"a\"}")), "asks_how_to", "tool_calls",
        new AssistantStepService.Usage(812, 96, 4210L, "anthropic", "claude"));
    when(service.step(any(), any())).thenReturn(result);
    when(service.stream(any(), any(), any())).thenAnswer(call -> {
      AssistantStepService.Events events = call.getArgument(2);
      events.started(result.stepId());
      events.textDelta("Usá entrySet().");
      events.toolCall(result.toolCalls().get(0));
      return result;
    });
    var controller = new AssistantStepController(service, organizations, TRUSTED);
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .addFilters(new GatewayIdentityFilter())
        .build();
  }

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  private MockHttpServletRequestBuilder call(String scopes, String body) {
    return post(PATH)
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", scopes)
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private String body(String assistance) {
    return "{\"assistance\":\"" + assistance + "\",\"messages\":[{\"role\":\"system\",\"content\":\"sys\"},"
        + "{\"role\":\"user\",\"content\":\"How do I sum?\"}],\"tools\":[{\"name\":\"apply_patch\","
        + "\"description\":\"edit\",\"parameters\":{\"type\":\"object\"}}],\"expected_solution\":\"secret\","
        + "\"attempt_context\":{\"attempt_id\":\"" + UUID.randomUUID() + "\",\"student_id\":\"" + student
        + "\",\"course_id\":\"" + UUID.randomUUID() + "\",\"attempt_mode\":\"PRACTICE\",\"language\":\"java\"}}";
  }

  @Test
  void respondsWithTheContractJsonShape() throws Exception {
    mvc.perform(call(SCOPES, body("ASSISTED")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.step_id").value("step_" + "a".repeat(32)))
        .andExpect(jsonPath("$.content").value("Usá entrySet()."))
        .andExpect(jsonPath("$.code_fragments[0].language").value("java"))
        .andExpect(jsonPath("$.code_fragments[0].fingerprint").value("sha256:aa"))
        .andExpect(jsonPath("$.code_fragments[0].normalized_fingerprint").value("sha256:bb"))
        .andExpect(jsonPath("$.tool_calls[0].name").value("apply_patch"))
        .andExpect(jsonPath("$.intent_label").value("asks_how_to"))
        .andExpect(jsonPath("$.finish_reason").value("tool_calls"))
        .andExpect(jsonPath("$.usage.prompt_tokens").value(812))
        .andExpect(jsonPath("$.usage.completion_tokens").value(96))
        .andExpect(jsonPath("$.usage.latency_ms").value(4210))
        .andExpect(jsonPath("$.usage.provider").value("anthropic"))
        .andExpect(jsonPath("$.usage.model").value("claude"))
        .andExpect(jsonPath("$.stepId").doesNotExist());
    verify(service).step(argThat(command -> command.assistance() == Assistance.ASSISTED
        && command.messages().size() == 2 && command.tools().size() == 1
        && "secret".equals(command.expectedSolution())), any());
  }

  @Test
  void rejectsAnUnknownAssistanceLevelAndAnUnknownRole() throws Exception {
    mvc.perform(call(SCOPES, body("NONE"))).andExpect(status().isUnprocessableEntity());
    mvc.perform(call(SCOPES, body("ASSISTED").replace("\"role\":\"user\"", "\"role\":\"god\"")))
        .andExpect(status().isUnprocessableEntity());
    verify(service, never()).step(any(), any());
  }

  @Test
  void rejectsOtherServicesAndAMissingScope() throws Exception {
    mvc.perform(call("MS,llm.tutor.interact", body("ASSISTED"))).andExpect(status().isUnauthorized());
    mvc.perform(post(PATH).header("X-Principal-Type", "service").header("X-Service-Id", "other-service")
            .header("X-Service-Scopes", SCOPES).header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content(body("ASSISTED")))
        .andExpect(status().isUnauthorized());
    verify(service, never()).step(any(), any());
  }

  @Test
  void streamsTheStepAsEventsInOrder() throws Exception {
    var started = mvc.perform(call(SCOPES, body("AGENT")).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(request().asyncStarted()).andReturn();
    started.getAsyncResult(5000);
    String stream = mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn()
        .getResponse().getContentAsString();

    org.assertj.core.api.Assertions.assertThat(stream)
        .contains("event:step").contains("event:text_delta").contains("event:tool_call")
        .contains("event:usage").contains("event:end")
        .contains("\"finish_reason\":\"tool_calls\"").contains("\"allowed\":true")
        .contains("\"prompt_tokens\":812");
    org.assertj.core.api.Assertions.assertThat(stream.indexOf("event:text_delta"))
        .isLessThan(stream.indexOf("event:tool_call"));
    org.assertj.core.api.Assertions.assertThat(stream.indexOf("event:usage"))
        .isLessThan(stream.indexOf("event:end"));
  }

  @Test
  void cancelsAStepWith204AndAnUnknownOneWith404() throws Exception {
    when(service.cancel("step_known")).thenReturn(true);
    mvc.perform(delete(PATH + "/step_known").header("X-Principal-Type", "service").header("X-Service-Id", TRUSTED)
            .header("X-Service-Scopes", SCOPES))
        .andExpect(status().isNoContent()).andExpect(content().string(""));
    mvc.perform(delete(PATH + "/step_other").header("X-Principal-Type", "service").header("X-Service-Id", TRUSTED)
            .header("X-Service-Scopes", SCOPES))
        .andExpect(status().isNotFound());
    mvc.perform(delete(PATH + "/step_known").header("X-Principal-Type", "service").header("X-Service-Id", TRUSTED)
            .header("X-Service-Scopes", "MS,llm.tutor.interact"))
        .andExpect(status().isUnauthorized());
  }
}
