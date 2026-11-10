package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Configuración de la búsqueda del material por enunciado: valores sin sentido no arrancan. */
class OpenAnswerMaterialPropertiesTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(3);

  @Test
  void sensibleValuesAreKept() {
    var properties = new OpenAnswerMaterialProperties(3, 0.3, 0.0, TIMEOUT, true, null);

    assertThat(properties.topK()).isEqualTo(3);
    assertThat(properties.vectorMinScore()).isEqualTo(0.3);
    assertThat(properties.lexicalMinScore()).isZero();
    assertThat(properties.embeddingTimeout()).isEqualTo(TIMEOUT);
    assertThat(new OpenAnswerMaterialProperties(1, 1.0, 1.0, TIMEOUT, true, null).topK()).isEqualTo(1);
  }

  // Paso 6: sin valor, la búsqueda léxica acepta cualquier término; solo false la apaga.
  @Test
  void theAnyTermSearchIsOnUnlessItIsTurnedOff() {
    assertThat(new OpenAnswerMaterialProperties(3, 0.3, 0.0, TIMEOUT, true, null)
        .anyTermLexicalSearch()).isTrue();
    assertThat(new OpenAnswerMaterialProperties(3, 0.3, 0.0, TIMEOUT, true, true)
        .anyTermLexicalSearch()).isTrue();
    assertThat(new OpenAnswerMaterialProperties(3, 0.3, 0.0, TIMEOUT, true, false)
        .anyTermLexicalSearch()).isFalse();
  }

  @Test
  void aTopKBelowOneIsRejected() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new OpenAnswerMaterialProperties(0, 0.3, 0.0, TIMEOUT, true, null))
        .withMessageContaining("top-k");
  }

  @Test
  void scoresOutsideZeroToOneAreRejected() {
    for (double[] scores : new double[][] {{-0.1, 0}, {1.1, 0}, {Double.NaN, 0}, {0.3, -0.1},
        {0.3, 1.1}, {0.3, Double.NaN}}) {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> new OpenAnswerMaterialProperties(3, scores[0], scores[1], TIMEOUT, true, null))
          .withMessageContaining("min-score");
    }
  }

  @Test
  void aMissingZeroOrNegativeTimeoutIsRejected() {
    for (Duration bad : new Duration[] {null, Duration.ZERO, Duration.ofSeconds(-1)}) {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> new OpenAnswerMaterialProperties(3, 0.3, 0.0, bad, true, null))
          .withMessageContaining("embedding-timeout");
    }
  }
}
