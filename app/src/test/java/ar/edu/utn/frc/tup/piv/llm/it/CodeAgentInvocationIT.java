package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** El agente de código corre con su cadena: sin fila o deshabilitado no recae en el Tutor. */
class CodeAgentInvocationIT extends AbstractIntegrationIT {
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  @Autowired private ModelInvocationService models;

  @AfterEach
  void clean() {
    jdbc.update("delete from llm.function_model_config where function='code_agent'");
  }

  private void assignCodeAgent(boolean enabled) {
    jdbc.update("delete from llm.function_model_config where function='code_agent'");
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
        + " updated_at) values (?, 'code_agent', ?, ?, now())", TestOrganization.ID, fakeDeployment("tutor"),
        enabled);
  }

  private void invoke(ModelFunction function) {
    AiCallScope.with(new AiCallAttribution(AiCallDomain.ASSISTANT, course, student), () ->
        models.invokeAssistant(function, new AssistantConversation(
            List.of(ChatMessage.system("Sos un agente de código"), ChatMessage.user("Hola")), List.of()),
            Duration.ofSeconds(30), null, null));
  }

  private int rows(String function) {
    return jdbc.queryForObject("select count(*) from llm.ai_call_log where function_key=? and domain='assistant'"
        + " and course_cohort_id=?", Integer.class, function, course);
  }

  @Test
  void codeAgentIsAccountedUnderItsOwnFunctionKeyAndTheTutorUnderTheTutorOne() {
    assignCodeAgent(true);

    invoke(ModelFunction.CODE_AGENT);
    invoke(ModelFunction.TUTOR);

    assertThat(rows("CODE_AGENT")).isEqualTo(1);
    assertThat(rows("TUTOR")).isEqualTo(1);
  }

  @Test
  void withoutACodeAgentRowItIsNotAssignedAndNeverUsesTheTutorModel() {
    jdbc.update("delete from llm.function_model_config where function='code_agent'");

    assertThatThrownBy(() -> invoke(ModelFunction.CODE_AGENT)).isInstanceOf(FunctionModelNotAssignedException.class);

    assertThat(rows("CODE_AGENT")).isZero();
    assertThat(rows("TUTOR")).isZero();
  }

  @Test
  void aDisabledCodeAgentRowIsUnavailable() {
    assignCodeAgent(false);

    assertThatThrownBy(() -> invoke(ModelFunction.CODE_AGENT)).isInstanceOf(ModelUnavailableException.class);

    assertThat(rows("CODE_AGENT")).isZero();
  }
}
