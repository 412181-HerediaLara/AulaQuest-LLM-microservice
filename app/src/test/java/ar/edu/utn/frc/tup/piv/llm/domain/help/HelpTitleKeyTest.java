package ar.edu.utn.frc.tup.piv.llm.domain.help;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HelpTitleKeyTest {

  @Test
  void dropsAccentsCaseAndPunctuation() {
    assertThat(HelpTitleKey.of("  Revisar las ALERTAS   activas… ¿Cómo?")).isEqualTo("revisar las alertas activas como");
  }

  @Test
  void isStableAcrossRenumbering() {
    assertThat(HelpTitleKey.of("Enviar una alerta manual")).isEqualTo(HelpTitleKey.of("enviar una alerta  manual."));
  }

  @Test
  void plusAndHashKeepGuidesWithSimilarNamesApart() {
    assertThat(HelpTitleKey.of("Escribir en C++")).isNotEqualTo(HelpTitleKey.of("Escribir en C#"));
    assertThat(HelpTitleKey.of("Escribir en C++")).isNotEqualTo(HelpTitleKey.of("Escribir en C"));
  }

  @Test
  void emptyOrNullHasNoKey() {
    assertThat(HelpTitleKey.of(null)).isEmpty();
    assertThat(HelpTitleKey.of(" ... ")).isEmpty();
  }
}
