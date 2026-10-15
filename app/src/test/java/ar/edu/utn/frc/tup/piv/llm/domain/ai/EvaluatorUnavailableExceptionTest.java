package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EvaluatorUnavailableExceptionTest {

  @Test
  void constructsWithMessage() {
    EvaluatorUnavailableException ex = new EvaluatorUnavailableException("Service unavailable");
    assertThat(ex.getMessage()).isEqualTo("Service unavailable");
    assertThat(ex.getCause()).isNull();
  }

  @Test
  void constructsWithMessageAndCause() {
    RuntimeException cause = new RuntimeException("DB down");
    EvaluatorUnavailableException ex = new EvaluatorUnavailableException("Policy missing", cause);
    assertThat(ex.getMessage()).isEqualTo("Policy missing");
    assertThat(ex.getCause()).isSameAs(cause);
  }
}
