package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Un fragmento de código pasa; cuando los bloques de la respuesta suman más
 * que el tope se ocultan todos y queda la explicación. */
class CodeLengthGuardTest {
  private static final String MARKER = "[oculto]";

  private final CodeLengthGuard guard = new CodeLengthGuard(3);

  private static String block(int lines) {
    return "```java\n" + "int x = 1;\n".repeat(lines) + "```";
  }

  @Test
  void aShortSnippetGoesThroughUntouched() {
    String reply = "Mirá este ejemplo:\n" + block(3) + "\n¿Lo ves?";

    assertThat(guard.exceeds(reply)).isFalse();
    assertThat(guard.hide(reply, MARKER)).isSameAs(reply);
  }

  @Test
  void aLongBlockIsHiddenAndTheExplanationStays() {
    String reply = "Así se resuelve:\n" + block(4) + "\nProbalo vos.";

    assertThat(guard.exceeds(reply)).isTrue();
    assertThat(guard.hide(reply, MARKER)).isEqualTo("Así se resuelve:\n" + MARKER + "\nProbalo vos.");
  }

  @Test
  void aProgramSplitInSeveralBlocksIsAddedUpAndEveryBlockIsHidden() {
    String reply = "Primero:\n" + block(2) + "\ny después:\n" + block(2);

    assertThat(guard.hide(reply, MARKER)).isEqualTo("Primero:\n" + MARKER + "\ny después:\n" + MARKER);
  }

  @Test
  void blankLinesDoNotCountAndTextWithoutCodeNeverExceeds() {
    assertThat(guard.exceeds("```\na\n\n\nb\n\nc\n```")).isFalse();
    assertThat(guard.exceeds("Una pila es LIFO.")).isFalse();
    assertThat(guard.exceeds(null)).isFalse();
    assertThat(guard.hide(null, MARKER)).isNull();
  }

  @Test
  void theDefaultCapLetsASmallExampleThrough() {
    assertThat(new CodeLengthGuard().exceeds(block(CodeLengthGuard.DEFAULT_MAX_LINES))).isFalse();
    assertThat(new CodeLengthGuard().exceeds(block(CodeLengthGuard.DEFAULT_MAX_LINES + 1))).isTrue();
    assertThatThrownBy(() -> new CodeLengthGuard(-1)).isInstanceOf(IllegalArgumentException.class);
  }
}
