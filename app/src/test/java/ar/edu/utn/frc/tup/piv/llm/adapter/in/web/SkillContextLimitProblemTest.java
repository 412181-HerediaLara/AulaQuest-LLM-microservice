package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextLimitException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;

/** Una skill que supera el tope de contexto responde 422 RFC 7807 con el motivo legible. */
class SkillContextLimitProblemTest {

  @Test
  void aSkillOverTheLimitAnswers422WithItsNameAndTheLimit() {
    String message = "La skill Revisor tiene 4001 caracteres; el máximo es 4000";

    ProblemDetail problem = new ApiExceptionHandler().skillContextLimit(
        new SkillContextLimitException(message), new MockHttpServletRequest());

    assertThat(problem.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY.value());
    assertThat(problem.getDetail()).isEqualTo(message);
    assertThat(problem.getProperties()).containsValue(LlmErrorCode.LLM_SKILL_CONTEXT_LIMIT.code());
  }
}
