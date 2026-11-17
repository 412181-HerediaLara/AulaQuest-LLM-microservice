package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import org.junit.jupiter.api.Test;

class FunctionGateExceptionTest {
  @Test
  void eachRejectionExplainsWhatToDoWithoutChangingItsCode() {
    var disabled = FunctionGateException.disabled("tutor");
    var teacherOnly = FunctionGateException.teacherKeyOnly("code_agent");
    var moderator = FunctionGateException.moderatorUnavailable("tutor");

    assertThat(disabled.code()).isEqualTo(CatalogCodes.LLM_FUNCTION_DISABLED);
    assertThat(teacherOnly.code()).isEqualTo(CatalogCodes.LLM_FUNCTION_TEACHER_KEY_ONLY);
    assertThat(moderator.code()).isEqualTo(CatalogCodes.LLM_FUNCTION_MODERATOR_UNAVAILABLE);
    assertThat(disabled.getMessage()).contains("tutor socrático", "desactivada", "administrador");
    assertThat(teacherOnly.getMessage()).contains("agente de código", "solo keys de docentes", "tu key propia");
    assertThat(moderator.getMessage()).contains("moderador");
  }

  @Test
  void theParamsCarryTheFunctionAndTheModeForTheClient() {
    assertThat(FunctionGateException.disabled("tutor").params()).containsEntry("function", "tutor")
        .containsEntry("mode", "OFF");
    assertThat(FunctionGateException.teacherKeyOnly("code_agent").params())
        .containsEntry("function", "code_agent").containsEntry("mode", "TEACHER_KEY_ONLY");
    assertThat(FunctionGateException.moderatorUnavailable("x").params()).containsEntry("mode", "MODERATOR");
    assertThat(FunctionGateException.disabled("other").getMessage()).contains("«other»");
    assertThat(FunctionGateException.disabled("tutor").function()).isEqualTo("tutor");
  }
}
