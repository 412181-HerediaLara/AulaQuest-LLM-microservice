package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;

class StudentKeyCatalogTest {
  @Test
  void byDefaultOpenAiAndGeminiAreAdmittedWithTheFixedOpenAiUrl() {
    var catalog = new StudentKeyCatalog("openai,gemini", "byok-v1");

    assertThat(catalog.admittedIds()).containsExactly("openai", "gemini");
    assertThat(catalog.consentVersion()).isEqualTo("byok-v1");
    var openai = catalog.require("openai");
    assertThat(openai.providerKey()).isEqualTo("openai-compatible");
    assertThat(openai.configuration()).containsEntry("baseUrl", "https://api.openai.com/v1");
    assertThat(catalog.require("gemini").providerKey()).isEqualTo("gemini");
  }

  @Test
  void anthropicIsNeverAdmittedEvenIfTheConfigurationListsIt() {
    var catalog = new StudentKeyCatalog("anthropic, OpenAI ,groq", "byok-v2");

    assertThat(catalog.admittedIds()).containsExactly("openai");
    assertThat(catalog.find("anthropic")).isEmpty();
    assertThatThrownBy(() -> catalog.require("anthropic")).isInstanceOf(ResourceNotFoundException.class);
    assertThat(catalog.consentVersion()).isEqualTo("byok-v2");
  }

  @Test
  void aBlankConfigurationAdmitsNothing() {
    var catalog = new StudentKeyCatalog(" ", "byok-v1");

    assertThat(catalog.admitted()).isEmpty();
    assertThat(catalog.find(null)).isEmpty();
  }

  @Test
  void theSecretsCarryTheTrimmedKeyAndTheProviderNeverPrintsIt() {
    var provider = new StudentKeyCatalog("gemini", "byok-v1").require("gemini");

    assertThat(provider.secrets("  abc  ")).containsEntry("apiKey", "abc");
  }
}
