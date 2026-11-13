package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantTokenCapException;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.ClassifierUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Wire contract of {@code /assistant/steps} (contract 07) with a stubbed use case. */
class AssistantStepControllerTest {
  private static final String PATH = "/api/llm/assistant/steps";
  private static final String TRUSTED = "practical-challenge-service";
  private static final String SCOPES = "MS,llm.assistant.step";

  private final AssistantStepService service = mock(AssistantStepService.class);
  private final UUID student = UUID.randomUUID();
  private AssistantStepService.Result result;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var fragment = new CodeFragments.Fragment("java", 1, "sha256:aa", "sha256:bb");
    result = new AssistantStepService.Result("step_" + "a".repeat(32), "Usá entrySet().", List.of(fragment),
        List.of(new ToolCall("call_1", "apply_patch", "{\"path\":\"a\"}")), "asks_how_to", "tool_calls",
        new AssistantStepService.Usage(812, 96, 4210L, "anthropic", "claude"), GuardAction.TRIMMED, List.of());
    when(service.step(any(), any())).thenReturn(result);
    when(service.admit(any(), any())).thenReturn(new AssistantStepService.Admission(null, null, null,
        UUID.randomUUID(), null, null, null, false, new java.util.concurrent.atomic.AtomicBoolean(),
        new TutorIntentClassifier.Classification(null, null, 0L, null)));
    when(service.stream(any(AssistantStepService.Admission.class), any(AssistantStepService.Events.class)))
        .thenAnswer(call -> {
          AssistantStepService.Events events = call.getArgument(1);
          events.started(result.stepId());
          events.textDelta("Usá entrySet().");
          events.toolCall(result.toolCalls().get(0));
          return result;
        });
    var controller = new AssistantStepController(service, TRUSTED);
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
    return call(scopes, body, UUID.randomUUID());
  }

  private MockHttpServletRequestBuilder call(String scopes, String body, UUID key) {
    return post(PATH)
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", scopes)
        .header("Idempotency-Key", key.toString())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private MockHttpServletRequestBuilder cancel(String stepId, String scopes) {
    return delete(PATH + "/" + stepId).header("X-Principal-Type", "service").header("X-Service-Id", TRUSTED)
        .header("X-Service-Scopes", scopes);
  }

  private String body(String assistance) {
    return "{\"assistance\":\"" + assistance + "\",\"messages\":[{\"role\":\"system\",\"content\":\"sys\"},"
        + "{\"role\":\"user\",\"content\":\"How do I sum?\"}],\"tools\":[{\"name\":\"apply_patch\","
        + "\"description\":\"edit\",\"parameters\":{\"type\":\"object\"}}],\"expected_solution\":\"secret\","
        + "\"attempt_context\":{\"attempt_id\":\"" + UUID.randomUUID() + "\",\"student_id\":\"" + student
        + "\",\"course_id\":\"" + UUID.randomUUID() + "\",\"attempt_mode\":\"PRACTICE\",\"language\":\"java\"}}";
  }

  private String streamed(MockHttpServletRequestBuilder request) throws Exception {
    MvcResult started = mvc.perform(request.accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(request().asyncStarted()).andReturn();
    started.getAsyncResult(5000);
    return mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn()
        .getResponse().getContentAsString();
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
        .andExpect(jsonPath("$.guard_action").value("TRIMMED"))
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
  void anExhaustedQuotaIs429WithRetryAfter() throws Exception {
    when(service.step(any(), any())).thenThrow(new QuotaExceededException("assistant.assisted", 3600L,
        "Cuota diaria del asistente alcanzada (150 pasos)"));

    mvc.perform(call(SCOPES, body("ASSISTED")))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "3600"))
        .andExpect(jsonPath("$.code").value("LLM_QUOTA_EXCEEDED"))
        .andExpect(jsonPath("$.retry_after").value(3600));
  }

  @Test
  void aProviderOutageIs503AndARetryWithTheSameKeyIsServed() throws Exception {
    UUID key = UUID.randomUUID();
    when(service.step(any(), any()))
        .thenThrow(CatalogCodes.unavailable("El asistente no está disponible en este momento", "llm-provider",
            new IllegalStateException("down")))
        .thenReturn(result);

    mvc.perform(call(SCOPES, body("ASSISTED"), key)).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.status").value(503));
    mvc.perform(call(SCOPES, body("ASSISTED"), key)).andExpect(status().isOk())
        .andExpect(jsonPath("$.step_id").value(result.stepId()));
    verify(service, org.mockito.Mockito.times(2)).step(argThat(command -> key.equals(command.idempotencyKey())),
        any());
  }

  @Test
  void streamsTheStepAsEventsInOrderWithTheUsageOfTheJsonAnswer() throws Exception {
    String stream = streamed(call(SCOPES, body("AGENT")));

    assertThat(stream)
        .contains("event:step").contains("event:text_delta").contains("event:tool_call")
        .contains("event:usage").contains("event:end")
        .contains("\"finish_reason\":\"tool_calls\"").contains("\"guard_action\":\"TRIMMED\"").contains("\"intent_label\":\"asks_how_to\"").contains("\"allowed\":true")
        .contains("\"prompt_tokens\":812").contains("\"latency_ms\":4210")
        .contains("\"provider\":\"anthropic\"").contains("\"model\":\"claude\"");
    assertThat(stream.indexOf("event:text_delta")).isLessThan(stream.indexOf("event:tool_call"));
    assertThat(stream.indexOf("event:usage")).isLessThan(stream.indexOf("event:end"));
  }

  @Test
  void aStreamOverTheQuotaIsAPlainHttp429BeforeAnyEvent() throws Exception {
    when(service.admit(any(), any())).thenThrow(new QuotaExceededException("assistant.agent", 120L,
        "Cuota diaria del asistente alcanzada (300 pasos)"));

    mvc.perform(call(SCOPES, body("AGENT")).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "120"));
    verify(service, never()).stream(any(AssistantStepService.Admission.class),
        any(AssistantStepService.Events.class));
  }

  @Test
  void aFailureAfterTheStreamOpenedIsAnErrorEventWithProblemDetailMembers() throws Exception {
    when(service.stream(any(AssistantStepService.Admission.class), any(AssistantStepService.Events.class)))
        .thenAnswer(call -> {
          AssistantStepService.Events events = call.getArgument(1);
          events.started(result.stepId());
          throw CatalogCodes.unavailable("El asistente no está disponible en este momento", "llm-provider",
              new IllegalStateException("down"));
        });

    String stream = streamed(call(SCOPES, body("ASSISTED")));

    assertThat(stream).contains("event:step").contains("event:error")
        .contains("\"status\":503").contains("\"code\":").contains("\"type\":")
        .contains("\"detail\":\"El asistente no ").contains("\"code\":\"SERVICE_UNAVAILABLE\"")
        .contains("\"step_id\":\"" + result.stepId() + "\"").contains("\"error\":")
        .doesNotContain("event:end");
  }

  @Test
  void anErrorInTheStreamThreadStillClosesTheStreamWithAnErrorEvent() throws Exception {
    when(service.stream(any(AssistantStepService.Admission.class), any(AssistantStepService.Events.class)))
        .thenThrow(new LinkageError("broken class"));

    String stream = streamed(call(SCOPES, body("ASSISTED")));

    assertThat(stream).contains("event:error").contains("\"status\":500");
  }

  @Test
  void cancelsAStepWith204AndAnUnknownOrForeignOneWith404() throws Exception {
    when(service.cancel("step_known")).thenReturn(true);
    mvc.perform(cancel("step_known", SCOPES)).andExpect(status().isNoContent()).andExpect(content().string(""));
    // A step of another organization is reported like an unknown one.
    mvc.perform(cancel("step_other", SCOPES)).andExpect(status().isNotFound());
    mvc.perform(cancel("step_known", "MS,llm.tutor.interact")).andExpect(status().isUnauthorized());
  }

  private String bodyWithCap(String cap) {
    return body("ASSISTED").replace("\"language\":\"java\"", "\"language\":\"java\",\"token_cap\":" + cap);
  }

  @Test
  void forwardsTheTokenCapOfTheAttemptAndAnAbsentOneMeansNone() throws Exception {
    mvc.perform(call(SCOPES, bodyWithCap("5000"))).andExpect(status().isOk());
    mvc.perform(call(SCOPES, bodyWithCap("null"))).andExpect(status().isOk());
    mvc.perform(call(SCOPES, body("ASSISTED"))).andExpect(status().isOk());
    verify(service).step(argThat(command -> Long.valueOf(5000).equals(command.context().tokenCap())), any());
    verify(service, org.mockito.Mockito.times(2)).step(argThat(command -> command.context().tokenCap() == null),
        any());
  }

  @Test
  void aTokenCapBelowOneIsAValidationError() throws Exception {
    mvc.perform(call(SCOPES, bodyWithCap("0"))).andExpect(status().isUnprocessableEntity());
  }

  @Test
  void theTokenCapIsAnOrdinary409WithItsNumbersAlsoForTheStream() throws Exception {
    when(service.step(any(), any())).thenThrow(new AssistantTokenCapException(120, 100, "ASSISTED"));
    when(service.admit(any(), any())).thenThrow(new AssistantTokenCapException(120, 100, "ASSISTED"));

    mvc.perform(call(SCOPES, bodyWithCap("100")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_ASSISTANT_TOKEN_CAP_REACHED"))
        .andExpect(jsonPath("$.reason").value("CHALLENGE_TOKEN_CAP_REACHED"))
        .andExpect(jsonPath("$.used_tokens").value(120))
        .andExpect(jsonPath("$.cap_tokens").value(100))
        .andExpect(jsonPath("$.assistance").value("ASSISTED"));
    mvc.perform(call(SCOPES, bodyWithCap("100")).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isConflict())
        .andExpect(request().asyncNotStarted())
        .andExpect(jsonPath("$.code").value("LLM_ASSISTANT_TOKEN_CAP_REACHED"));
  }

  @Test
  void theGateAndTheClassifierAreOrdinary409sAlsoForTheStream() throws Exception {
    when(service.admit(any(), any())).thenThrow(FunctionGateException.disabled("tutor"))
        .thenThrow(FunctionGateException.teacherKeyOnly("tutor")).thenThrow(new ClassifierUnavailableException());

    mvc.perform(call(SCOPES, body("SOCRATIC_TUTOR")).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isConflict()).andExpect(request().asyncNotStarted())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_DISABLED"));
    mvc.perform(call(SCOPES, body("SOCRATIC_TUTOR")).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isConflict()).andExpect(request().asyncNotStarted())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_TEACHER_KEY_ONLY"));
    mvc.perform(call(SCOPES, body("SOCRATIC_TUTOR")).accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isConflict()).andExpect(request().asyncNotStarted())
        .andExpect(jsonPath("$.code").value("LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE"))
        .andExpect(jsonPath("$.assistance").value("SOCRATIC_TUTOR"));
  }
}
