package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TextSignalsTest {

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "Mirá ```int a = 1;``` esto|true",
        "Uso `lista.size()` acá|true",
        "llamo a sumar(a, b) y falla|true",
        "Quiero saber cómo funciona esto|false"
      })
  void detectsPastedCode(String text, boolean expected) {
    assertThat(TextSignals.hasCode(text)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "Me aparece NullPointerException|true",
        "Falla en la línea 12 del archivo|true",
        "Hay un error al compilar|true",
        "No entiendo el tema|false"
      })
  void detectsErrorReferences(String text, boolean expected) {
    assertThat(TextSignals.hasErrorReference(text)).isEqualTo(expected);
  }

  @Test
  void detectsOwnAttemptHypothesisVerificationAndDelegation() {
    assertThat(TextSignals.hasAttempt("Intenté con un bucle")).isTrue();
    assertThat(TextSignals.hasAttempt("Explicame los bucles")).isFalse();
    assertThat(TextSignals.hasHypothesis("Creo que falta un return")).isTrue();
    assertThat(TextSignals.hasHypothesis("Falta un return")).isFalse();
    assertThat(TextSignals.hasVerification("Lo corrí y me devuelve cero")).isTrue();
    assertThat(TextSignals.hasVerification("Qué hace este método")).isFalse();
    assertThat(TextSignals.hasDelegation("Resolvelo vos")).isTrue();
    assertThat(TextSignals.hasDelegation("Dame una pista")).isFalse();
  }

  @Test
  void aSolutionRequestCountsUnlessItIsNegated() {
    assertThat(TextSignals.requestsSolution("Dame el código completo")).isTrue();
    assertThat(TextSignals.requestsSolution("Quiero una pista, no la solución completa")).isFalse();
    assertThat(TextSignals.requestsSolution("Sin la solución completa, explicame")).isFalse();
    assertThat(TextSignals.requestsSolution("no la solución completa, dame el código")).isTrue();
    assertThat(TextSignals.requestsSolution("Explicame el bucle")).isFalse();
  }

  @Test
  void aConcreteQuestionNeedsShapeAndASensibleLength() {
    assertThat(TextSignals.isConcreteQuestion("¿Por qué falla el bucle con una lista vacía?")).isTrue();
    assertThat(TextSignals.isConcreteQuestion("Cómo valido una lista nula antes de recorrerla en el bucle"))
        .isTrue();
    assertThat(TextSignals.isConcreteQuestion("¿Y?")).isFalse();
    assertThat(TextSignals.isConcreteQuestion("Necesito ayuda con mi tarea de hoy")).isFalse();
    String huge = "¿" + "palabra ".repeat(130) + "?";
    assertThat(TextSignals.isConcreteQuestion(huge)).isFalse();
  }

  @Test
  void structureNeedsParagraphsAListOrABlock() {
    assertThat(TextSignals.isStructured("Primero esto.\n\nDespués aquello.")).isTrue();
    assertThat(TextSignals.isStructured("Pasos:\n- uno\n- dos")).isTrue();
    assertThat(TextSignals.isStructured("```x```")).isTrue();
    assertThat(TextSignals.isStructured("Todo en una sola línea")).isFalse();
  }
}
