package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** El agente responde corto aunque el modelo se extienda. */
class AgentAnswerLengthTest {

  @Test
  void keepsAnAnswerThatFits() {
    assertThat(AgentAnswerLength.shorten("  Una pila es LIFO.  ", 600)).isEqualTo("Una pila es LIFO.");
    assertThat(AgentAnswerLength.shorten(null, 600)).isEmpty();
  }

  @Test
  void cutsAtTheLastSentenceThatFits() {
    String answer = "Una historia de usuario describe una necesidad. Tiene rol, objetivo y beneficio."
        + " También lleva criterios de aceptación que se pueden probar.";

    assertThat(AgentAnswerLength.shorten(answer, 90))
        .isEqualTo("Una historia de usuario describe una necesidad. Tiene rol, objetivo y beneficio.");
  }

  @Test
  void doesNotTakeADecimalPointForTheEndOfASentence() {
    String answer = "La versión 3.5 agrega pruebas de integración y de contrato para cada servicio del sistema";

    assertThat(AgentAnswerLength.shorten(answer, 40)).isEqualTo("La versión 3.5 agrega pruebas de…");
  }

  @Test
  void cutsAtAWordWithAnEllipsisWhenNoSentenceEndsInTime() {
    String answer = "Una respuesta sin puntos que sigue y sigue explicando cada detalle del material";

    String shortened = AgentAnswerLength.shorten(answer, 30);

    assertThat(shortened).hasSizeLessThanOrEqualTo(30).endsWith("…").doesNotContain("explic");
  }
}
