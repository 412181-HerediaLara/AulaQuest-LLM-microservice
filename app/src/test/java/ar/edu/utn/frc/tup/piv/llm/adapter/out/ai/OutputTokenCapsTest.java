package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Los topes de tokens de salida por función: todos positivos, con el mensaje de su propiedad. */
class OutputTokenCapsTest {

  @Test
  void guardaElTopeDeCadaFuncion() {
    var caps = new OutputTokenCaps(1, 2, 3, 4, 5, 6);

    assertThat(caps.evaluator()).isEqualTo(1);
    assertThat(caps.generator()).isEqualTo(2);
    assertThat(caps.authoring()).isEqualTo(3);
    assertThat(caps.agent()).isEqualTo(4);
    assertThat(caps.practical()).isEqualTo(5);
    assertThat(caps.copilot()).isEqualTo(6);
  }

  @Test
  void rechazaUnTopeNoPositivoNombrandoSuPropiedad() {
    assertRejected(() -> new OutputTokenCaps(0, 2, 3, 4, 5, 6), "llm.evaluation.max-output-tokens");
    assertRejected(() -> new OutputTokenCaps(1, 0, 3, 4, 5, 6), "llm.generator.max-output-tokens");
    assertRejected(() -> new OutputTokenCaps(1, 2, 0, 4, 5, 6), "llm.authoring.max-output-tokens");
    assertRejected(() -> new OutputTokenCaps(1, 2, 3, 0, 5, 6), "llm.agent.max-output-tokens");
    assertRejected(() -> new OutputTokenCaps(1, 2, 3, 4, 0, 6), "llm.inference.practical.max-output-tokens");
    assertRejected(() -> new OutputTokenCaps(1, 2, 3, 4, 5, -1), "llm.calibration-copilot.max-output-tokens");
  }

  private static void assertRejected(Runnable creation, String property) {
    assertThatThrownBy(creation::run).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(property);
  }
}
