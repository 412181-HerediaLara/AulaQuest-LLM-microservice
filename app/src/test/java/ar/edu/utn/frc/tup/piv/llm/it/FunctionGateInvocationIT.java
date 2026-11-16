package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.support.FunctionModeSeed;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class FunctionGateInvocationIT extends AbstractIntegrationIT {
  @Autowired private ModelInvocationService models;
  @Autowired private ApiExceptionHandler advice;

  /** El tutor corre en otro hilo: sin transacción de test, se limpia lo escrito. */
  @AfterEach
  void restoreFixture() {
    jdbc.update("delete from llm.function_availability_policy");
    jdbc.update("delete from llm.function_model_config where function='code_agent'");
    seedFakeFunctionAssignments();
  }

  /** Endpoint mínimo que invoca la función igual que el asistente. */
  @RestController
  static class Probe {
    private final ModelInvocationService service;
    Probe(ModelInvocationService service) { this.service = service; }

    @GetMapping("/probe/{function}")
    String call(@org.springframework.web.bind.annotation.PathVariable ModelFunction function) {
      var conversation = new AssistantConversation(List.of(ChatMessage.user("hello")), List.of());
      service.invokeAssistantWithStudentKey(function, conversation,
          new ModelInvocationService.StepLimits(Duration.ofSeconds(1), null),
          CallerIdentity.ofUser(TEACHER, "request", null),
          new ModelInvocationService.StudentCall(UUID.randomUUID(), UUID.randomUUID()));
      return "unreachable";
    }
  }

  private org.springframework.test.web.servlet.MockMvc probe() {
    return MockMvcBuilders.standaloneSetup(new Probe(models)).setControllerAdvice(advice).build();
  }

  @Test
  void offIsAnHttp409WithItsOwnCodeAndNeverReachesTheProvider() throws Exception {
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.CODE_AGENT, FunctionMode.OFF);
    probe().perform(get("/probe/CODE_AGENT")).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_DISABLED"));
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.MODERATOR, FunctionMode.OFF);
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.TUTOR, FunctionMode.ORGANIZATION);
    probe().perform(get("/probe/TUTOR")).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_MODERATOR_UNAVAILABLE"));
  }

  @Test
  void withoutAnyModeRowTheWiredFlowRespondsAsBefore() {
    jdbc.update("delete from llm.function_availability_policy");
    var moderator = fakeDeployment("tutor");
    jdbc.update("delete from llm.function_model_config where function in ('moderator','code_agent')");
    for (String function : List.of("moderator", "code_agent")) {
      jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
          + " updated_at) values (?, ?, ?, true, now())", TestOrganization.ID, function, moderator);
    }
    var reply = AiCallScope.with(new AiCallAttribution(AiCallDomain.ASSISTANT, UUID.randomUUID(), UUID.randomUUID()),
        () -> models.invokeAssistant(ModelFunction.CODE_AGENT,
            new AssistantConversation(List.of(ChatMessage.user("hello")), List.of()),
            Duration.ofSeconds(30), null, CallerIdentity.ofUser(TEACHER, "request", null)));
    assertThat(reply).isNotNull();
  }

  @Test
  void aMissingModelAssignmentIsReportedAsNotAssigned() {
    var moderator = fakeDeployment("tutor");
    jdbc.update("delete from llm.function_model_config where function in ('moderator','code_agent')");
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
        + " updated_at) values (?, 'moderator', ?, true, now())", TestOrganization.ID, moderator);
    assertThatThrownBy(() -> AiCallScope.with(
        new AiCallAttribution(AiCallDomain.ASSISTANT, UUID.randomUUID(), UUID.randomUUID()),
        () -> models.invokeAssistant(ModelFunction.CODE_AGENT,
            new AssistantConversation(List.of(ChatMessage.user("hello")), List.of()),
            Duration.ofSeconds(30), null, CallerIdentity.ofUser(TEACHER, "request", null))))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException.class);
  }

  @Test
  void offStopsStudentCallBeforeDeploymentIsResolved() {
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.CODE_AGENT, FunctionMode.OFF);
    var conversation = new AssistantConversation(List.of(ChatMessage.user("hello")), List.of());
    var student = new ModelInvocationService.StudentCall(UUID.randomUUID(), UUID.randomUUID());
    assertThatThrownBy(() -> models.invokeAssistantWithStudentKey(ModelFunction.CODE_AGENT, conversation,
        new ModelInvocationService.StepLimits(Duration.ofSeconds(1), null), CallerIdentity.ofUser(TEACHER, "request", null), student))
        .isInstanceOf(FunctionGateException.class)
        .extracting("errorCode").isEqualTo("LLM_FUNCTION_DISABLED");
  }

  @Test
  void moderatorOffBlocksTutorAndTeacherKeyOnlyBlocksStudent() {
    var conversation = new AssistantConversation(List.of(ChatMessage.user("hello")), List.of());
    var student = new ModelInvocationService.StudentCall(UUID.randomUUID(), UUID.randomUUID());
    var actor = CallerIdentity.ofUser(TEACHER, "request", null);
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.MODERATOR, FunctionMode.OFF);
    assertThatThrownBy(() -> models.invokeAssistantWithStudentKey(ModelFunction.TUTOR, conversation,
        new ModelInvocationService.StepLimits(Duration.ofSeconds(1), null), actor, student))
        .isInstanceOf(FunctionGateException.class)
        .extracting("errorCode").isEqualTo("LLM_FUNCTION_MODERATOR_UNAVAILABLE");
    FunctionModeSeed.set(jdbc, TestOrganization.ID, ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY);
    assertThatThrownBy(() -> models.invokeAssistantWithStudentKey(ModelFunction.TUTOR, conversation,
        new ModelInvocationService.StepLimits(Duration.ofSeconds(1), null), actor, student))
        .isInstanceOf(FunctionGateException.class)
        .extracting("errorCode").isEqualTo("LLM_FUNCTION_TEACHER_KEY_ONLY");
  }
}