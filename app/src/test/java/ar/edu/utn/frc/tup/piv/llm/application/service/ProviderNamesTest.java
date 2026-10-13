package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ProviderNamesTest {

  @Test
  void anEmptyConfigurationShowsTheKeyAsIs() {
    assertThat(new ProviderNames("").displayName("groq")).isEqualTo("groq");
  }

  @Test
  void configuredPairsGiveTheDisplayName() {
    var names = new ProviderNames("openrouter=OpenRouter, groq = Groq ");

    assertThat(names.displayName("openrouter")).isEqualTo("OpenRouter");
    assertThat(names.displayName("groq")).isEqualTo("Groq");
  }

  @Test
  void keysAreMatchedInLowerCase() {
    assertThat(new ProviderNames("GROQ=Groq").displayName("groq")).isEqualTo("Groq");
  }

  @Test
  void aKeyWithoutNameOrWithoutSeparatorFallsBackToTheKey() {
    var names = new ProviderNames("groq=,solo,=sinclave");

    assertThat(names.displayName("groq")).isEqualTo("groq");
    assertThat(names.displayName("solo")).isEqualTo("solo");
    assertThat(names.displayName("otro")).isEqualTo("otro");
  }
}
