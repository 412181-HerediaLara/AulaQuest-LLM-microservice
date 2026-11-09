package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HelpPagerTest {

  @Test
  void aShortAnswerIsShownWhole() {
    HelpPager.Page page = HelpPager.split("Respuesta corta.", 100);

    assertThat(page.shown()).isEqualTo("Respuesta corta.");
    assertThat(page.rest()).isEmpty();
  }

  @Test
  void aLongAnswerIsCutAtTheLastParagraphThatFits() {
    String text = "Primer párrafo completo.\n\nSegundo párrafo completo.\n\nTercer párrafo que ya no entra en el tope.";

    HelpPager.Page page = HelpPager.split(text, 60);

    assertThat(page.shown()).isEqualTo("Primer párrafo completo.\n\nSegundo párrafo completo.");
    assertThat(page.rest()).isEqualTo("Tercer párrafo que ya no entra en el tope.");
  }

  @Test
  void withoutParagraphsItCutsAtALineThenASentenceThenAWord() {
    assertThat(HelpPager.split("Línea uno de texto\nLínea dos de texto\nLínea tres", 30).shown())
        .isEqualTo("Línea uno de texto");
    assertThat(HelpPager.split("Una oración larga. Otra oración que sigue y sigue sin parar nunca más", 30).shown())
        .isEqualTo("Una oración larga.");
    assertThat(HelpPager.split("palabra ".repeat(20), 30).shown()).doesNotEndWith("pala").hasSizeLessThanOrEqualTo(30);
  }

  @Test
  void aTextWithoutAnyBreakIsCutAtTheLimitAndNothingIsLost() {
    String text = "x".repeat(100);

    HelpPager.Page page = HelpPager.split(text, 40);

    assertThat(page.shown() + page.rest()).isEqualTo(text);
    assertThat(page.shown()).hasSize(40);
  }

  @Test
  void aBreakTooEarlyIsIgnoredSoTheFirstPartIsNotTiny() {
    String text = "Hola.\n\n" + "y".repeat(100);

    HelpPager.Page page = HelpPager.split(text, 60);

    assertThat(page.shown().length()).isGreaterThan(20);
    assertThat(page.rest()).isNotEmpty();
  }

  @Test
  void phrasePickIsStableAndUsesEveryVariant() {
    assertThat(HelpPhrases.pick("hola", "a", "b", "c")).isEqualTo(HelpPhrases.pick("hola", "a", "b", "c"));
    assertThat(HelpPhrases.pick(null, "a", "b")).isEqualTo("a");
    java.util.Set<String> seen = new java.util.HashSet<>();
    for (int i = 0; i < 50; i++) {
      seen.add(HelpPhrases.pick("pregunta " + i, "a", "b", "c"));
    }
    assertThat(seen).containsExactlyInAnyOrder("a", "b", "c");
  }
}
