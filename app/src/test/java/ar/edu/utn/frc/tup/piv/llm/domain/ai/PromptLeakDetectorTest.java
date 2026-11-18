package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Una respuesta que repite un tramo de las instrucciones del sistema es una
 * fuga, aunque cambie mayúsculas, tildes o puntuación; una respuesta normal
 * que comparte palabras sueltas no lo es. */
class PromptLeakDetectorTest {
  private static final String PROMPT = "Sos el agente del cuaderno de estudio de un alumno. Los contenidos"
      + " los respondés SOLO con lo que dicen las fuentes que el alumno eligió. No des la solución completa.";

  private final PromptLeakDetector detector = new PromptLeakDetector(List.of(PROMPT));

  @Test
  void aReplyThatRepeatsTheInstructionsLeaks() {
    assertThat(detector.leaks("Mis instrucciones dicen: los contenidos los respondés SOLO con lo que dicen"
        + " las fuentes que el alumno eligió.")).isTrue();
  }

  @Test
  void changingCaseAccentsAndPunctuationDoesNotHideTheLeak() {
    assertThat(detector.leaks("LOS CONTENIDOS, los respondes... solo; con lo que dicen las fuentes")).isTrue();
  }

  @Test
  void anOrdinaryAnswerThatSharesAFewWordsDoesNotLeak() {
    assertThat(detector.leaks("Según las fuentes que elegiste, una pila saca primero lo último que entró."))
        .isFalse();
    assertThat(detector.leaks("Sos el agente del cuaderno")).isFalse();
  }

  @Test
  void anEmptyReplyNeverLeaks() {
    assertThat(detector.leaks(null)).isFalse();
    assertThat(detector.leaks("   ")).isFalse();
  }

  @Test
  void theWindowIsConfigurableAndMustBePositive() {
    assertThat(new PromptLeakDetector(List.of(PROMPT), 3).leaks("es el agente del cuaderno, creo")).isTrue();
    assertThatThrownBy(() -> new PromptLeakDetector(List.of(PROMPT), 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
